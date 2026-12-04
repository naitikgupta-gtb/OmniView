package com.omniview.viewer.ui.pdfcreator

import android.graphics.Matrix
import android.graphics.RectF
import kotlin.math.min

/**
 * The geometry shared by the PDF page, the preview and the crop editor.
 *
 * A photo is stored in the camera's own layout, which is often not the layout you look at —
 * that is what the EXIF orientation is for. On top of that the user can rotate the page and
 * crop it. All three are handled as a single canvas transform, so the pixels are never
 * re-encoded and never re-sampled.
 */
object PageTransform {

    /**
     * The transform that turns the stored photo into the picture the user sees: the EXIF
     * orientation first, then the rotation applied in the app.
     */
    fun matrix(userRotation: Int, sourceRotation: Int, mirrored: Boolean): Matrix {
        val matrix = Matrix()
        matrix.setRotate(normalizeDegrees(userRotation).toFloat())
        if (mirrored) matrix.postConcat(Matrix().apply { setScale(-1f, 1f) })
        if (sourceRotation != 0) matrix.postConcat(Matrix().apply { setRotate(sourceRotation.toFloat()) })
        return matrix
    }

    /** The box the photo occupies once the transform has been applied. */
    fun bounds(matrix: Matrix, width: Int, height: Int): RectF {
        val points = floatArrayOf(
            0f, 0f,
            width.toFloat(), 0f,
            width.toFloat(), height.toFloat(),
            0f, height.toFloat()
        )
        matrix.mapPoints(points)
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (i in points.indices step 2) {
            left = min(left, points[i])
            right = maxOf(right, points[i])
            top = min(top, points[i + 1])
            bottom = maxOf(bottom, points[i + 1])
        }
        return RectF(left, top, right, bottom)
    }

    /**
     * Turns a crop picked in the displayed (rotated) picture into the equivalent crop of the
     * stored photo, so that the crop stays glued to the picture when the page is rotated.
     */
    fun displayToSource(
        displayCrop: NormalizedRect,
        matrix: Matrix,
        rawWidth: Int,
        rawHeight: Int
    ): NormalizedRect {
        val box = bounds(matrix, rawWidth, rawHeight)
        val left = box.left + displayCrop.left * box.width()
        val top = box.top + displayCrop.top * box.height()
        val right = box.left + displayCrop.right * box.width()
        val bottom = box.top + displayCrop.bottom * box.height()

        val inverse = Matrix()
        if (!matrix.invert(inverse)) return displayCrop
        val points = floatArrayOf(left, top, right, top, right, bottom, left, bottom)
        inverse.mapPoints(points)

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in points.indices step 2) {
            minX = min(minX, points[i])
            maxX = maxOf(maxX, points[i])
            minY = min(minY, points[i + 1])
            maxY = maxOf(maxY, points[i + 1])
        }
        return NormalizedRect(
            left = (minX / rawWidth).coerceIn(0f, 1f),
            top = (minY / rawHeight).coerceIn(0f, 1f),
            right = (maxX / rawWidth).coerceIn(0f, 1f),
            bottom = (maxY / rawHeight).coerceIn(0f, 1f)
        )
    }

    /** The crop of the stored photo, in the displayed picture's coordinates. */
    fun sourceToDisplay(
        sourceCrop: NormalizedRect,
        matrix: Matrix,
        rawWidth: Int,
        rawHeight: Int
    ): NormalizedRect {
        val left = sourceCrop.left * rawWidth
        val top = sourceCrop.top * rawHeight
        val right = sourceCrop.right * rawWidth
        val bottom = sourceCrop.bottom * rawHeight

        val points = floatArrayOf(left, top, right, top, right, bottom, left, bottom)
        matrix.mapPoints(points)

        val box = bounds(matrix, rawWidth, rawHeight)
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in points.indices step 2) {
            minX = min(minX, points[i])
            maxX = maxOf(maxX, points[i])
            minY = min(minY, points[i + 1])
            maxY = maxOf(maxY, points[i + 1])
        }
        return NormalizedRect(
            left = ((minX - box.left) / box.width()).coerceIn(0f, 1f),
            top = ((minY - box.top) / box.height()).coerceIn(0f, 1f),
            right = ((maxX - box.left) / box.width()).coerceIn(0f, 1f),
            bottom = ((maxY - box.top) / box.height()).coerceIn(0f, 1f)
        )
    }

    private fun normalizeDegrees(degrees: Int): Int = ((degrees % 360) + 360) % 360
}
