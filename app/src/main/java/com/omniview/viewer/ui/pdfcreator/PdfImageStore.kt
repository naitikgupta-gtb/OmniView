package com.omniview.viewer.ui.pdfcreator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** A photo that was imported into the app's own working folder. */
data class ImportedImage(val file: File, val displayName: String)

/**
 * Brings photos into the app in a shape the PDF builder can rely on.
 *
 * Every import ends up as an upright JPEG in the app cache: the EXIF rotation has been applied
 * and the longest edge is capped. That keeps three promises at once —
 *
 *  - the photo picker hands out a temporary permission that disappears when the process does,
 *    so the real bytes have to be copied somewhere we own;
 *  - a 12 MP phone photo is ~50 MB as a bitmap, which would blow up the heap once a dozen of
 *    them are open, so nothing is kept larger than [MAX_SOURCE_EDGE];
 *  - the PDF never embeds more pixels than the chosen quality asks for anyway.
 */
object PdfImageStore {

    /** Longest edge of the working copy. The sharpest PDF quality uses 2480 px. */
    const val MAX_SOURCE_EDGE = 3000
    private const val JPEG_QUALITY = 90

    fun workDir(context: Context): File =
        File(context.cacheDir, "pdf_creator").apply { if (!exists()) mkdirs() }

    /** Imports a photo the user picked from the gallery / file picker. */
    fun importUri(context: Context, uri: Uri, id: Long): ImportedImage? {
        val raw = File(workDir(context), "raw_$id")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                raw.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
        } catch (t: Throwable) {
            raw.delete()
            return null
        }
        val name = displayName(context, uri)
        val out = File(workDir(context), "page_$id.jpg")
        val ok = try {
            normalize(raw, out)
        } catch (t: Throwable) {
            false
        }
        raw.delete()
        return if (ok) ImportedImage(out, name) else {
            out.delete()
            null
        }
    }

    /** Imports a photo the user just took with the camera. */
    fun importFile(context: Context, source: File, id: Long): ImportedImage? {
        val out = File(workDir(context), "page_$id.jpg")
        val ok = try {
            normalize(source, out)
        } catch (t: Throwable) {
            false
        }
        return if (ok) ImportedImage(out, source.name) else {
            out.delete()
            null
        }
    }

    /** Removes every working copy this screen created. */
    fun clear(context: Context) {
        workDir(context).listFiles()?.forEach { it.delete() }
    }

    private fun displayName(context: Context, uri: Uri): String = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        } ?: "Photo"
    } catch (t: Throwable) {
        "Photo"
    }

    /** Decodes [source], straightens it and writes a downscaled JPEG to [out]. */
    private fun normalize(source: File, out: File): Boolean {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

        val orientation = readOrientation(source)

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SOURCE_EDGE) sample *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bitmap = BitmapFactory.decodeFile(source.absolutePath, options) ?: return false

        bitmap = applyOrientation(bitmap, orientation)
        bitmap = flatten(bitmap)
        bitmap = scaleDown(bitmap, MAX_SOURCE_EDGE)

        out.outputStream().use { stream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, stream)
        }
        bitmap.recycle()
        return true
    }

    @Suppress("DEPRECATION")
    private fun readOrientation(file: File): Int = try {
        ExifInterface(file.absolutePath)
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (t: Throwable) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    /** PNGs can carry transparency; a PDF page is white, so transparency is flattened here. */
    private fun flatten(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(flat).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        bitmap.recycle()
        return flat
    }

    private fun scaleDown(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = maxOf(bitmap.width, bitmap.height)
        if (longEdge <= maxEdge) return bitmap
        val factor = maxEdge.toFloat() / longEdge
        val scaled = Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * factor).toInt().coerceAtLeast(1),
            (bitmap.height * factor).toInt().coerceAtLeast(1),
            true
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}
