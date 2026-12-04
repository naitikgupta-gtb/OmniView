package com.omniview.viewer.util

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Publishes a finished PDF into the device's Downloads folder.
 *
 * Android 10 (API 29) introduced scoped storage: from there on the app may not write into
 * public folders with plain file APIs, it has to go through MediaStore. Older releases still
 * accept a normal file write, which is what the [WRITE_EXTERNAL_STORAGE] permission is for.
 */
object PdfExporter {

    /** Folder created inside Downloads. */
    const val FOLDER = "OmniView"

    data class Published(
        /** The real file, when the platform allowed a direct write. */
        val file: File?,
        /** The MediaStore entry, when the file was published through the content resolver. */
        val uri: Uri?,
        /** Human readable location, e.g. "Download/OmniView/scan.pdf". */
        val location: String
    )

    suspend fun publishToDownloads(context: Context, source: File, fileName: String): Published =
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishViaMediaStore(context, source, fileName)
            } else {
                publishDirectly(context, source, fileName)
            }
        }

    private fun publishViaMediaStore(context: Context, source: File, fileName: String): Published {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Could not create the file in Downloads")

        try {
            resolver.openOutputStream(uri)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IOException("Could not write to Downloads")
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }

        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)

        return Published(
            file = null,
            uri = uri,
            location = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/$fileName"
        )
    }

    private fun publishDirectly(context: Context, source: File, fileName: String): Published {
        @Suppress("DEPRECATION")
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val folder = File(downloads, FOLDER)
        if (!folder.exists() && !folder.mkdirs()) {
            throw IOException("Could not create the Downloads folder")
        }
        val target = uniqueFile(folder, fileName)
        source.inputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        return Published(
            file = target,
            uri = null,
            location = "${Environment.DIRECTORY_DOWNLOADS}/$FOLDER/${target.name}"
        )
    }

    /**
     * Never overwrites an older PDF: "scan.pdf" that already exists becomes "scan (1).pdf".
     * (On Android 10+ MediaStore does this on its own; here the file is written directly.)
     */
    private fun uniqueFile(folder: File, fileName: String): File {
        val candidate = File(folder, fileName)
        if (!candidate.exists()) return candidate
        val base = fileName.substringBeforeLast('.', fileName)
        val extension = fileName.substringAfterLast('.', "")
        val suffix = if (extension.isEmpty()) "" else ".$extension"
        var counter = 1
        var next = File(folder, "$base ($counter)$suffix")
        while (next.exists()) {
            counter++
            next = File(folder, "$base ($counter)$suffix")
        }
        return next
    }
}
