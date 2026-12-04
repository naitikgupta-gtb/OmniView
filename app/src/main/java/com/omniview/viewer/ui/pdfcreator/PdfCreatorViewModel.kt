package com.omniview.viewer.ui.pdfcreator

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omniview.viewer.util.PdfExporter
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/** Temporary PDFs in the cache folder are dropped once they are this old. */
private const val TWO_HOURS = 2 * 60 * 60 * 1000L

@HiltViewModel
class PdfCreatorViewModel @Inject constructor(
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(PdfCreatorUiState())
    val uiState: StateFlow<PdfCreatorUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<PdfCreatorEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<PdfCreatorEvent> = _events.asSharedFlow()

    private var nextId = 1L

    /**
     * The working copies of the picked photos only live as long as this screen does. They are
     * deleted when the user leaves the PDF creator, so the app is not left holding copies of
     * someone's camera roll.
     */
    override fun onCleared() {
        super.onCleared()
        // viewModelScope is already cancelled at this point, so this one-off cleanup gets its
        // own scope.
        CoroutineScope(Dispatchers.IO).launch { PdfImageStore.clear(context) }
    }

    // ---------------------------------------------------------------- adding pages

    /** Adds the photos the user picked in the system photo picker. */
    fun addFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyLabel = "Adding photos…", busyProgress = 0f) }
            var added = 0
            var failed = 0
            uris.forEachIndexed { index, uri ->
                val id = nextId++
                val imported = withContext(Dispatchers.IO) { PdfImageStore.importUri(context, uri, id) }
                if (imported != null) {
                    addPage(
                        PdfPage(
                            id = id,
                            sourcePath = imported.file.absolutePath,
                            displayName = imported.displayName,
                            sourceRotation = imported.sourceRotation,
                            sourceMirrored = imported.sourceMirrored
                        )
                    )
                    added++
                } else {
                    failed++
                }
                _uiState.update { it.copy(busyProgress = (index + 1).toFloat() / uris.size) }
            }
            _uiState.update { it.copy(isBusy = false) }
            if (failed > 0) {
                _events.tryEmit(
                    PdfCreatorEvent.Info(
                        "Added $added of ${uris.size} photo${if (uris.size == 1) "" else "s"} — the rest could not be read."
                    )
                )
            }
        }
    }

    /** Adds a photo the user just took with the camera. */
    fun addFromFile(file: File) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyLabel = "Adding photo…", busyProgress = 0f) }
            val id = nextId++
            val imported = withContext(Dispatchers.IO) { PdfImageStore.importFile(context, file, id) }
            if (imported != null) {
                addPage(
                    PdfPage(
                        id = id,
                        sourcePath = imported.file.absolutePath,
                        displayName = imported.displayName,
                        sourceRotation = imported.sourceRotation,
                        sourceMirrored = imported.sourceMirrored
                    )
                )
            } else {
                _events.tryEmit(PdfCreatorEvent.Failed("That photo could not be read."))
            }
            _uiState.update { it.copy(isBusy = false) }
        }
    }

    private suspend fun addPage(page: PdfPage) {
        val preview = withContext(Dispatchers.IO) { PdfComposer.renderPreview(page) }
        _uiState.update { state ->
            state.copy(
                pages = state.pages + page,
                previews = if (preview != null) state.previews + (page.id to preview) else state.previews
            )
        }
    }

    // ---------------------------------------------------------------- page actions

    fun rotate(pageId: Long, degrees: Int) = updatePage(pageId) {
        it.copy(rotation = ((it.rotation + degrees) % 360 + 360) % 360)
    }

    fun toggleScanFilter(pageId: Long) = updatePage(pageId) { it.copy(scanFilter = !it.scanFilter) }

    fun setCrop(pageId: Long, crop: NormalizedRect) = updatePage(pageId) { it.copy(crop = crop) }

    /** Moves a page one step up (-1) or down (+1). */
    fun move(pageId: Long, delta: Int) {
        val pages = _uiState.value.pages.toMutableList()
        val index = pages.indexOfFirst { it.id == pageId }
        val target = index + delta
        if (index < 0 || target < 0 || target >= pages.size) return
        val page = pages.removeAt(index)
        pages.add(target, page)
        _uiState.update { it.copy(pages = pages) }
    }

    fun delete(pageId: Long) {
        val page = _uiState.value.pages.firstOrNull { it.id == pageId } ?: return
        _uiState.update {
            it.copy(pages = it.pages.filterNot { p -> p.id == pageId }, previews = it.previews - pageId)
        }
        viewModelScope.launch(Dispatchers.IO) { runCatching { File(page.sourcePath).delete() } }
    }
    private fun updatePage(pageId: Long, change: (PdfPage) -> PdfPage) {
        val current = _uiState.value.pages.firstOrNull { it.id == pageId } ?: return
        val updated = change(current)
        _uiState.update { state ->
            state.copy(pages = state.pages.map { if (it.id == pageId) updated else it })
        }
        viewModelScope.launch {
            val preview = withContext(Dispatchers.IO) { PdfComposer.renderPreview(updated) }
            if (preview != null) {
                _uiState.update { state -> state.copy(previews = state.previews + (pageId to preview)) }
            }
        }
    }

    // ---------------------------------------------------------------- settings

    fun setPageSizeMode(mode: PageSizeMode) = _uiState.update { it.copy(pageSizeMode = mode) }

    fun setQuality(quality: PdfQuality) = _uiState.update { it.copy(quality = quality) }

    // ---------------------------------------------------------------- building

    /** Builds the PDF, saves it to Downloads and reports where it went. */
    fun buildPdf(requestedName: String? = null) {
        val state = _uiState.value
        if (state.pages.isEmpty() || state.isBusy) return

        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyLabel = "Building PDF…", busyProgress = 0f) }
            val fileName = sanitizePdfName(requestedName)
            val output = File(File(context.cacheDir, "pdf_out"), fileName)

            val result = runCatching {
                withContext(Dispatchers.IO) {
                    pruneOldOutputs(output.parentFile)
                    val composed = PdfComposer.compose(state.pages, state.pageSizeMode, state.quality, output)
                    val published = PdfExporter.publishToDownloads(context, output, fileName)
                    composed to published
                }
            }

            _uiState.update { it.copy(isBusy = false) }
            result.onSuccess { (composed, published) ->
                val openable = published.file?.absolutePath ?: output.absolutePath
                if (composed.reducedQuality) {
                    _events.tryEmit(
                        PdfCreatorEvent.Info(
                            "This device ran out of memory for full resolution, so the PDF was saved at a slightly smaller size."
                        )
                    )
                }
                _events.tryEmit(PdfCreatorEvent.Saved(openable, published.location, composed.sizeBytes))
            }.onFailure { error ->
                _events.tryEmit(PdfCreatorEvent.Failed(error.message ?: "The PDF could not be created."))
            }
        }
    }

    /** Keeps the temporary output folder from filling up with PDFs that were never opened. */
    private fun pruneOldOutputs(folder: File) {
        val cutoff = System.currentTimeMillis() - TWO_HOURS
        folder.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) file.delete()
        }
    }
}
