package com.omniview.viewer.ui.pdfcreator

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Builds the PDF with Android's own [PdfDocument] — no PDF library, no extra download, no
 * internet.
 *
 * Two things matter here:
 *
 *  - **Nothing is resampled unless the user asks for it.** The photo is decoded at its own
 *    resolution and placed on the page with a matrix, so a 12 MP picture stays a 12 MP picture
 *    inside the PDF. Cropping and rotating happen in that same matrix, so they cost no quality
 *    either — the original JPEG bytes are never re-encoded.
 *  - **One page at a time.** A decoded photo is released before the next one is opened, so the
 *    heap only ever holds a single picture.
 */
object PdfComposer {

    /** A4 in PostScript points (1/72 inch). */
    const val A4_WIDTH = 595
    const val A4_HEIGHT = 842
    private const val A4_MARGIN = 24f

    /** Longest edge of the little preview shown in the page grid. */
    const val PREVIEW_EDGE = 420

    /** Fallback ladder used when the device runs out of memory. */
    private val FALLBACK_EDGES = intArrayOf(2480, 1860, 1240)

    data class Result(val sizeBytes: Long, val reducedQuality: Boolean)

    /**
     * Writes [pages] into [output].
     *
     * If the device cannot hold a full resolution document in memory, the pages are written
     * again at a smaller size instead of the app crashing.
     */
    fun compose(
        pages: List<PdfPage>,
        mode: PageSizeMode,
        quality: PdfQuality,
        output: File
    ): Result {
        output.parentFile?.let { if (!it.exists()) it.mkdirs() }
        try {
            val bytes = writeDocument(pages, mode, quality.maxEdgePx, output)
            return Result(bytes, reducedQuality = false)
        } catch (outOfMemory: OutOfMemoryError) {
            System.gc()
            // Only ever fall back to something *smaller* than what was asked for.
            val fallbacks = if (quality.maxEdgePx == 0) {
                FALLBACK_EDGES.toList()
            } else {
                FALLBACK_EDGES.filter { it < quality.maxEdgePx }
            }
            for (edge in fallbacks) {
                try {
                    val bytes = writeDocument(pages, mode, edge, output)
                    return Result(bytes, reducedQuality = true)
                } catch (again: OutOfMemoryError) {
                    System.gc()
                }
            }
            throw outOfMemory
        }
    }

    private fun writeDocument(
        pages: List<PdfPage>,
        mode: PageSizeMode,
        maxEdge: Int,
        output: File
    ): Long {
        val document = PdfDocument()
        try {
            var pageNumber = 0
            for (page in pages) {
                val bitmap = decodeForOutput(page.sourcePath, maxEdge) ?: continue
                try {
                    pageNumber++
                    val placement = place(page, bitmap, mode, A4_HEIGHT)
                    val info = PdfDocument.PageInfo.Builder(placement.pageWidth, placement.pageHeight, pageNumber).create()
                    val pdfPage = document.startPage(info)
                    val canvas = pdfPage.canvas
                    canvas.drawColor(Color.WHITE)
                    canvas.drawBitmap(bitmap, placement.matrix, paintFor(page))
                    document.finishPage(pdfPage)
                } finally {
                    bitmap.recycle()
                }
            }
            FileOutputStream(output).use { stream -> document.writeTo(stream) }
            return output.length()
        } finally {
            document.close()
        }
    }

    /** Renders the little thumbnail used in the page grid. */
    fun renderPreview(page: PdfPage): Bitmap? {
        val bitmap = decodeForOutput(page.sourcePath, PREVIEW_EDGE) ?: return null
        return try {
            val placement = place(page, bitmap, PageSizeMode.MATCH_PHOTO, PREVIEW_EDGE)
            val preview = Bitmap.createBitmap(placement.pageWidth, placement.pageHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(preview)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(bitmap, placement.matrix, paintFor(page))
            preview
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Decodes [path]. A [maxEdge] of 0 keeps the picture at its own resolution; anything else
     * caps the longest edge, which is what the smaller quality settings ask for.
     */
    fun decodeForOutput(path: String, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        if (maxEdge > 0) {
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(path, options) ?: return null
        if (maxEdge <= 0) return decoded

        val longEdge = maxOf(decoded.width, decoded.height)
        if (longEdge <= maxEdge) return decoded
        val factor = maxEdge.toFloat() / longEdge
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * factor).roundToInt().coerceAtLeast(1),
            (decoded.height * factor).roundToInt().coerceAtLeast(1),
            true
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    // ------------------------------------------------------------------ placement

    /** Everything needed to draw one page. */
    data class Placement(
        val pageWidth: Int,
        val pageHeight: Int,
        /** Maps the stored photo straight onto the page. */
        val matrix: Matrix
    )

    /**
     * Works out the page size and the matrix that puts the cropped, rotated photo on it.
     *
     * The photo is never re-encoded: the matrix maps the original pixels straight onto the
     * page, and the crop only decides which part of that rectangle is shown.
     */
    fun place(
        page: PdfPage,
        bitmap: Bitmap,
        mode: PageSizeMode,
        longSide: Int
    ): Placement {
        val transform = PageTransform.matrix(page.rotation, page.sourceRotation, page.sourceMirrored)

        // The crop lives in the stored photo's own space, so it stays glued to the picture
        // when the page is rotated.
        val rawLeft = page.crop.left * bitmap.width
        val rawTop = page.crop.top * bitmap.height
        val rawRight = page.crop.right * bitmap.width
        val rawBottom = page.crop.bottom * bitmap.height

        // Where that cropped piece ends up after the rotation.
        val corners = floatArrayOf(
            rawLeft, rawTop,
            rawRight, rawTop,
            rawRight, rawBottom,
            rawLeft, rawBottom
        )
        transform.mapPoints(corners)
        var contentLeft = Float.MAX_VALUE
        var contentTop = Float.MAX_VALUE
        var contentRight = -Float.MAX_VALUE
        var contentBottom = -Float.MAX_VALUE
        for (i in corners.indices step 2) {
            contentLeft = min(contentLeft, corners[i])
            contentRight = maxOf(contentRight, corners[i])
            contentTop = min(contentTop, corners[i + 1])
            contentBottom = maxOf(contentBottom, corners[i + 1])
        }
        val contentWidth = (contentRight - contentLeft).coerceAtLeast(1f)
        val contentHeight = (contentBottom - contentTop).coerceAtLeast(1f)

        val (pageWidth, pageHeight) = when (mode) {
            PageSizeMode.A4 -> A4_WIDTH to A4_HEIGHT
            PageSizeMode.MATCH_PHOTO -> {
                if (contentWidth >= contentHeight) {
                    longSide to (longSide.toFloat() * contentHeight / contentWidth).roundToInt().coerceAtLeast(1)
                } else {
                    (longSide.toFloat() * contentWidth / contentHeight).roundToInt().coerceAtLeast(1) to longSide
                }
            }
        }

        val target = when (mode) {
            PageSizeMode.MATCH_PHOTO -> RectF(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat())
            PageSizeMode.A4 -> {
                val availableWidth = pageWidth - 2 * A4_MARGIN
                val availableHeight = pageHeight - 2 * A4_MARGIN
                val scale = min(availableWidth / contentWidth, availableHeight / contentHeight)
                val width = contentWidth * scale
                val height = contentHeight * scale
                val left = (pageWidth - width) / 2f
                val top = (pageHeight - height) / 2f
                RectF(left, top, left + width, top + height)
            }
        }

        val matrix = Matrix()
        matrix.setScale(target.width() / contentWidth, target.height() / contentHeight)
        matrix.postTranslate(-contentLeft, -contentTop)
        matrix.postTranslate(target.left, target.top)
        matrix.postConcat(transform)

        return Placement(pageWidth, pageHeight, matrix)
    }

    private fun paintFor(page: PdfPage): Paint = Paint().apply {
        isFilterBitmap = true
        isAntiAlias = true
        if (page.scanFilter) colorFilter = scanColorFilter()
    }

    /** Greyscale + contrast: the look of a scanned page, done entirely on-device. */
    private fun scanColorFilter(): ColorMatrixColorFilter {
        val contrast = 1.35f
        val offset = (1f - contrast) * 128f
        val matrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, offset,
                0f, contrast, 0f, 0f, offset,
                0f, 0f, contrast, 0f, offset,
                0f, 0f, 0f, 1f, 0f
            )
        )
        matrix.postConcat(ColorMatrix().apply { setSaturation(0f) })
        return ColorMatrixColorFilter(matrix)
    }
}
