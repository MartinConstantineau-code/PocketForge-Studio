package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.AgentPipelineEntity
import com.example.data.local.FineTuneAdapterEntity
import com.example.data.local.FineTuneSampleEntity
import com.example.data.local.LocalModelEntity
import com.example.engine.ByokConfig
import com.example.engine.LiteRtRuntimeState
import com.example.engine.PipelineStepSpec
import com.example.engine.UiBlockType
import com.example.ui.components.CodeTerminalBox
import com.example.ui.components.LossCurveChart
import com.example.ui.components.OnDeviceNeuralEnginePanel
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.viewmodel.ExperienceMode
import com.example.ui.viewmodel.ForgeViewModel
import com.example.ui.viewmodel.WorkspaceRuntimeState
import org.json.JSONArray

@Composable
fun ModelsAgentsScreen(
    models: List<LocalModelEntity>,
    pipelines: List<AgentPipelineEntity>,
    fineTuneSamples: List<FineTuneSampleEntity>,
    fineTuneAdapters: List<FineTuneAdapterEntity>,
    runtime: WorkspaceRuntimeState,
    experienceMode: ExperienceMode,
    viewModel: ForgeViewModel,
    onImportModelFile: (String) -> Unit,
    onImportLiteRtFile: () -> Unit,
    onOpenProjectInStudio: (Long) -> Unit
) {
    val liteRtState by viewModel.liteRtState.collectAsStateWithLifecycle()
    val byokConfig by viewModel.byokConfig.collectAsStateWithLifecycle()

    if (experienceMode == ExperienceMode.GUIDED) {
        GuidedAiHelperView(
            models = models,
            adapters = fineTuneAdapters,
            runtime = runtime,
            liteRtState = liteRtState,
            byokConfig = byokConfig,
            viewModel = viewModel,
            onImportLiteRtFile = onImportLiteRtFile,
            onOpenProjectInStudio = onOpenProjectInStudio
        )
        return
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Local Models", "Agent Pipelines", "LoRA Fine-Tune")

    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.background
        ) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(label, style = MaterialTheme.typography.labelLarge) },
                    modifier = Modifier.testTag("models_tab_$idx")
                )
            }
        }

        when (selectedTab) {
            0 -> LocalModelHubTab(
                models = models,
                latestAdapter = fineTuneAdapters.firstOrNull(),
                liteRtState = liteRtState,
                byokConfig = byokConfig,
                viewModel = viewModel,
                onImportModelFile = onImportModelFile,
                onImportLiteRtFile = onImportLiteRtFile
            )
            1 -> AgentPipelinesTab(
                models = models,
                pipelines = pipelines,
                runtime = runtime,
                viewModel = viewModel,
                onOpenProjectInStudio = onOpenProjectInStudio
            )
            2 -> OnDeviceFineTuneTab(
                models = models,
                samples = fineTuneSamples,
                adapters = fineTuneAdapters,
                isTraining = runtime.isTrainingLora,
                viewModel = viewModel
            )
        }
    }
}

/**
 * Serene, editorial Guided AI Helper screen.
 * Removes redundant nested boxes, wraps prompt ideas cleanly with FlowRow (zero clipping),
 * and shows a tangible visual preview of every AI-generated block with 1-tap jump to Studio.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GuidedAiHelperView(
    models: List<LocalModelEntity>,
    adapters: List<FineTuneAdapterEntity>,
    runtime: WorkspaceRuntimeState,
    liteRtState: LiteRtRuntimeState,
    byokConfig: ByokConfig,
    viewModel: ForgeViewModel,
    onImportLiteRtFile: () -> Unit,
    onOpenProjectInStudio: (Long) -> Unit
) {
    var ideaPrompt by remember { mutableStateOf("") }
    val activeModels = remember(models) { models.filter { it.isInstalled && it.isActiveForRole } }
    val latestAdapter = adapters.firstOrNull()
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current

    // Smoothly bring the newly designed suggestion card directly into view so nothing hides below the fold
    LaunchedEffect(runtime.lastPipelineReport) {
        if (runtime.lastPipelineReport != null) {
            listState.animateScrollToItem(index = 2)
        }
    }

    val quickPrompts = listOf(
        "Checklist" to "Add a simple checklist to my app",
        "Notes search" to "Add a private search box for my notes",
        "Daily summary" to "Add a calm daily summary strip",
        "Grocery tracker" to "Add a grocery tracker with search"
    )

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(
                    title = "Offline AI Helper",
                    subtitle = "Private on-device app designer",
                    icon = Icons.Filled.Spa
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPill(
                        text = "Offline & Ready • ${activeModels.size} local models",
                        color = MaterialTheme.colorScheme.primary,
                        icon = Icons.Filled.Memory
                    )
                    if (latestAdapter != null) {
                        StatusPill(
                            text = "Custom Style: ${latestAdapter.name}",
                            color = MaterialTheme.colorScheme.tertiary,
                            icon = Icons.Filled.Tune
                        )
                    }
                }
            }
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "What would you like to add?",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Pick a starter or describe your idea in plain words.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    quickPrompts.forEach { (chipLabel, fullPrompt) ->
                        FilterChip(
                            selected = ideaPrompt == fullPrompt,
                            onClick = { ideaPrompt = fullPrompt },
                            label = { Text(chipLabel, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }

                OutlinedTextField(
                    value = ideaPrompt,
                    onValueChange = { ideaPrompt = it },
                    label = { Text("Describe your idea") },
                    placeholder = { Text("e.g., Add a grocery tracker with search") },
                    shape = RoundedCornerShape(16.dp),
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("guided_ai_prompt_input")
                )

                Button(
                    onClick = {
                        focusManager.clearFocus()
                        viewModel.executeGuidedIdea(ideaPrompt)
                    },
                    enabled = ideaPrompt.isNotBlank(),
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("guided_ai_generate_button")
                ) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Design This Feature", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        val report = runtime.lastPipelineReport
        if (report != null) {
            item(key = "guided_result_card") {
                val blocks = report.suggestedBlocks.ifEmpty { listOfNotNull(report.suggestedBlock) }
                val appliedProjectId = runtime.lastAppliedProjectId

                StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StatusPill(
                                text = "Ready to add",
                                color = MaterialTheme.colorScheme.primary,
                                icon = Icons.Filled.CheckCircle
                            )
                            report.appliedLoraAdapter?.let { lora ->
                                StatusPill(
                                    text = "Custom Style: $lora",
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = report.detectedIntentLabel,
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (report.guidedExplanation.isNotBlank()) {
                                Text(
                                    text = report.guidedExplanation,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (report.matchedRagTitle != null) {
                                Text(
                                    text = "Used context from your note: \"${report.matchedRagTitle}\"",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = if (blocks.size == 1) "App piece included" else "App pieces included (${blocks.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            blocks.forEach { blk ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                    border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Filled.Widgets,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = blk.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = guidedFriendlyType(blk.type) +
                                                    if (blk.type == UiBlockType.SQL_FORM || blk.type == UiBlockType.SQL_LIST) {
                                                        " • saves to '${blk.boundTable}'"
                                                    } else "",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (appliedProjectId != null) {
                            FilledTonalButton(
                                onClick = { onOpenProjectInStudio(appliedProjectId) },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("guided_open_applied_app_button")
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Added! Open My App Now", style = MaterialTheme.typography.labelLarge)
                            }
                        } else if (blocks.isNotEmpty()) {
                            Button(
                                onClick = { viewModel.applySuggestedBlockToLatestProject() },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .testTag("guided_apply_to_app_button")
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (blocks.size == 1) "Add Piece to My App"
                                    else "Add ${blocks.size} Pieces to My App",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                }
            }
        }

        item {
            OnDeviceNeuralEnginePanel(
                liteRtState = liteRtState,
                byokConfig = byokConfig,
                viewModel = viewModel,
                onImportLiteRtFile = onImportLiteRtFile
            )
        }

        item {
            OutlinedButton(
                onClick = { viewModel.toggleExperienceMode() },
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Open Technical Mode", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

private fun guidedFriendlyType(type: UiBlockType): String = when (type) {
    UiBlockType.HERO -> "Welcome Banner"
    UiBlockType.METRIC_ROW -> "Summary Strip"
    UiBlockType.SQL_FORM -> "Add Entry Form"
    UiBlockType.SQL_LIST -> "Saved List"
    UiBlockType.LOCAL_AI_PANEL -> "Private Search Helper"
    UiBlockType.PQC_ZKP_BADGE -> "Privacy Shield"
    UiBlockType.NOTE_CARD -> "Info Card"
}

@Composable
private fun LocalModelHubTab(
    models: List<LocalModelEntity>,
    latestAdapter: FineTuneAdapterEntity?,
    liteRtState: LiteRtRuntimeState,
    byokConfig: ByokConfig,
    viewModel: ForgeViewModel,
    onImportModelFile: (String) -> Unit,
    onImportLiteRtFile: () -> Unit
) {
    var selectedRoleFilter by remember { mutableStateOf("ALL") }
    var showRegisterDialog by remember { mutableStateOf(false) }

    val roles = listOf("ALL", "ARCHITECT", "CODER", "EMBEDDING", "VISION_ML")
    val filtered = remember(models, selectedRoleFilter) {
        if (selectedRoleFilter == "ALL") models else models.filter { it.role == selectedRoleFilter }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            OnDeviceNeuralEnginePanel(
                liteRtState = liteRtState,
                byokConfig = byokConfig,
                viewModel = viewModel,
                onImportLiteRtFile = onImportLiteRtFile
            )
        }

        item {
            SectionHeader(
                title = "Multi-Model Pipeline Slots",
                subtitle = "Switch models seamlessly or combine multiple models per build",
                icon = Icons.Filled.Memory
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { onImportModelFile("CODER") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("import_local_model_button")
                ) {
                    Icon(
                        Icons.Filled.FileUpload,
                        contentDescription = stringResource(R.string.cd_import_model),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Import .gguf/.tflite")
                }
                FilledTonalButton(
                    onClick = { showRegisterDialog = true },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("register_model_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Manifest")
                }
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                roles.forEach { role ->
                    FilterChip(
                        selected = selectedRoleFilter == role,
                        onClick = { selectedRoleFilter = role },
                        label = { Text(role) }
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { model ->
            val attachedAdapter = latestAdapter?.takeIf { it.baseModelId == model.id }
            StudioCard(
                accentColor = if (model.isActiveForRole && model.isInstalled) MaterialTheme.colorScheme.primary else null
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(model.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${model.family} • ${model.parameterSize} • ${model.format} (${model.quantization}) • ${model.fileSizeMb} MB",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        text = model.role,
                        color = when (model.role) {
                            "ARCHITECT" -> MaterialTheme.colorScheme.secondary
                            "CODER" -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.tertiary
                        }
                    )
                }

                Text(
                    text = buildString {
                        append("Engine: ${model.engineType} • Context: ${model.contextLength} tok • Threads: ${model.threads}")
                        if (model.sha256.isNotBlank()) append(" • SHA: ${model.sha256.take(10)}")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (attachedAdapter != null) {
                    StatusPill(
                        text = "LoRA Attached: ${attachedAdapter.name} (r=${attachedAdapter.rankR})",
                        color = MaterialTheme.colorScheme.tertiary,
                        icon = Icons.Filled.Tune
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (model.isInstalled) {
                        if (model.isActiveForRole) {
                            StatusPill(
                                text = "Active for ${model.role}",
                                color = MaterialTheme.colorScheme.primary,
                                icon = Icons.Filled.CheckCircle
                            )
                        } else {
                            Button(
                                onClick = { viewModel.switchActiveModel(model) },
                                modifier = Modifier.testTag("activate_model_${model.id}")
                            ) {
                                Text("Switch Active")
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { viewModel.toggleCatalogModel(model) }) {
                            Text("Unload")
                        }
                    } else {
                        FilledTonalButton(
                            onClick = { viewModel.toggleCatalogModel(model) },
                            modifier = Modifier.testTag("install_model_${model.id}")
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Stage Locally")
                        }
                    }
                }
            }
        }
    }

    if (showRegisterDialog) {
        RegisterCustomModelDialog(
            onDismiss = { showRegisterDialog = false },
            onRegister = { name, family, role, format, quant, params, sizeMb ->
                viewModel.registerCustomModel(name, family, role, format, quant, params, sizeMb)
                showRegisterDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentPipelinesTab(
    models: List<LocalModelEntity>,
    pipelines: List<AgentPipelineEntity>,
    runtime: WorkspaceRuntimeState,
    viewModel: ForgeViewModel,
    onOpenProjectInStudio: (Long) -> Unit
) {
    var goalPrompt by remember {
        mutableStateOf("Add an encrypted offline grocery tracker with RAG search")
    }
    var showCreatePipeline by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Custom Agent Pipelines",
                subtitle = "Chain multiple local models & ML engines in one offline build",
                icon = Icons.Filled.AccountTree,
                trailing = {
                    FilledTonalButton(
                        onClick = { showCreatePipeline = true },
                        modifier = Modifier.testTag("new_pipeline_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New")
                    }
                }
            )
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                Text("Build Prompt / Agent Objective", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = goalPrompt,
                    onValueChange = { goalPrompt = it },
                    label = { Text("Describe what to synthesize locally") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pipeline_goal_input")
                )
            }
        }

        items(pipelines, key = { it.id }) { pipeline ->
            val stageRoles = remember(pipeline.stepsJson) { extractStageRoles(pipeline.stepsJson) }
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(pipeline.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            pipeline.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { viewModel.deleteAgentPipeline(pipeline.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete pipeline", modifier = Modifier.size(18.dp))
                    }
                }

                // Live visual stage -> active local model routing map
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    stageRoles.forEach { role ->
                        val activeModel = models.firstOrNull {
                            it.isInstalled && it.role == role && it.isActiveForRole
                        } ?: models.firstOrNull { it.isInstalled && it.role == role }
                        StatusPill(
                            text = "$role -> ${activeModel?.name?.substringBefore(' ') ?: "Built-in"}",
                            color = when (role) {
                                "EMBEDDING" -> MaterialTheme.colorScheme.tertiary
                                "ARCHITECT" -> MaterialTheme.colorScheme.secondary
                                "CODER" -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.primary
                            }
                        )
                    }
                }

                Button(
                    onClick = { viewModel.executeAgentPipeline(pipeline, goalPrompt) },
                    enabled = goalPrompt.isNotBlank(),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("run_pipeline_${pipeline.id}")
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Execute Multi-Model Pipeline Offline")
                }
            }
        }

        runtime.lastPipelineReport?.let { report ->
            item {
                val appliedProjectId = runtime.lastAppliedProjectId
                StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                    Text(
                        "Execution Trace (${report.totalDurationMs}ms • ${report.modelsInvoked.size} Models)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    report.traces.forEach { trace ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "${trace.stepName} • ${trace.latencyMs}ms",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "Model: ${trace.modelUsed} | Engine: ${trace.engineUsed}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                trace.outputSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    CodeTerminalBox(title = "Synthesized Plan", code = report.synthesizedOutput)
                    if (report.generatedSqlDdl.isNotBlank()) {
                        CodeTerminalBox(title = "Generated PostgreSQL DDL", code = report.generatedSqlDdl)
                    }
                    if (report.generatedDartPreview.isNotBlank()) {
                        CodeTerminalBox(title = "Generated Flutter Widget", code = report.generatedDartPreview)
                    }
                    if (appliedProjectId != null) {
                        Button(
                            onClick = { onOpenProjectInStudio(appliedProjectId) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("open_applied_studio_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open Updated Studio Workspace")
                        }
                    } else if (report.suggestedBlock != null) {
                        FilledTonalButton(
                            onClick = { viewModel.applySuggestedBlockToLatestProject() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("apply_pipeline_to_studio_button")
                        ) {
                            Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Apply '${report.suggestedBlock.title}' + Schema to Studio")
                        }
                    }
                }
            }
        }
    }

    if (showCreatePipeline) {
        CreatePipelineDialog(
            onDismiss = { showCreatePipeline = false },
            onCreate = { name, desc, steps ->
                viewModel.createAgentPipeline(name, desc, steps)
                showCreatePipeline = false
            }
        )
    }
}

private fun extractStageRoles(stepsJson: String): List<String> {
    return try {
        val arr = JSONArray(stepsJson)
        List(arr.length()) { i -> arr.getJSONObject(i).optString("role", "CODER") }
    } catch (_: Exception) {
        listOf("EMBEDDING", "ARCHITECT", "CODER", "VISION_ML")
    }
}

@Composable
private fun OnDeviceFineTuneTab(
    models: List<LocalModelEntity>,
    samples: List<FineTuneSampleEntity>,
    adapters: List<FineTuneAdapterEntity>,
    isTraining: Boolean,
    viewModel: ForgeViewModel
) {
    var adapterName by remember { mutableStateOf("flutter_sovereign_lora") }
    var rankR by remember { mutableIntStateOf(16) }
    var epochs by remember { mutableFloatStateOf(8f) }
    var instruction by remember { mutableStateOf("") }
    var expectedOutput by remember { mutableStateOf("") }
    val activeBase = remember(models) {
        models.firstOrNull { it.isInstalled && it.isActiveForRole && it.role == "CODER" }
            ?: models.firstOrNull { it.isInstalled }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "On-Device Post-Training & LoRA",
                subtitle = "Fine-tune local adapters directly on your phone — loaded live during inference",
                icon = Icons.Filled.Tune
            )
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                Text("LoRA Adapter Configuration", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = adapterName,
                    onValueChange = { adapterName = it },
                    label = { Text("Adapter Name") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Base Model: ${activeBase?.name ?: "Local Coder"} • Rank r = $rankR • Alpha = ${rankR * 2}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(8, 16, 32).forEach { r ->
                        FilterChip(
                            selected = rankR == r,
                            onClick = { rankR = r },
                            label = { Text("r=$r") }
                        )
                    }
                }
                Text("Training Epochs: ${epochs.toInt()}", style = MaterialTheme.typography.bodySmall)
                Slider(
                    value = epochs,
                    onValueChange = { epochs = it },
                    valueRange = 3f..16f,
                    steps = 12
                )
                if (isTraining) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Button(
                    onClick = {
                        viewModel.runOnDeviceFineTune(
                            adapterName = adapterName,
                            baseModelId = activeBase?.id ?: "model_qwen25_coder_3b",
                            rankR = rankR,
                            alpha = rankR * 2,
                            learningRate = 0.0003f,
                            epochs = epochs.toInt()
                        )
                    },
                    enabled = !isTraining,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("start_lora_training_button")
                ) {
                    Text("Run On-Device LoRA Training (${samples.size} Samples)")
                }
            }
        }

        if (adapters.isNotEmpty()) {
            item {
                val latest = adapters.first()
                val losses = remember(latest.lossHistoryCsv) {
                    latest.lossHistoryCsv.split(",").mapNotNull { it.toFloatOrNull() }
                }
                StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Active Adapter: ${latest.name}",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        StatusPill(
                            text = "LIVE INFERENCE",
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        "Final Loss: ${"%.4f".format(java.util.Locale.US, latest.finalLoss)} • r=${latest.rankR} • ${latest.epochs} epochs • SHA-256: ${latest.weightsHash.take(16)}...",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LossCurveChart(losses = losses)
                    Text(
                        "Encrypted locally & loaded automatically by pipelines: ${latest.localAdapterPath.substringAfterLast('/')}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            StudioCard {
                Text("Add Local Training Pair (JSONL)", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = instruction,
                    onValueChange = { instruction = it },
                    label = { Text("Instruction / Prompt") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = expectedOutput,
                    onValueChange = { expectedOutput = it },
                    label = { Text("Preferred Offline Output") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                FilledTonalButton(
                    onClick = {
                        viewModel.addFineTuneSample(adapterName, instruction, expectedOutput)
                        instruction = ""
                        expectedOutput = ""
                    },
                    enabled = instruction.isNotBlank() && expectedOutput.isNotBlank(),
                    modifier = Modifier.testTag("add_finetune_sample_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Sample")
                }
            }
        }

        items(samples, key = { it.id }) { sample ->
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(sample.instruction, style = MaterialTheme.typography.titleSmall)
                        Text(
                            sample.expectedOutput,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { viewModel.deleteFineTuneSample(sample.id) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete training sample", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun RegisterCustomModelDialog(
    onDismiss: () -> Unit,
    onRegister: (String, String, String, String, String, String, Int) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var family by remember { mutableStateOf("Llama / Qwen / Gemma") }
    var role by remember { mutableStateOf("CODER") }
    var format by remember { mutableStateOf("GGUF") }
    var quant by remember { mutableStateOf("Q4_K_M") }
    var params by remember { mutableStateOf("3B") }
    var sizeMb by remember { mutableStateOf("1800") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Register Local Model Manifest") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Model Name") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = family,
                        onValueChange = { family = it },
                        label = { Text("Family") },
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = sizeMb,
                        onValueChange = { sizeMb = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Size (MB)") },
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("ARCHITECT", "CODER", "EMBEDDING", "VISION_ML").forEach { r ->
                        FilterChip(selected = role == r, onClick = { role = r }, label = { Text(r) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("GGUF", "LITERT", "ONNX").forEach { f ->
                        FilterChip(selected = format == f, onClick = { format = f }, label = { Text(f) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = quant,
                        onValueChange = { quant = it },
                        label = { Text("Quant") },
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = params,
                        onValueChange = { params = it },
                        label = { Text("Params") },
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onRegister(name, family, role, format, quant, params, sizeMb.toIntOrNull() ?: 1200)
                },
                enabled = name.isNotBlank(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Register") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CreatePipelineDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, List<PipelineStepSpec>) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("Custom multi-model RAG + Flutter + PostgreSQL workflow") }
    var includeRag by remember { mutableStateOf(true) }
    var includeAudit by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("New Custom Agent Pipeline") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Pipeline Name") },
                    placeholder = { Text("e.g., Sovereign Mobile Architect") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("Description") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = includeRag,
                        onClick = { includeRag = !includeRag },
                        label = { Text("Vector RAG") }
                    )
                    FilterChip(
                        selected = includeAudit,
                        onClick = { includeAudit = !includeAudit },
                        label = { Text("PQC/ZKP Audit") }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val steps = mutableListOf<PipelineStepSpec>()
                    if (includeRag) {
                        steps.add(PipelineStepSpec("1. Local RAG Grounding", "EMBEDDING", "128d Cosine Vector Engine", "Retrieve top semantic context"))
                    }
                    steps.add(PipelineStepSpec("2. Multi-Model Planning", "ARCHITECT", "Local Architect Engine", "Plan data schema and UI hierarchy"))
                    steps.add(PipelineStepSpec("3. Flutter & PostgreSQL Codegen", "CODER", "Deterministic Flutter Synthesizer", "Emit cross-platform code"))
                    if (includeAudit) {
                        steps.add(PipelineStepSpec("4. PQC Security Audit", "VISION_ML", "In-Service ML Guard", "Audit offline isolation & crypto"))
                    }
                    onCreate(name, desc, steps)
                },
                enabled = name.isNotBlank(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Save Pipeline") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
