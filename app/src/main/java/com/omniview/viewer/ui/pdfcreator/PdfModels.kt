package com.omniview.viewer.ui.pdfcreator

/**
 * How big each page of the finished PDF should be.
 *
 * [A4] gives every page the classic 595 x 842 pt sheet, with the photo fitted inside a margin.
 * [MATCH_PHOTO] gives every page the shape of its own photo (longest side = A4 length), so the
 * page is never bigger than the picture it holds.
 */
enum class PageSizeMode(val label: String, val description: String) {
    A4("A4 page", "Every page is a standard A4 sheet"),
    MATCH_PHOTO("Photo size", "Each page matches its photo's shape")
}

/**
 * Trade-off between file size and sharpness.
 *
 * The longest edge of the image embedded in the PDF decides both: a smaller edge means fewer
 * pixels, which means a smaller file — and fewer pixels per inch when the page is printed.
 */
enum class PdfQuality(val label: String, val maxEdgePx: Int, val description: String) {
    SMALL("Small file", 1240, "Lightest file, good for quick sharing"),
    BALANCED("Balanced", 1860, "Good size and sharpness for most uses"),
    SHARP("Sharp", 2480, "Best detail, largest file")
}

/**
 * A crop rectangle expressed as fractions (0..1) of the source image, so it stays valid no
 * matter what resolution the image is decoded at.
 */
data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    companion object {
        val FULL = NormalizedRect(0f, 0f, 1f, 1f)
    }
}

/** One page of the PDF being built. */
data class PdfPage(
    val id: Long,
    /** Local working copy of the photo (already upright, already downscaled). */
    val sourcePath: String,
    val displayName: String,
    /** 0, 90, 180 or 270. */
    val rotation: Int = 0,
    val crop: NormalizedRect = NormalizedRect.FULL,
    /** Greyscale + contrast, the "scanner" look. */
    val scanFilter: Boolean = false
)

data class PdfCreatorUiState(
    val pages: List<PdfPage> = emptyList(),
    /** Small thumbnails of the pages, keyed by page id. */
    val previews: Map<Long, android.graphics.Bitmap> = emptyMap(),
    val pageSizeMode: PageSizeMode = PageSizeMode.MATCH_PHOTO,
    val quality: PdfQuality = PdfQuality.BALANCED,
    val isBusy: Boolean = false,
    val busyLabel: String = "",
    val busyProgress: Float = 0f
)

/** One-shot things the screen has to react to (navigate, show a message). */
sealed interface PdfCreatorEvent {
    /** The PDF was built and saved. [viewerPath] is a local file the in-app viewer can open. */
    data class Saved(val viewerPath: String, val location: String, val sizeBytes: Long) : PdfCreatorEvent
    data class Failed(val message: String) : PdfCreatorEvent
    data class Info(val message: String) : PdfCreatorEvent
}
