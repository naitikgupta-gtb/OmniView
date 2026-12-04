package com.omniview.viewer.ui.pdfcreator

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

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
 * [PdfQuality.ORIGINAL] keeps every pixel of the photo — nothing is scaled down, so the PDF
 * holds the picture at the resolution it was taken in. The other settings cap the longest edge
 * of the embedded image, which makes the file smaller but throws pixels away.
 */
enum class PdfQuality(val label: String, val maxEdgePx: Int, val description: String) {
    ORIGINAL("Full resolution", 0, "Keeps every pixel of the photo — largest file"),
    SHARP("Sharp", 2480, "Very high quality, much smaller file"),
    BALANCED("Balanced", 1860, "Good quality, smaller file"),
    SMALL("Small file", 1240, "Lightest file")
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
    /** Local working copy of the photo — the original file, untouched. */
    val sourcePath: String,
    val displayName: String,
    /** EXIF orientation of the photo: 0, 90, 180 or 270 degrees. */
    val sourceRotation: Int = 0,
    /** EXIF mirror flag. */
    val sourceMirrored: Boolean = false,
    /** Rotation the user applied on top of that: 0, 90, 180 or 270. */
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
    val quality: PdfQuality = PdfQuality.ORIGINAL,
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

/** The name a PDF gets when the user did not pick one. */
fun defaultPdfName(): String =
    "OmniView_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".pdf"

/**
 * Turns whatever the user typed into a name that is safe to write to disk.
 *
 * Slashes and the other characters Android does not allow in a file name are dropped, the
 * extension is added when it is missing, and an empty result falls back to [fallback].
 */
fun sanitizePdfName(requested: String?, fallback: String = defaultPdfName()): String {
    if (requested.isNullOrBlank()) return fallback
    val cleaned = requested.trim()
        .replace(Regex("[\\\\/:*?\"<>|]"), "")
        .replace(Regex("[\\u0000-\\u001F]"), "")
        .trim()
        .trim('.')
    if (cleaned.isEmpty() || cleaned.equals("pdf", ignoreCase = true)) return fallback
    return if (cleaned.endsWith(".pdf", ignoreCase = true)) cleaned else "$cleaned.pdf"
}
