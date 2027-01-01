package com.kvt.jarvis.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kvt.jarvis.JarvisUiState
import com.kvt.jarvis.JarvisViewModel
import com.kvt.jarvis.ai.AiProvider
import com.kvt.jarvis.ai.LocalModelSpec
import com.kvt.jarvis.ai.ModelCatalog
import com.kvt.jarvis.ui.theme.JarvisColors

private enum class ModelFilter(val label: String) {
    ALL("All"),
    GEMMA("Google Gemma"),
    TAMIL("Best Tamil"),
    FAST("Light (<1.1 GB)"),
    DOWNLOADED("Downloaded")
}

@Composable
fun ModelHubScreen(
    state: JarvisUiState,
    vm: JarvisViewModel,
    onOpenGeminiSettings: () -> Unit
) {
    var filter by remember { mutableStateOf(ModelFilter.ALL) }
    val customPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) vm.loadGemmaModel(uri)
    }

    val totalRamGb = state.hardwareReport?.totalRamGb ?: 0.0
    val filteredModels = remember(filter, state.downloadedModelIds, totalRamGb) {
        val prioritized = ModelCatalog.prioritizeForDevice(totalRamGb)
        prioritized.filter { m ->
            when (filter) {
                ModelFilter.ALL -> true
                ModelFilter.GEMMA -> m.family.contains("Gemma", ignoreCase = true)
                ModelFilter.TAMIL -> m.tamilRating in setOf("Very Good", "Best Offline")
                ModelFilter.FAST -> m.isCompactFast
                ModelFilter.DOWNLOADED -> m.id in state.downloadedModelIds
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(JarvisColors.Background)
    ) {
        // Header + Native Runtime status
        Surface(color = JarvisColors.Surface) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            "On-Device Model Hub",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (state.nativeLlamaAvailable)
                                "${state.accelerationInfo} • ${"%.1f".format(totalRamGb)} GB RAM"
                            else
                                "Native llama.cpp library missing in this build",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.nativeLlamaAvailable) JarvisColors.Emerald else JarvisColors.Amber
                        )
                    }
                    OutlinedButton(onClick = { customPicker.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.AttachFile, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import .gguf", style = MaterialTheme.typography.labelSmall)
                    }
                }

                // Filter chips
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ModelFilter.entries.forEach { f ->
                        FilterChip(
                            selected = filter == f,
                            onClick = { filter = f },
                            label = {
                                Text(
                                    if (f == ModelFilter.ALL) "All (${ModelCatalog.ALL_FREE_MODELS.size})" else f.label,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        )
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (ModelCatalog.SINGLE_MODEL_ONLY_MODE) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFF0E2936)),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, JarvisColors.Cyan.copy(alpha = 0.55f), RoundedCornerShape(16.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                "Single-Model Stage Active",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = JarvisColors.Cyan
                            )
                            Text(
                                "Only Dolphin 3.0 Qwen 2.5 1.5B (Q4_K_M) is enabled in the active pipeline. " +
                                    "All other catalog entries and downloaded files remain preserved on disk.",
                                style = MaterialTheme.typography.labelSmall,
                                color = JarvisColors.TextPrimary
                            )
                        }
                    }
                }
            } else {
                // Quick card linking to Cloud Gemini API option
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = JarvisColors.SurfaceElevated),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Want 0 GB storage & fastest Tamil?", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Use Cloud Gemini API (gemini-3.5-flash-lite / gemini-3.8-flash) with your AI Studio key.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = JarvisColors.TextSecondary
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            TextButton(onClick = onOpenGeminiSettings) {
                                Text(if (state.aiProvider == AiProvider.CLOUD_GEMINI && state.geminiApiKeyConfigured) "Active" else "Setup")
                            }
                        }
                    }
                }
            }

            if (filteredModels.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "No downloaded models yet. Switch to 'All (${ModelCatalog.ALL_FREE_MODELS.size})' and tap Download on Dolphin 3.0 Qwen 2.5 1.5B!",
                            style = MaterialTheme.typography.bodySmall,
                            color = JarvisColors.TextSecondary
                        )
                    }
                }
            }

            val orderedModels = if (ModelCatalog.SINGLE_MODEL_ONLY_MODE) {
                filteredModels.sortedBy { if (ModelCatalog.isEnabledInCurrentStage(it)) 0 else 1 }
            } else {
                filteredModels
            }

            items(orderedModels, key = { it.id }) { spec ->
                val isDownloaded = spec.id in state.downloadedModelIds
                val isActive = state.activeLocalModelId == spec.id && state.modelLoaded &&
                    state.aiProvider == AiProvider.LOCAL_GEMMA
                val progress = state.activeDownload?.takeIf { it.modelId == spec.id }
                val ramOk = totalRamGb <= 0.0 || totalRamGb >= spec.minRamGb - 0.3
                val enabledForStage = ModelCatalog.isEnabledInCurrentStage(spec)

                ModelCatalogCard(
                    spec = spec,
                    isDownloaded = isDownloaded,
                    isActive = isActive,
                    enabledForStage = enabledForStage,
                    ramFits = ramOk,
                    busy = state.aiBusy,
                    downloadActive = progress?.isActive == true,
                    downloadFraction = progress?.fraction ?: 0f,
                    downloadSpeedMbps = progress?.speedMbps ?: 0.0,
                    downloadBytes = progress?.bytesDownloaded ?: 0L,
                    downloadError = progress?.error,
                    onDownload = { vm.downloadModel(spec) },
                    onCancel = { vm.cancelModelDownload() },
                    onLoad = { vm.loadCatalogModel(spec) },
                    onDelete = { vm.deleteCatalogModel(spec) }
                )
            }

            item {
                Text(
                    "Note: Models download directly into app-private storage (filesDir/models/) from Hugging Face. " +
                        "Review each model's license terms (Gemma, Llama, Qwen, MIT, Apache 2.0) before distributing.",
                    style = MaterialTheme.typography.labelSmall,
                    color = JarvisColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun ModelCatalogCard(
    spec: LocalModelSpec,
    isDownloaded: Boolean,
    isActive: Boolean,
    enabledForStage: Boolean,
    ramFits: Boolean,
    busy: Boolean,
    downloadActive: Boolean,
    downloadFraction: Float,
    downloadSpeedMbps: Double,
    downloadBytes: Long,
    downloadError: String?,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onLoad: () -> Unit,
    onDelete: () -> Unit
) {
    val borderColor = if (isActive) JarvisColors.Emerald else JarvisColors.CardBorder
    Card(
        colors = CardDefaults.cardColors(containerColor = JarvisColors.Surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(if (isActive) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(16.dp))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        spec.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isActive) JarvisColors.Emerald else JarvisColors.Cyan,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(spec.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "${spec.family} • ${spec.quantization} • ${spec.sizeLabel} • Tamil: ${spec.tamilRating}",
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.TextSecondary
                    )
                }
                val isHeavy = spec.sizeBytes >= 1_850_000_000L
                Surface(
                    color = when {
                        !ramFits -> Color(0xFF3A1B1B)
                        isHeavy -> Color(0xFF3A2810)
                        else -> JarvisColors.SurfaceElevated
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(
                        when {
                            !ramFits -> "Low RAM"
                            isHeavy -> "Slow on 8GB"
                            else -> "Fast • ${"%.0f".format(spec.minRamGb)}GB+"
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            !ramFits -> JarvisColors.Coral
                            isHeavy -> JarvisColors.Amber
                            else -> JarvisColors.Emerald
                        }
                    )
                }
            }

            Text(
                spec.description,
                style = MaterialTheme.typography.bodySmall,
                color = JarvisColors.TextPrimary
            )

            if (downloadActive) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { downloadFraction },
                        modifier = Modifier.fillMaxWidth(),
                        color = JarvisColors.Cyan
                    )
                    val mbDone = downloadBytes / (1024.0 * 1024.0)
                    val mbTotal = spec.sizeBytes / (1024.0 * 1024.0)
                    Text(
                        "Downloading: ${"%.0f".format(mbDone)} / ${"%.0f".format(mbTotal)} MB " +
                            "(${(downloadFraction * 100).toInt()}%) • ${"%.1f".format(downloadSpeedMbps)} MB/s",
                        style = MaterialTheme.typography.labelSmall,
                        color = JarvisColors.Cyan
                    )
                }
            } else if (!downloadError.isNullOrBlank()) {
                Text(downloadError, style = MaterialTheme.typography.labelSmall, color = JarvisColors.Amber)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when {
                    downloadActive -> {
                        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Pause, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Pause / Cancel")
                        }
                    }
                    isActive -> {
                        Button(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.CheckCircle, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Loaded & Active")
                        }
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete model", tint = JarvisColors.TextSecondary)
                        }
                    }
                    isDownloaded -> {
                        Button(
                            onClick = onLoad,
                            enabled = enabledForStage && !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (enabledForStage) "Load Model" else "Disabled (Single-Model Stage)")
                        }
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = "Delete model", tint = JarvisColors.TextSecondary)
                        }
                    }
                    else -> {
                        Button(
                            onClick = onDownload,
                            enabled = enabledForStage,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (enabledForStage) "Download Free (${spec.sizeLabel})" else "Paused (Single-Model Stage)")
                        }
                    }
                }
            }
        }
    }
}
