package com.omniview.viewer.ui.pdfcreator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** A photo that was imported into the app's own working folder. */
data class ImportedImage(
    val file: File,
    val displayName: String,
    /** EXIF rotation in degrees: 0, 90, 180 or 270. */
    val sourceRotation: Int = 0,
    /** EXIF mirror (front camera shots and some scanners). */
    val sourceMirrored: Boolean = false
)

/**
 * Brings photos into the app without touching their pixels.
 *
 * The file is copied byte for byte into the app's cache and the EXIF orientation is read off it.
 * That orientation is remembered rather than applied, because baking it in would mean
 * re-encoding the photo — and a re-encoded JPEG is a slightly worse JPEG. Here the original
 * bytes are kept and the rotation is applied when the picture is placed on the PDF page, so
 * the quality of the photo you picked is the quality that ends up in the file.
 */
object PdfImageStore {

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
        if (!isReadableImage(raw)) {
            raw.delete()
            return null
        }
        val name = displayName(context, uri)
        val orientation = readOrientation(raw)
        return ImportedImage(
            file = raw,
            displayName = name,
            sourceRotation = orientation.first,
            sourceMirrored = orientation.second
        )
    }

    /** Imports a photo the user just took with the camera. */
    fun importFile(context: Context, source: File, id: Long): ImportedImage? {
        if (!isReadableImage(source)) return null
        val orientation = readOrientation(source)
        // Copied into the working folder so that one cleanup removes everything.
        val copy = File(workDir(context), "raw_$id")
        try {
            source.inputStream().use { input ->
                copy.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (t: Throwable) {
            copy.delete()
            return null
        }
        return ImportedImage(
            file = copy,
            displayName = source.name,
            sourceRotation = orientation.first,
            sourceMirrored = orientation.second
        )
    }

    /** Removes every working copy this screen created. */
    fun clear(context: Context) {
        workDir(context).listFiles()?.forEach { it.delete() }
        File(context.cacheDir, "pdf_capture").listFiles()?.forEach { it.delete() }
    }

    /** Cheap check that the file really is an image Android can decode. */
    private fun isReadableImage(file: File): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        return options.outWidth > 0 && options.outHeight > 0
    }

    private fun displayName(context: Context, uri: Uri): String = try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        } ?: "Photo"
    } catch (t: Throwable) {
        "Photo"
    }

    /**
     * Reads the EXIF orientation and turns it into a rotation plus a mirror flag.
     *
     * 1 = normal, 3 = upside down, 6 = rotate 90°, 8 = rotate 270°; the rest are mirrored
     * versions of those.
     */
    @Suppress("DEPRECATION")
    private fun readOrientation(file: File): Pair<Int, Boolean> {
        val orientation = try {
            ExifInterface(file.absolutePath)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (t: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90 to false
            ExifInterface.ORIENTATION_ROTATE_180 -> 180 to false
            ExifInterface.ORIENTATION_ROTATE_270 -> 270 to false
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0 to true
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180 to true
            ExifInterface.ORIENTATION_TRANSPOSE -> 90 to true
            ExifInterface.ORIENTATION_TRANSVERSE -> 270 to true
            else -> 0 to false
        }
    }
}
