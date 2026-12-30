package com.example.ui.components

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.engine.ByokConfig
import com.example.engine.ByokProvider
import com.example.engine.LiteRtLlmRuntime
import com.example.engine.LiteRtRuntimeState
import com.example.ui.viewmodel.ForgeViewModel
import java.util.Locale

@Composable
fun rememberVoicePromptTrigger(
    promptHint: String,
    onResult: (String) -> Unit,
    onUnavailable: () -> Unit
): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { activityResult ->
        if (activityResult.resultCode == Activity.RESULT_OK) {
            val matches = activityResult.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim().orEmpty()
            if (spoken.isNotBlank()) {
                onResult(spoken)
            }
        }
    }

    var confirmSpeech by remember { mutableStateOf(false) }
    if (confirmSpeech) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmSpeech = false },
            title = { Text("Use system speech recognition?") },
            text = { Text("Android may send audio to a speech provider even when offline recognition is requested. Type instead to stay offline.") },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmSpeech = false }) { Text("Cancel") }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmSpeech = false
                    val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(
                            RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                        )
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                        putExtra(RecognizerIntent.EXTRA_PROMPT, promptHint)
                    }
                    try {
                        launcher.launch(speechIntent)
                    } catch (_: ActivityNotFoundException) {
                        onUnavailable()
                    }
                }) { Text("Continue") }
            }
        )
    }
    return { confirmSpeech = true }
}

@Composable
fun AiGenerationProgressCard(
    liteRtState: LiteRtRuntimeState,
    isGeneratingApp: Boolean,
    onStop: () -> Unit
) {
    if (!isGeneratingApp && !liteRtState.isGenerating) return

    StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = liteRtState.loadedModelName?.let { "Generating on-device with $it" }
                        ?: "Building your app...",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = if (liteRtState.loadedBackend.isNotBlank()) {
                        "Running locally on ${liteRtState.loadedBackend}"
                    } else {
                        "Synthesizing interactive screens and local database"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            OutlinedButton(
                onClick = onStop,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("stop_ai_generation_button")
            ) {
                Icon(Icons.Filled.Stop, contentDescription = "Stop generation", modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Stop")
            }
        }
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (liteRtState.streamingPreview.isNotBlank()) {
            CodeTerminalBox(
                title = "Live On-Device Output",
                code = liteRtState.streamingPreview.takeLast(500)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnDeviceNeuralEnginePanel(
    liteRtState: LiteRtRuntimeState,
    byokConfig: ByokConfig,
    viewModel: ForgeViewModel,
    onImportLiteRtFile: () -> Unit
) {
    var pendingRemoval by remember { mutableStateOf<String?>(null) }
    pendingRemoval?.let { filename ->
        ConfirmDeleteDialog(
            title = "Remove model file?",
            message = "Remove $filename from this device? It will need to be downloaded again.",
            onConfirm = {
                pendingRemoval = null
                viewModel.deleteLiteRtModel(filename)
            },
            onDismiss = { pendingRemoval = null }
        )
    }
    var showByokEditor by remember { mutableStateOf(byokConfig.enabled) }
    var apiKeyDraft by remember { mutableStateOf("") }

    val activeEngineText = when {
        liteRtState.loadedModelName != null ->
            "Active: ${liteRtState.loadedModelName} (${liteRtState.loadedBackend} Offline)"
        byokConfig.enabled && byokConfig.hasStoredKey ->
            "Active: BYOK ${byokConfig.provider.displayName}"
        else ->
            "Active: Instant Offline Synthesizer"
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "On-Device Neural Models (LiteRT-LM)",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "Download an open-weight model once over Wi-Fi, then generate custom apps 100% offline.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            StatusPill(
                text = activeEngineText,
                color = MaterialTheme.colorScheme.primary,
                icon = Icons.Filled.Memory
            )

            if (liteRtState.isLoadingModel) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = "Initializing local model weights on GPU/CPU...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (liteRtState.downloadingModelId != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = liteRtState.downloadStatusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LinearProgressIndicator(
                        progress = { liteRtState.downloadProgress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = { viewModel.cancelLiteRtDownload() },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("Cancel Download")
                    }
                }
            }

            liteRtState.lastError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            LiteRtLlmRuntime.CATALOG.forEach { spec ->
                val savedSize = liteRtState.downloadedFiles[spec.fileName]
                val isDownloaded = savedSize != null && savedSize >= spec.minExpectedBytes
                val isLoaded = liteRtState.loadedModelId == spec.id
                val isDownloadingThis = liteRtState.downloadingModelId == spec.id

                StudioCard(
                    accentColor = if (isLoaded) MaterialTheme.colorScheme.primary else null
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(spec.displayName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${spec.approxSizeLabel} • ${spec.recommendedRam}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = spec.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isDownloaded) {
                            IconButton(
                                onClick = { pendingRemoval = spec.fileName },
                                modifier = Modifier.testTag("delete_litert_${spec.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Delete,
                                    contentDescription = "Delete ${spec.displayName}",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        when {
                            isLoaded -> {
                                StatusPill(
                                    text = "Loaded (${liteRtState.loadedBackend})",
                                    color = MaterialTheme.colorScheme.primary,
                                    icon = Icons.Filled.CheckCircle
                                )
                                Spacer(Modifier.weight(1f))
                                OutlinedButton(
                                    onClick = { viewModel.unloadLiteRtModel() },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Unload")
                                }
                            }
                            isDownloaded -> {
                                Button(
                                    onClick = {
                                        viewModel.loadLiteRtModel(
                                            modelId = spec.id,
                                            displayName = spec.displayName,
                                            fileName = spec.fileName,
                                            preferGpu = true
                                        )
                                    },
                                    enabled = !liteRtState.isLoadingModel,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("load_litert_${spec.id}")
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Load Offline")
                                }
                            }
                            else -> {
                                FilledTonalButton(
                                    onClick = { viewModel.downloadLiteRtModel(spec) },
                                    enabled = liteRtState.downloadingModelId == null,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("download_litert_${spec.id}")
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isDownloadingThis) "Downloading..." else "Download (${spec.approxSizeLabel})")
                                }
                            }
                        }
                    }
                }
            }

            // Display any custom user-imported .litertlm files
            val catalogNames = remember { LiteRtLlmRuntime.CATALOG.map { it.fileName }.toSet() }
            val customFiles = liteRtState.downloadedFiles.filterKeys { it !in catalogNames }
            customFiles.forEach { (fileName, bytes) ->
                val isLoaded = liteRtState.loadedModelId == "custom_$fileName"
                StudioCard(accentColor = if (isLoaded) MaterialTheme.colorScheme.primary else null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(fileName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${(bytes / (1024 * 1024)).coerceAtLeast(1)} MB • Imported .litertlm",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (isLoaded) {
                            OutlinedButton(
                                onClick = { viewModel.unloadLiteRtModel() },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Unload") }
                        } else {
                            Button(
                                onClick = {
                                    viewModel.loadLiteRtModel(
                                        modelId = "custom_$fileName",
                                        displayName = fileName.substringBeforeLast('.'),
                                        fileName = fileName,
                                        preferGpu = true
                                    )
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Load") }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onImportLiteRtFile,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("import_litertlm_button")
            ) {
                Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Text("Import .litertlm From Storage")
            }
        }

        // Strictly Optional BYOK Cloud Key Panel
        StudioCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Cloud,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text("Optional: Bring Your Own Key", style = MaterialTheme.typography.titleSmall)
                    }
                    Text(
                        text = "Saving a key leaves cloud generation off. Switch on after saving to send prompts, app names and existing HTML for edits to the selected provider when no local model is loaded.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = byokConfig.enabled,
                    onCheckedChange = { enabled ->
                        showByokEditor = true
                        viewModel.toggleByokEnabled(enabled)
                    },
                    modifier = Modifier.testTag("byok_enable_switch")
                )
            }

            if (showByokEditor || byokConfig.enabled) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ByokProvider.entries.forEach { provider ->
                        FilterChip(
                            selected = byokConfig.provider == provider,
                            onClick = { viewModel.selectByokProvider(provider) },
                            label = { Text(provider.displayName) }
                        )
                    }
                }
                OutlinedTextField(
                    value = byokConfig.modelId,
                    onValueChange = { viewModel.updateByokModelId(it) },
                    label = { Text("Model ID") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKeyDraft,
                    onValueChange = { apiKeyDraft = it },
                    label = {
                        Text(
                            if (byokConfig.hasStoredKey) "Replace ${byokConfig.provider.displayName} Key (Saved)"
                            else "${byokConfig.provider.displayName} API Key"
                        )
                    },
                    placeholder = { Text(byokConfig.provider.keyHint) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("byok_key_input")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            viewModel.saveByokKey(byokConfig.provider, apiKeyDraft)
                            apiKeyDraft = ""
                        },
                        enabled = apiKeyDraft.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("save_byok_key_button")
                    ) {
                        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save Encrypted Key")
                    }
                    if (byokConfig.hasStoredKey) {
                        OutlinedButton(
                            onClick = { viewModel.saveByokKey(byokConfig.provider, "") },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Remove")
                        }
                    }
                }
            } else {
                TextButton(
                    onClick = { showByokEditor = true },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Configure Optional Cloud Key")
                }
            }
        }
    }
}
