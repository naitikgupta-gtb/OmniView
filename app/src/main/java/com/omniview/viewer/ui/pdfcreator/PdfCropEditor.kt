package com.omniview.viewer.ui.pdfcreator

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min

/**
 * Manual crop for one page.
 *
 * The picture is shown exactly as it will appear on the page — same rotation, same mirror —
 * and the rectangle is picked in that view. On "Apply" the rectangle is converted back into the
 * stored photo's own space, so the crop stays glued to the picture when the page is rotated
 * later. Everything happens on-device: there is no auto-detect of page borders (that is what
 * online scanner services do, and it would break the "no internet" promise).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfCropEditor(
    page: PdfPage,
    onCancel: () -> Unit,
    onApply: (NormalizedRect) -> Unit
) {
    var displayCrop by remember(page.id) { mutableStateOf<NormalizedRect?>(null) }
    val dragMode = remember { mutableStateOf<DragMode?>(null) }

    // The crop editor is not a navigation destination of its own, so the system back button
    // has to be handled here — otherwise it would leave the whole app.
    BackHandler(onBack = onCancel)

    val display by produceState<DisplayImage?>(null, page.sourcePath, page.rotation, page.sourceRotation, page.sourceMirrored) {
        value = withContext(Dispatchers.IO) { buildDisplayImage(page) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Crop page") },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancel")
                    }
                },
                actions = {
                    TextButton(onClick = { displayCrop = NormalizedRect.FULL }) { Text("Reset") }
                }
            )
        },
        bottomBar = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End
            ) {
                TextButton(onClick = onCancel) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = display != null,
                    onClick = {
                        val current = display ?: return@Button
                        val crop = displayCrop ?: return@Button
                        val transform = PageTransform.matrix(
                            page.rotation,
                            page.sourceRotation,
                            page.sourceMirrored
                        )
                        onApply(
                            PageTransform.displayToSource(crop, transform, current.rawWidth, current.rawHeight)
                        )
                    }
                ) { Text("Apply") }
            }
        }
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(padding).background(ComposeColor(0xFF101012))
        ) {
            val density = LocalDensity.current
            val availableWidth = with(density) { maxWidth.toPx() }
            val availableHeight = with(density) { maxHeight.toPx() }
            val current = display

            if (current != null) {
                val aspect = current.bitmap.width.toFloat() / current.bitmap.height
                var imageWidth = availableWidth
                var imageHeight = imageWidth / aspect
                if (imageHeight > availableHeight) {
                    imageHeight = availableHeight
                    imageWidth = imageHeight * aspect
                }
                val offsetX = (availableWidth - imageWidth) / 2f
                val offsetY = (availableHeight - imageHeight) / 2f

                val crop = displayCrop
                    ?: PageTransform.sourceToDisplay(
                        page.crop,
                        PageTransform.matrix(page.rotation, page.sourceRotation, page.sourceMirrored),
                        current.bitmap.width,
                        current.bitmap.height
                    )

                val handlePx = with(density) { 26.dp.toPx() }
                val strokePx = with(density) { 2.dp.toPx() }

                Box(Modifier.fillMaxSize()) {
                    Image(
                        bitmap = current.bitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(imageWidth, imageHeight, offsetX, offsetY) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        dragMode.value = hitTest(offset, offsetX, offsetY, imageWidth, imageHeight, crop)
                                    },
                                    onDrag = { change, dragAmount ->
                                        val mode = dragMode.value ?: return@detectDragGestures
                                        val dx = dragAmount.x / imageWidth
                                        val dy = dragAmount.y / imageHeight
                                        displayCrop = applyDrag(crop, mode, dx, dy)
                                        change.consume()
                                    },
                                    onDragEnd = { dragMode.value = null }
                                )
                            }
                    ) {
                        val left = offsetX + crop.left * imageWidth
                        val top = offsetY + crop.top * imageHeight
                        val right = offsetX + crop.right * imageWidth
                        val bottom = offsetY + crop.bottom * imageHeight

                        // Dim everything outside the crop area.
                        val dim = ComposeColor.Black.copy(alpha = 0.55f)
                        drawRect(color = dim, size = Size(size.width, top.coerceAtLeast(0f)))
                        drawRect(
                            color = dim,
                            topLeft = Offset(0f, bottom),
                            size = Size(size.width, (size.height - bottom).coerceAtLeast(0f))
                        )
                        drawRect(color = dim, size = Size(left.coerceAtLeast(0f), size.height), topLeft = Offset(0f, top))
                        drawRect(
                            color = dim,
                            topLeft = Offset(right, top),
                            size = Size((size.width - right).coerceAtLeast(0f), size.height)
                        )

                        // Crop frame.
                        drawRect(
                            color = ComposeColor.White,
                            topLeft = Offset(left, top),
                            size = Size((right - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f)),
                            style = Stroke(width = strokePx)
                        )

                        // Corner handles.
                        val handle = handlePx
                        listOf(
                            Offset(left, top),
                            Offset(right, top),
                            Offset(left, bottom),
                            Offset(right, bottom)
                        ).forEach { corner ->
                            drawRoundRect(
                                color = ComposeColor.White,
                                topLeft = Offset(corner.x - handle / 2f, corner.y - handle / 2f),
                                size = Size(handle, handle),
                                cornerRadius = CornerRadius(6f, 6f),
                                style = Stroke(width = strokePx)
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The picture as it appears on the page, plus the size of the stored photo it came from. */
private class DisplayImage(
    val bitmap: Bitmap,
    val rawWidth: Int,
    val rawHeight: Int
)

/** Longest edge of the picture shown in the crop editor. */
private const val CROP_EDITOR_EDGE = 1400

/**
 * Renders the photo the way the PDF will show it: EXIF orientation and the page rotation
 * applied, nothing else. The result is a normal upright picture, so the crop editor does not
 * need to deal with matrices.
 */
private fun buildDisplayImage(page: PdfPage): DisplayImage? {
    val source = PdfComposer.decodeForOutput(page.sourcePath, CROP_EDITOR_EDGE) ?: return null
    return try {
        val transform = PageTransform.matrix(page.rotation, page.sourceRotation, page.sourceMirrored)
        val box = PageTransform.bounds(transform, source.width, source.height)
        val width = ceil(box.width()).toInt().coerceAtLeast(1)
        val height = ceil(box.height()).toInt().coerceAtLeast(1)

        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(output)
        canvas.drawColor(Color.WHITE)

        val matrix = Matrix()
        matrix.setTranslate(-box.left, -box.top)
        matrix.postConcat(transform)
        canvas.drawBitmap(
            source,
            matrix,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        )

        DisplayImage(output, source.width, source.height)
    } finally {
        source.recycle()
    }
}

private enum class DragMode { Move, TopLeft, TopRight, BottomLeft, BottomRight }

/** Works out what the finger grabbed: a corner handle, or the middle of the crop area. */
private fun hitTest(
    offset: Offset,
    offsetX: Float,
    offsetY: Float,
    imageWidth: Float,
    imageHeight: Float,
    crop: NormalizedRect
): DragMode? {
    val nx = (offset.x - offsetX) / imageWidth
    val ny = (offset.y - offsetY) / imageHeight
    if (nx < -0.05f || nx > 1.05f || ny < -0.05f || ny > 1.05f) return null

    val threshold = 0.06f
    val nearLeft = abs(nx - crop.left) < threshold
    val nearRight = abs(nx - crop.right) < threshold
    val nearTop = abs(ny - crop.top) < threshold
    val nearBottom = abs(ny - crop.bottom) < threshold

    return when {
        nearLeft && nearTop -> DragMode.TopLeft
        nearRight && nearTop -> DragMode.TopRight
        nearLeft && nearBottom -> DragMode.BottomLeft
        nearRight && nearBottom -> DragMode.BottomRight
        nx > crop.left && nx < crop.right && ny > crop.top && ny < crop.bottom -> DragMode.Move
        else -> null
    }
}

private fun applyDrag(rect: NormalizedRect, mode: DragMode, dx: Float, dy: Float): NormalizedRect {
    val minimum = 0.06f
    return when (mode) {
        DragMode.Move -> {
            val width = rect.width
            val height = rect.height
            val left = (rect.left + dx).coerceIn(0f, 1f - width)
            val top = (rect.top + dy).coerceIn(0f, 1f - height)
            NormalizedRect(left, top, left + width, top + height)
        }
        DragMode.TopLeft -> NormalizedRect(
            (rect.left + dx).coerceIn(0f, rect.right - minimum),
            (rect.top + dy).coerceIn(0f, rect.bottom - minimum),
            rect.right,
            rect.bottom
        )
        DragMode.TopRight -> NormalizedRect(
            rect.left,
            (rect.top + dy).coerceIn(0f, rect.bottom - minimum),
            (rect.right + dx).coerceIn(rect.left + minimum, 1f),
            rect.bottom
        )
        DragMode.BottomLeft -> NormalizedRect(
            (rect.left + dx).coerceIn(0f, rect.right - minimum),
            rect.top,
            rect.right,
            (rect.bottom + dy).coerceIn(rect.top + minimum, 1f)
        )
        DragMode.BottomRight -> NormalizedRect(
            rect.left,
            rect.top,
            (rect.right + dx).coerceIn(rect.left + minimum, 1f),
            (rect.bottom + dy).coerceIn(rect.top + minimum, 1f)
        )
    }
}
