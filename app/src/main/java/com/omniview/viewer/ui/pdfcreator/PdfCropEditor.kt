package com.omniview.viewer.ui.pdfcreator

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.io.File
import kotlin.math.abs

/**
 * Manual crop for one page.
 *
 * The rectangle is stored as fractions of the picture, so the same crop keeps working after the
 * image is re-decoded at a different size for the PDF. Everything happens on-device: there is no
 * auto-detect of page borders (that is what online scanner services do, and it would break the
 * "no internet" promise).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfCropEditor(
    imagePath: String,
    initialCrop: NormalizedRect,
    onCancel: () -> Unit,
    onApply: (NormalizedRect) -> Unit
) {
    var crop by remember { mutableStateOf(initialCrop) }
    val dragMode = remember { mutableStateOf<DragMode?>(null) }

    // The crop editor is not a navigation destination of its own, so the system back button
    // has to be handled here — otherwise it would leave the whole app.
    BackHandler(onBack = onCancel)

    val aspect by produceState<Float?>(null, imagePath) {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(imagePath, options)
        value = if (options.outWidth > 0 && options.outHeight > 0) {
            options.outWidth.toFloat() / options.outHeight
        } else {
            null
        }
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
                    TextButton(onClick = { crop = NormalizedRect.FULL }) { Text("Reset") }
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
                Button(onClick = { onApply(crop) }) { Text("Apply") }
            }
        }
    ) { padding ->
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize().padding(padding).background(Color(0xFF101012))
        ) {
            val density = LocalDensity.current
            val boxWidth = with(density) { maxWidth.toPx() }
            val boxHeight = with(density) { maxHeight.toPx() }
            val imageAspect = aspect

            var imageWidth = boxWidth
            var imageHeight = if (imageAspect != null && imageAspect > 0f) boxWidth / imageAspect else boxHeight
            if (imageHeight > boxHeight) {
                imageHeight = boxHeight
                imageWidth = if (imageAspect != null && imageAspect > 0f) boxHeight * imageAspect else boxWidth
            }
            val imageLeft = (boxWidth - imageWidth) / 2f
            val imageTop = (boxHeight - imageHeight) / 2f

            AsyncImage(
                model = File(imagePath),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )

            val handlePx = with(density) { 26.dp.toPx() }
            val strokePx = with(density) { 2.dp.toPx() }

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(imageLeft, imageTop, imageWidth, imageHeight) {
                        detectDragGestures(
                            onDragStart = { offset ->
                                dragMode.value = hitTest(offset, imageLeft, imageTop, imageWidth, imageHeight, crop)
                            },
                            onDrag = { change, dragAmount ->
                                val mode = dragMode.value ?: return@detectDragGestures
                                val dx = dragAmount.x / imageWidth
                                val dy = dragAmount.y / imageHeight
                                crop = applyDrag(crop, mode, dx, dy)
                                change.consume()
                            },
                            onDragEnd = { dragMode.value = null }
                        )
                    }
            ) {
                val left = imageLeft + crop.left * imageWidth
                val top = imageTop + crop.top * imageHeight
                val right = imageLeft + crop.right * imageWidth
                val bottom = imageTop + crop.bottom * imageHeight

                // Dim everything outside the crop area.
                val dim = Color.Black.copy(alpha = 0.55f)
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
                    color = Color.White,
                    topLeft = Offset(left, top),
                    size = Size((right - left).coerceAtLeast(0f), (bottom - top).coerceAtLeast(0f)),
                    style = Stroke(width = strokePx)
                )

                // Corner handles.
                val handle = handlePx
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(left - handle / 2f, top - handle / 2f),
                    size = Size(handle, handle),
                    cornerRadius = CornerRadius(6f, 6f),
                    style = Stroke(width = strokePx)
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(right - handle / 2f, top - handle / 2f),
                    size = Size(handle, handle),
                    cornerRadius = CornerRadius(6f, 6f),
                    style = Stroke(width = strokePx)
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(left - handle / 2f, bottom - handle / 2f),
                    size = Size(handle, handle),
                    cornerRadius = CornerRadius(6f, 6f),
                    style = Stroke(width = strokePx)
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(right - handle / 2f, bottom - handle / 2f),
                    size = Size(handle, handle),
                    cornerRadius = CornerRadius(6f, 6f),
                    style = Stroke(width = strokePx)
                )
            }
        }
    }
}

private enum class DragMode { Move, TopLeft, TopRight, BottomLeft, BottomRight }

/** Works out what the finger grabbed: a corner handle, or the middle of the crop area. */
private fun hitTest(
    offset: Offset,
    imageLeft: Float,
    imageTop: Float,
    imageWidth: Float,
    imageHeight: Float,
    crop: NormalizedRect
): DragMode? {
    val nx = (offset.x - imageLeft) / imageWidth
    val ny = (offset.y - imageTop) / imageHeight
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
