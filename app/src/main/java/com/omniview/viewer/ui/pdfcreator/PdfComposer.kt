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
 * internet. Everything here runs on one page at a time so that a 20 photo document never holds
 * more than a single decoded bitmap in memory.
 */
object PdfComposer {

    /** A4 in PostScript points (1/72 inch). */
    const val A4_WIDTH = 595
    const val A4_HEIGHT = 842
    private const val A4_MARGIN = 24f

    /** Longest edge of the little preview shown in the page grid. */
    const val PREVIEW_EDGE = 360

    /**
     * Writes [pages] into [output] and returns the size of the file in bytes.
     *
     * Pages that can no longer be decoded are skipped instead of failing the whole document.
     */
    fun compose(
        pages: List<PdfPage>,
        mode: PageSizeMode,
        quality: PdfQuality,
        output: File
    ): Long {
        output.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val document = PdfDocument()
        try {
            var pageNumber = 0
            for (page in pages) {
                val decoded = decodeScaled(page.sourcePath, quality.maxEdgePx) ?: continue
                val transformed = transform(decoded, page.crop, page.rotation)
                if (transformed !== decoded) decoded.recycle()

                pageNumber++
                val (pageWidth, pageHeight) = pageSize(mode, transformed.width, transformed.height)
                val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create()
                val pdfPage = document.startPage(info)

                val canvas = pdfPage.canvas
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(
                    transformed,
                    null,
                    targetRect(mode, transformed.width, transformed.height, pageWidth, pageHeight),
                    Paint().apply {
                        isFilterBitmap = true
                        isAntiAlias = true
                        if (page.scanFilter) colorFilter = scanColorFilter()
                    }
                )
                document.finishPage(pdfPage)
                transformed.recycle()
            }

            FileOutputStream(output).use { stream -> document.writeTo(stream) }
            return output.length()
        } finally {
            document.close()
        }
    }

    /** Renders the little thumbnail used in the page grid. */
    fun renderPreview(page: PdfPage): Bitmap? {
        val decoded = decodeScaled(page.sourcePath, PREVIEW_EDGE) ?: return null
        val transformed = transform(decoded, page.crop, page.rotation)
        if (transformed !== decoded) decoded.recycle()
        val filtered = applyScanFilter(transformed, page.scanFilter)
        if (filtered !== transformed) transformed.recycle()
        return filtered
    }

    /**
     * Decodes [path] so that its longest edge is at most [maxEdge]. The sample size is chosen in
     * powers of two so the decoder can do the scaling for free.
     */
    fun decodeScaled(path: String, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2

        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(path, options) ?: return null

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

    /** Crops to [crop] and then rotates by [degrees]. */
    fun transform(bitmap: Bitmap, crop: NormalizedRect, degrees: Int): Bitmap {
        val left = (crop.left * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
        val top = (crop.top * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
        val right = (crop.right * bitmap.width).roundToInt().coerceIn(left + 1, bitmap.width)
        val bottom = (crop.bottom * bitmap.height).roundToInt().coerceIn(top + 1, bitmap.height)

        val rotation = ((degrees % 360) + 360) % 360
        val isWholeImage = left == 0 && top == 0 && right == bitmap.width && bottom == bitmap.height
        if (isWholeImage && rotation == 0) return bitmap

        val matrix = if (rotation == 0) null else Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top, matrix, true)
    }

    /** Greyscale + contrast: the look of a scanned page, done entirely on-device. */
    fun applyScanFilter(bitmap: Bitmap, enabled: Boolean): Bitmap {
        if (!enabled) return bitmap
        val filtered = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(filtered).apply {
            drawColor(Color.WHITE)
            drawBitmap(
                bitmap,
                0f,
                0f,
                Paint().apply {
                    isFilterBitmap = true
                    colorFilter = scanColorFilter()
                }
            )
        }
        return filtered
    }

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

    private fun pageSize(mode: PageSizeMode, imageWidth: Int, imageHeight: Int): Pair<Int, Int> =
        when (mode) {
            PageSizeMode.A4 -> A4_WIDTH to A4_HEIGHT
            PageSizeMode.MATCH_PHOTO -> {
                val longSide = A4_HEIGHT.toFloat()
                if (imageWidth >= imageHeight) {
                    longSide.toInt() to (longSide * imageHeight / imageWidth).roundToInt().coerceAtLeast(1)
                } else {
                    (longSide * imageWidth / imageHeight).roundToInt().coerceAtLeast(1) to longSide.toInt()
                }
            }
        }

    private fun targetRect(
        mode: PageSizeMode,
        imageWidth: Int,
        imageHeight: Int,
        pageWidth: Int,
        pageHeight: Int
    ): RectF {
        if (mode == PageSizeMode.MATCH_PHOTO) {
            return RectF(0f, 0f, pageWidth.toFloat(), pageHeight.toFloat())
        }
        val availableWidth = pageWidth - 2 * A4_MARGIN
        val availableHeight = pageHeight - 2 * A4_MARGIN
        val scale = min(availableWidth / imageWidth, availableHeight / imageHeight)
        val width = imageWidth * scale
        val height = imageHeight * scale
        val left = (pageWidth - width) / 2f
        val top = (pageHeight - height) / 2f
        return RectF(left, top, left + width, top + height)
    }
}
