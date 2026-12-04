package com.omniview.viewer.ui.pdfcreator

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.RotateLeft
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import com.omniview.viewer.util.formatFileSize
import java.io.File

/** How many pages one PDF may hold. Keeps the memory ceiling in a sensible place. */
private const val MAX_PAGES = 50

/**
 * Turns photos into a PDF: pick them from the gallery or shoot them with the camera, then
 * reorder, rotate, crop or filter them before saving the result to Downloads.
 *
 * No camera permission is needed — the system camera app takes the picture and hands back a
 * file, and the system photo picker hands back the photos the user chose. Nothing is uploaded
 * anywhere; the app has no internet permission at all.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfCreatorScreen(
    onBack: () -> Unit,
    onOpenPdf: (String) -> Unit
) {
    val viewModel: PdfCreatorViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current

    var showAddSheet by remember { mutableStateOf(false) }
    var actionPageId by remember { mutableStateOf<Long?>(null) }
    var cropPageId by remember { mutableStateOf<Long?>(null) }
    var pendingCapture by remember { mutableStateOf<File?>(null) }
    var showSaveDialog by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf("") }
    var fallbackName by remember { mutableStateOf(defaultPdfName()) }

    val pickImages = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(MAX_PAGES)
    ) { uris -> viewModel.addFromUris(uris) }

    val takePicture = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCapture
        pendingCapture = null
        if (success && file != null) viewModel.addFromFile(file) else file?.delete()
    }

    val startCamera = {
        val folder = File(context.cacheDir, "pdf_capture").apply { if (!exists()) mkdirs() }
        val file = File(folder, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingCapture = file
        takePicture.launch(uri)
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is PdfCreatorEvent.Saved -> {
                    Toast.makeText(
                        context,
                        "Saved to ${event.location} (${formatFileSize(event.sizeBytes)})",
                        Toast.LENGTH_LONG
                    ).show()
                    onOpenPdf(event.viewerPath)
                }
                is PdfCreatorEvent.Failed ->
                    Toast.makeText(context, event.message, Toast.LENGTH_LONG).show()
                is PdfCreatorEvent.Info ->
                    Toast.makeText(context, event.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    val cropPage = state.pages.firstOrNull { it.id == cropPageId }
    if (cropPage != null) {
        PdfCropEditor(
            page = cropPage,
            onCancel = { cropPageId = null },
            onApply = { rect ->
                viewModel.setCrop(cropPage.id, rect)
                cropPageId = null
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Create PDF", fontWeight = FontWeight.SemiBold)
                        if (state.pages.isNotEmpty()) {
                            Text(
                                "${state.pages.size} page${if (state.pages.size == 1) "" else "s"}",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    var showSizeMenu by remember { mutableStateOf(false) }
                    var showQualityMenu by remember { mutableStateOf(false) }

                    Box {
                        IconButton(onClick = { showSizeMenu = true }) {
                            Icon(Icons.Filled.AspectRatio, contentDescription = "Page size")
                        }
                        DropdownMenu(
                            expanded = showSizeMenu,
                            onDismissRequest = { showSizeMenu = false }
                        ) {
                            PageSizeMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(mode.label)
                                            Text(
                                                mode.description,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        viewModel.setPageSizeMode(mode)
                                        showSizeMenu = false
                                    }
                                )
                            }
                        }
                    }

                    Box {
                        IconButton(onClick = { showQualityMenu = true }) {
                            Icon(Icons.Filled.Tune, contentDescription = "Quality")
                        }
                        DropdownMenu(
                            expanded = showQualityMenu,
                            onDismissRequest = { showQualityMenu = false }
                        ) {
                            PdfQuality.entries.forEach { quality ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(quality.label)
                                            Text(
                                                quality.description,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        viewModel.setQuality(quality)
                                        showQualityMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { showAddSheet = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add page")
                    }
                    Button(
                        onClick = {
                            fallbackName = defaultPdfName()
                            nameInput = fallbackName
                            showSaveDialog = true
                        },
                        enabled = state.pages.isNotEmpty() && !state.isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Create PDF")
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            if (state.pages.isEmpty()) {
                EmptyCreatorState(
                    onGallery = {
                        pickImages.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onCamera = startCamera
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    itemsIndexed(state.pages, key = { _, page -> page.id }) { index, page ->
                        PageCard(
                            number = index + 1,
                            preview = state.previews[page.id],
                            onClick = { actionPageId = page.id }
                        )
                    }
                }
            }

            if (state.isBusy) {
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(shape = RoundedCornerShape(16.dp)) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(state.busyLabel, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        val finalName = sanitizePdfName(nameInput, fallbackName)
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("Save PDF as") },
            text = {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    singleLine = true,
                    label = { Text("File name") },
                    supportingText = { Text("Saved as $finalName in Download/OmniView") },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showSaveDialog = false
                    viewModel.buildPdf(nameInput)
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showAddSheet) {
        ModalBottomSheet(onDismissRequest = { showAddSheet = false }) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text(
                    "Add a page",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                ListItem(
                    headlineContent = { Text("Choose from gallery") },
                    supportingContent = { Text("Pick one photo or many at once") },
                    leadingContent = { Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        pickImages.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
                ListItem(
                    headlineContent = { Text("Take a photo") },
                    supportingContent = { Text("Opens the camera app — no camera permission needed") },
                    leadingContent = { Icon(Icons.Filled.PhotoCamera, contentDescription = null) },
                    modifier = Modifier.clickable {
                        showAddSheet = false
                        startCamera()
                    }
                )
            }
        }
    }

    val actionPage = state.pages.firstOrNull { it.id == actionPageId }
    if (actionPage != null) {
        val index = state.pages.indexOf(actionPage)
        ModalBottomSheet(onDismissRequest = { actionPageId = null }) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
                Text("Page ${index + 1}", style = MaterialTheme.typography.titleMedium)
                Text(
                    actionPage.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(12.dp))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SheetAction(
                        icon = Icons.Filled.RotateLeft,
                        label = "Rotate left",
                        modifier = Modifier.weight(1f)
                    ) { viewModel.rotate(actionPage.id, -90) }
                    SheetAction(
                        icon = Icons.Filled.RotateRight,
                        label = "Rotate right",
                        modifier = Modifier.weight(1f)
                    ) { viewModel.rotate(actionPage.id, 90) }
                    SheetAction(
                        icon = Icons.Filled.Crop,
                        label = "Crop",
                        modifier = Modifier.weight(1f)
                    ) {
                        actionPageId = null
                        cropPageId = actionPage.id
                    }
                }

                Spacer(Modifier.height(4.dp))

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SheetAction(
                        icon = Icons.Filled.Contrast,
                        label = if (actionPage.scanFilter) "Scan filter on" else "Scan filter",
                        modifier = Modifier.weight(1f)
                    ) { viewModel.toggleScanFilter(actionPage.id) }
                    SheetAction(
                        icon = Icons.Filled.ArrowUpward,
                        label = "Move up",
                        modifier = Modifier.weight(1f)
                    ) { viewModel.move(actionPage.id, -1) }
                    SheetAction(
                        icon = Icons.Filled.ArrowDownward,
                        label = "Move down",
                        modifier = Modifier.weight(1f)
                    ) { viewModel.move(actionPage.id, 1) }
                }

                Spacer(Modifier.height(4.dp))

                SheetAction(
                    icon = Icons.Filled.Delete,
                    label = "Remove page",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    viewModel.delete(actionPage.id)
                    actionPageId = null
                }
            }
        }
    }
}

@Composable
private fun PageCard(
    number: Int,
    preview: android.graphics.Bitmap?,
    onClick: () -> Unit
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.78f)
                .background(Color(0xFF15151A))
        ) {
            preview?.let {
                Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(bottomEnd = 12.dp),
                modifier = Modifier.align(Alignment.TopStart)
            ) {
                Text(
                    "$number",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun SheetAction(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyCreatorState(onGallery: () -> Unit, onCamera: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Icon(
                Icons.Filled.PictureAsPdf,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            Text("No pages yet", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "Add photos from your gallery, or take new ones with the camera. " +
                    "Everything stays on this phone.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onGallery) {
                Icon(Icons.Filled.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Choose photos")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onCamera) {
                Icon(Icons.Filled.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Take a photo")
            }
        }
    }
}
