package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.AppProjectEntity
import com.example.data.local.LocalModelEntity
import com.example.engine.AppBlueprint
import com.example.engine.BlueprintCodec
import com.example.engine.UiBlock
import com.example.engine.UiBlockType
import com.example.ui.components.AiGenerationProgressCard
import com.example.ui.components.CodeTerminalBox
import com.example.ui.components.OfflineAppRuntimeWebView
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.rememberVoicePromptTrigger
import com.example.ui.theme.CodeTextStyle
import com.example.ui.viewmodel.ExperienceMode
import com.example.ui.viewmodel.ForgeViewModel
import com.example.ui.viewmodel.WorkspaceRuntimeState

@Composable
fun StudioWorkspaceEditor(
    project: AppProjectEntity,
    models: List<LocalModelEntity>,
    runtime: WorkspaceRuntimeState,
    experienceMode: ExperienceMode,
    viewModel: ForgeViewModel,
    onBack: () -> Unit,
    onExportBundle: () -> Unit
) {
    BackHandler(onBack = onBack)

    val isGuided = experienceMode == ExperienceMode.GUIDED
    var selectedTab by remember(project.id, isGuided, runtime.openOnPreviewTab) {
        mutableIntStateOf(if (runtime.openOnPreviewTab) 1 else 0)
    }
    var showAddBlockDialog by remember { mutableStateOf(false) }
    var editingBlock by remember { mutableStateOf<UiBlock?>(null) }
    var showNewFileDialog by remember { mutableStateOf(false) }

    val blueprint = remember(project.blueprintJson) {
        BlueprintCodec.fromJson(project.blueprintJson, project.name)
    }

    val tabs = if (isGuided) {
        listOf("Design", "Try Your App")
    } else {
        listOf("Canvas", "Live Run", "Flutter & SQL", "Files & Build")
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("workspace_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = project.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (isGuided) "Saved offline on this phone" else project.targetStack,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilterChip(
                        selected = !isGuided,
                        onClick = { viewModel.toggleExperienceMode() },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isGuided) Icons.Filled.Spa else Icons.Filled.Code,
                                contentDescription = stringResource(R.string.cd_toggle_mode),
                                modifier = Modifier.size(15.dp)
                            )
                        },
                        label = { Text(experienceMode.label) }
                    )
                    Spacer(Modifier.width(6.dp))
                }

                if (isGuided) {
                    PrimaryTabRow(selectedTabIndex = selectedTab) {
                        tabs.forEachIndexed { idx, label ->
                            Tab(
                                selected = selectedTab == idx,
                                onClick = { selectedTab = idx },
                                text = { Text(label) },
                                modifier = Modifier.testTag("workspace_tab_$idx")
                            )
                        }
                    }
                } else {
                    PrimaryScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 12.dp) {
                        tabs.forEachIndexed { idx, label ->
                            Tab(
                                selected = selectedTab == idx,
                                onClick = { selectedTab = idx },
                                text = { Text(label) },
                                modifier = Modifier.testTag("workspace_tab_$idx")
                            )
                        }
                    }
                }
            }
        }

        if (runtime.editorPersistenceFailure) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().testTag("editor_recovery_banner")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.editor_persistence_failure_banner),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    TextButton(
                        onClick = { viewModel.retryEditorPersistence() },
                        modifier = Modifier.testTag("editor_recovery_retry")
                    ) { Text(stringResource(R.string.editor_retry)) }
                    TextButton(
                        onClick = { viewModel.discardFailedEditorDraft() },
                        modifier = Modifier.testTag("editor_recovery_discard")
                    ) { Text(stringResource(R.string.editor_discard)) }
                }
            }
        }

        when (selectedTab) {
            0 -> CanvasComposerTab(
                project = project,
                blueprint = blueprint,
                models = models,
                isGuided = isGuided,
                viewModel = viewModel,
                onPreviewClick = { selectedTab = 1 },
                onAddBlockClick = { showAddBlockDialog = true },
                onEditBlockClick = { editingBlock = it },
                onExportBundle = onExportBundle
            )
            1 -> LiveAppRunnerTab(
                project = project,
                blueprint = blueprint,
                runtime = runtime,
                isGuided = isGuided,
                viewModel = viewModel,
                onEditDesignClick = { selectedTab = 0 },
                onAddBlockClick = { showAddBlockDialog = true }
            )
            2 -> FlutterCodeEditorTab(
                projectId = project.id,
                runtime = runtime,
                viewModel = viewModel
            )
            3 -> FilesAndBuildTab(
                project = project,
                runtime = runtime,
                viewModel = viewModel,
                onOpenFileInEditor = { path ->
                    viewModel.selectWorkspaceFile(project.id, path)
                    selectedTab = 2
                },
                onNewFileClick = { showNewFileDialog = true },
                onExportBundle = onExportBundle
            )
        }
    }

    val defaultProjectTable = remember(blueprint) {
        blueprint.blocks
            .firstOrNull { it.type == UiBlockType.SQL_FORM || it.type == UiBlockType.SQL_LIST }
            ?.boundTable
            ?.takeIf { it.isNotBlank() }
            ?: "tasks"
    }

    if (showAddBlockDialog) {
        AddOrEditBlockDialog(
            isGuided = isGuided,
            existing = null,
            defaultTable = defaultProjectTable,
            onDismiss = { showAddBlockDialog = false },
            onSave = { block ->
                viewModel.addBlockToProject(project, block)
                showAddBlockDialog = false
            }
        )
    }

    editingBlock?.let { target ->
        AddOrEditBlockDialog(
            isGuided = isGuided,
            existing = target,
            defaultTable = defaultProjectTable,
            onDismiss = { editingBlock = null },
            onSave = { updated ->
                viewModel.updateBlockInProject(project, updated)
                editingBlock = null
            }
        )
    }

    if (showNewFileDialog) {
        CreateWorkspaceFileDialog(
            onDismiss = { showNewFileDialog = false },
            onCreate = { path, body ->
                viewModel.createWorkspaceFile(project.id, path, body)
                showNewFileDialog = false
            }
        )
    }
}

@Composable
private fun CanvasComposerTab(
    project: AppProjectEntity,
    blueprint: AppBlueprint,
    models: List<LocalModelEntity>,
    isGuided: Boolean,
    viewModel: ForgeViewModel,
    onPreviewClick: () -> Unit,
    onAddBlockClick: () -> Unit,
    onEditBlockClick: (UiBlock) -> Unit,
    onExportBundle: () -> Unit
) {
    val archModels = remember(models) { models.filter { it.role == "ARCHITECT" && it.isInstalled } }
    val coderModels = remember(models) { models.filter { it.role == "CODER" && it.isInstalled } }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (isGuided) {
            item {
                StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Spa,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "How your '${project.name}' screen works",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = if (blueprint.blocks.isNotEmpty()) {
                            "Each card below is one section of your app screen from top to bottom. We added ${blueprint.blocks.size} starter sections so your app already works — tap Edit on any card to change it, or preview your live app now."
                        } else {
                            "Your app screen is a clean slate. Tap 'Add Your First Section' below to place a welcome header, input form, saved list, or offline AI helper."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (blueprint.blocks.isNotEmpty()) {
                            Button(
                                onClick = onPreviewClick,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("guided_start_preview_button")
                            ) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Try Your App", style = MaterialTheme.typography.labelLarge)
                            }
                            FilledTonalButton(
                                onClick = onAddBlockClick,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Add Section", style = MaterialTheme.typography.labelLarge)
                            }
                        } else {
                            Button(
                                onClick = onAddBlockClick,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add Your First Section", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
        } else {
            item {
                StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                    Text(
                        text = "Multi-Model Build Routing",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Text(
                        text = "Combine multiple local models for this build — updates generated Flutter & PostgreSQL files automatically.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        archModels.forEach { m ->
                            FilterChip(
                                selected = project.primaryModelId == m.id,
                                onClick = {
                                    viewModel.assignProjectModels(project.id, m.id, project.coderModelId, project.embedModelId)
                                },
                                label = { Text("Plan: ${m.name}") }
                            )
                        }
                        coderModels.forEach { m ->
                            FilterChip(
                                selected = project.coderModelId == m.id,
                                onClick = {
                                    viewModel.assignProjectModels(project.id, project.primaryModelId, m.id, project.embedModelId)
                                },
                                label = { Text("Code: ${m.name}") }
                            )
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (isGuided) "Screen Sections (${blueprint.blocks.size})" else "Visual No-Code Blocks (${blueprint.blocks.size})",
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (isGuided) {
                        Text(
                            text = "Shown top to bottom — just like in your app",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = onAddBlockClick,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.testTag("add_ui_block_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (isGuided) "Add Section" else "Add Block")
                }
            }
        }

        if (blueprint.blocks.isEmpty()) {
            item {
                StudioCard {
                    Text(
                        text = "No sections on your screen yet",
                        style = MaterialTheme.typography.titleSmall
                    )
                    Text(
                        text = "Tap 'Add Section' to add a top banner, input box, saved list, summary strip, or private offline AI helper.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        itemsIndexed(blueprint.blocks, key = { _, b -> b.id }) { idx, block ->
            StudioCard {
                StatusPill(
                    text = if (isGuided) "Section ${idx + 1} • ${friendlyBlockLabel(block.type)}" else "${block.type.shortTag} • ${block.type.label}",
                    color = when (block.type) {
                        UiBlockType.SQL_FORM, UiBlockType.SQL_LIST -> MaterialTheme.colorScheme.primary
                        UiBlockType.LOCAL_AI_PANEL -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.tertiary
                    }
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(text = block.title, style = MaterialTheme.typography.titleMedium)
                    val displaySubtitle = if (isGuided) friendlyBlockSubtitle(block) else block.subtitle
                    if (displaySubtitle.isNotBlank()) {
                        Text(
                            text = displaySubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (isGuided) {
                        Text(
                            text = friendlyBlockRoleHint(block.type),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (!isGuided) {
                    if (block.type == UiBlockType.SQL_FORM || block.type == UiBlockType.SQL_LIST) {
                        Text(
                            text = "Bound Table (PostgreSQL / SQLite): `${block.boundTable}`",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else if (block.type == UiBlockType.LOCAL_AI_PANEL) {
                        Text(
                            text = "Bound Vector RAG Collection: `${block.boundCollection}`",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = { onEditBlockClick(block) },
                        modifier = Modifier.testTag("edit_block_${block.id}")
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Edit")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { viewModel.moveBlockInProject(project, block.id, moveUp = true) },
                            enabled = idx > 0
                        ) {
                            Icon(Icons.Filled.ArrowUpward, contentDescription = "Move block up", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { viewModel.moveBlockInProject(project, block.id, moveUp = false) },
                            enabled = idx < blueprint.blocks.lastIndex
                        ) {
                            Icon(Icons.Filled.ArrowDownward, contentDescription = "Move block down", modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { viewModel.removeBlockFromProject(project, block.id) }
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Remove block",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        if (isGuided) {
            item {
                FilledTonalButton(
                    onClick = onExportBundle,
                    shape = RoundedCornerShape(16.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("guided_export_flutter_button")
                ) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Export HTML + separate Flutter canvas (.ZIP)", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private fun friendlyBlockLabel(type: UiBlockType): String = when (type) {
    UiBlockType.HERO -> "Top Header"
    UiBlockType.METRIC_ROW -> "Summary Strip"
    UiBlockType.SQL_FORM -> "Input Box"
    UiBlockType.SQL_LIST -> "Saved List"
    UiBlockType.LOCAL_AI_PANEL -> "Offline AI Helper"
    UiBlockType.PQC_ZKP_BADGE -> "Privacy Badge"
    UiBlockType.NOTE_CARD -> "Text Card"
}

private fun friendlyBlockRoleHint(type: UiBlockType): String = when (type) {
    UiBlockType.HERO -> "Shows your app's name & greeting at the top"
    UiBlockType.METRIC_ROW -> "Highlights a quick count or daily focus stat"
    UiBlockType.SQL_FORM -> "Lets you type and save new items in your app"
    UiBlockType.SQL_LIST -> "Displays the items you've saved live"
    UiBlockType.LOCAL_AI_PANEL -> "Adds an offline search box for your private notes"
    UiBlockType.PQC_ZKP_BADGE -> "Shows blueprint checksum information"
    UiBlockType.NOTE_CARD -> "Shows helpful tips, reminders, or instructions"
}

private fun friendlyBlockSubtitle(block: UiBlock): String {
    val raw = block.subtitle.trim()
    val lower = raw.lowercase()
    return when {
        lower.contains("sqlite") && block.type == UiBlockType.SQL_FORM ->
            "Saves entries privately on your phone"
        lower.contains("sqlite") && block.type == UiBlockType.SQL_LIST ->
            "Shows your saved entries live"
        (lower.contains("aes-256") || lower.contains("pqc")) && block.type == UiBlockType.PQC_ZKP_BADGE ->
            "Blueprint checksum only"
        else -> raw
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveAppRunnerTab(
    project: AppProjectEntity,
    blueprint: AppBlueprint,
    runtime: WorkspaceRuntimeState,
    isGuided: Boolean,
    viewModel: ForgeViewModel,
    onEditDesignClick: () -> Unit,
    onAddBlockClick: () -> Unit
) {
    val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
    val liteRtState by viewModel.liteRtState.collectAsStateWithLifecycle()
    val bridge = remember(viewModel, project.id) { viewModel.createOfflineAppBridge(project.id) }
    var aiRefinePrompt by remember(project.id) { mutableStateOf("") }
    val cloud by viewModel.byokConfig.collectAsStateWithLifecycle()
    var confirmCloud by remember(project.id, cloud) { mutableStateOf(false) }
    if (confirmCloud) {
        AlertDialog(
            onDismissRequest = { confirmCloud = false },
            title = { Text("Send this edit to ${cloud.provider.displayName}?") },
            text = { Text("The provider will receive the prompt, app name and saved HTML. Check your source for private information first.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmCloud = false
                    viewModel.refineProjectWithAi(project, aiRefinePrompt, cloud)
                    aiRefinePrompt = ""
                }) { Text("Send edit") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCloud = false }) { Text("Cancel") }
            }
        )
    }
    val launchVoiceRefine = rememberVoicePromptTrigger(
        promptHint = "Say what change you want to make to this app",
        onResult = { spoken ->
            aiRefinePrompt = if (aiRefinePrompt.isBlank()) spoken else "$aiRefinePrompt $spoken"
        },
        onUnavailable = {
            viewModel.notifyMessage("Voice input isn't available on this device — type your request below.")
        }
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("live_preview_runner"),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { viewModel.launchGeneratedApp(project.id) },
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 50.dp)
                        .testTag("launch_fullscreen_app_button")
                ) {
                    Icon(Icons.Filled.OpenInFull, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Full-Screen App", style = MaterialTheme.typography.labelLarge)
                }
                if (runtime.canUndoAiChange) {
                    OutlinedButton(
                        onClick = { viewModel.undoLastAiChange(project.id) },
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                        modifier = Modifier
                            .heightIn(min = 50.dp)
                            .testTag("undo_ai_change_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Undo,
                            contentDescription = "Undo last AI change",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Undo")
                    }
                }
            }
        }

        if (runtime.isGeneratingApp || liteRtState.isGenerating) {
            item {
                AiGenerationProgressCard(
                    liteRtState = liteRtState,
                    isGeneratingApp = runtime.isGeneratingApp,
                    onStop = { viewModel.cancelAiGeneration() }
                )
            }
        }

        if (runtime.htmlOwnerId != project.id || runtime.runnableAppHtml.isBlank()) {
            item {
                StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                    Text("Preparing your runnable app...", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Your offline app code is being generated with local SQLite persistence.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            item {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.outlineVariant),
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(580.dp)
                ) {
                    OfflineAppRuntimeWebView(
                        htmlContent = runtime.runnableAppHtml,
                        reloadKey = "${project.id}_${runtime.runtimeReloadNonce}_$darkTheme",
                        darkTheme = darkTheme,
                        bridge = bridge,
                        allowParentScrollIntercept = true,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(26.dp))
                    )
                }
            }
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoFixHigh,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Refine With Voice or Text AI",
                        style = MaterialTheme.typography.titleMedium
                    )
                }
                Text(
                    text = if (isGuided) {
                        "Speak or type a change — updates your live app automatically with one-tap Undo."
                    } else {
                        "Model edits update HTML. The offline planner edits the canvas. Check proposals for conflicts."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    listOf(
                        "Focus timer" to "Add a working focus timer with countdown",
                        "Notes search" to "Add a private search box for my notes",
                        "Checklist" to "Add a simple checklist"
                    ).forEach { (chip, full) ->
                        FilterChip(
                            selected = aiRefinePrompt == full,
                            onClick = { aiRefinePrompt = full },
                            label = { Text(chip, style = MaterialTheme.typography.labelMedium) }
                        )
                    }
                }
                OutlinedTextField(
                    value = aiRefinePrompt,
                    onValueChange = { aiRefinePrompt = it },
                    label = { Text("What should we add or change?") },
                    placeholder = { Text("Tap mic or type a change...") },
                    trailingIcon = {
                        IconButton(
                            onClick = launchVoiceRefine,
                            modifier = Modifier.testTag("live_voice_refine_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Mic,
                                contentDescription = "Speak change request",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_ai_refine_input")
                )
                Button(
                    onClick = {
                        if (cloud.enabled && liteRtState.loadedModelId == null) {
                            confirmCloud = true
                        } else {
                            viewModel.refineProjectWithAi(project, aiRefinePrompt)
                            aiRefinePrompt = ""
                        }
                    },
                    enabled = aiRefinePrompt.isNotBlank() && !runtime.isGeneratingApp,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("live_ai_refine_button")
                ) {
                    Icon(Icons.Filled.AutoFixHigh, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (runtime.isGeneratingApp) "Updating App..." else "Update App With AI",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }

        if (isGuided && blueprint.blocks.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onEditDesignClick,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Edit Sections")
                    }
                    FilledTonalButton(
                        onClick = onAddBlockClick,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Section")
                    }
                }
            }
        }
    }
}

@Composable
private fun FlutterCodeEditorTab(
    projectId: Long,
    runtime: WorkspaceRuntimeState,
    viewModel: ForgeViewModel
) {
    val editorText = runtime.editorText
    val hasUnsaved = runtime.editorDraftDirty

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                runtime.projectFiles.forEach { file ->
                    FilterChip(
                        selected = file.relativePath == runtime.selectedFilePath,
                        onClick = { viewModel.selectWorkspaceFile(projectId, file.relativePath) },
                        label = { Text(file.relativePath) }
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    StatusPill(
                        text = runtime.selectedFilePath.ifBlank { "No file selected" },
                        color = MaterialTheme.colorScheme.primary,
                        icon = Icons.Filled.Code
                    )
                    if (hasUnsaved) {
                        StatusPill(
                            text = stringResource(if (runtime.editorDraftRecovered) R.string.editor_draft_recovered else R.string.editor_unsaved_draft),
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                if (runtime.selectedFilePath.startsWith("proposals/")) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.acceptProposal(projectId, runtime.selectedFilePath) },
                            modifier = Modifier.testTag("accept_proposal_button")
                        ) { Text(stringResource(R.string.proposal_accept)) }
                        OutlinedButton(
                            onClick = { viewModel.rejectProposal(projectId, runtime.selectedFilePath) },
                            modifier = Modifier.testTag("reject_proposal_button")
                        ) { Text(stringResource(R.string.proposal_reject)) }
                    }
                } else {
                    Button(
                        onClick = {
                            viewModel.saveWorkspaceFile(projectId, runtime.selectedFilePath, editorText)
                        },
                        enabled = !runtime.editorLoading && runtime.editorOwnerProjectId == projectId,
                        modifier = Modifier.testTag("save_code_file_button")
                    ) {
                        Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.editor_save_file))
                    }
                }
            }
        }

        item {
            if (runtime.editorDraftConflicted) {
                Text(
                    stringResource(R.string.editor_conflict_warning),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (runtime.editorDraftRecovered) {
                Text(
                    stringResource(R.string.editor_recovered_notice),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = hasUnsaved,
                    onClick = { viewModel.discardEditorDraft(projectId) }
                ) { Text(stringResource(R.string.editor_discard_edits)) }
                OutlinedButton(
                    enabled = runtime.editorCanUndo,
                    onClick = { viewModel.undoEditorChange(projectId) },
                    modifier = Modifier.testTag("editor_undo_button")
                ) { Text(stringResource(R.string.editor_undo)) }
                OutlinedButton(
                    enabled = runtime.editorCanRedo,
                    onClick = { viewModel.redoEditorChange(projectId) },
                    modifier = Modifier.testTag("editor_redo_button")
                ) { Text(stringResource(R.string.editor_redo)) }
            }
            OutlinedButton(
                enabled = !hasUnsaved && runtime.selectedFilePath.isNotBlank(),
                onClick = { viewModel.restorePreviousFile(projectId, runtime.selectedFilePath) }
            ) { Text(stringResource(R.string.editor_restore_previous)) }
            OutlinedButton(
                enabled = !hasUnsaved && runtime.selectedFilePath.isNotBlank(),
                onClick = { viewModel.restorePreviousFile(projectId, runtime.selectedFilePath, redo = true) }
            ) { Text(stringResource(R.string.editor_redo_restore)) }
            if (runtime.editorLoading) {
                Text("Loading file…", style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = editorText,
                readOnly = runtime.selectedFilePath.startsWith("proposals/") || runtime.editorLoading,
                onValueChange = { viewModel.onEditorTextChange(projectId, it) },
                textStyle = CodeTextStyle,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(380.dp)
                    .testTag("code_editor_textfield")
            )
        }
    }
}

@Composable
private fun FilesAndBuildTab(
    project: AppProjectEntity,
    runtime: WorkspaceRuntimeState,
    viewModel: ForgeViewModel,
    onOpenFileInEditor: (String) -> Unit,
    onNewFileClick: () -> Unit,
    onExportBundle: () -> Unit
) {
    var pendingDeletePath by remember { mutableStateOf<String?>(null) }
    var consoleCmd by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                Text("Generate source and export", style = MaterialTheme.typography.titleMedium)
                Text("The ZIP includes a Flutter WebView runner for saved HTML and separate native Flutter canvas sources. The runner has no studio bridge. Saved records, models and signed builds are excluded.")
                if (runtime.projectFiles.any { it.relativePath.startsWith("proposals/") }) {
                    Text("Edited files preserved. Review proposed replacements in proposals/ before exporting. Proposals are excluded from the ZIP.")
                }
                OutlinedButton(
                    onClick = { viewModel.rollbackRegeneration(project.id) },
                    modifier = Modifier.testTag("rollback_regeneration_button")
                ) { Text(stringResource(R.string.regen_undo_button)) }
                if (runtime.appRuntimeOutdated) {
                    Text(
                        stringResource(R.string.regen_upgrade_notice),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { viewModel.regenerateProject(project.id) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("regenerate_button")
                    ) {
                        Icon(Icons.Filled.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Regenerate")
                    }
                    OutlinedButton(
                        onClick = onExportBundle,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("export_zip_button")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Export .ZIP")
                    }
                }
            }
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("Local Project Console", style = MaterialTheme.typography.titleMedium)
                }
                CodeTerminalBox(title = "Sandboxed Workspace Shell", code = runtime.consoleOutput)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = consoleCmd,
                        onValueChange = { consoleCmd = it },
                        label = { Text("Command (ls, tables, sql ..., status)") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("workspace_console_input")
                    )
                    Button(
                        onClick = {
                            viewModel.runWorkspaceConsoleCommand(project.id, consoleCmd)
                            consoleCmd = ""
                        },
                        enabled = consoleCmd.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("workspace_console_run_button")
                    ) {
                        Text("Run")
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Sandboxed Local Filesystem (${runtime.projectFiles.size})", style = MaterialTheme.typography.titleMedium)
                FilledTonalButton(onClick = onNewFileClick) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New File")
                }
            }
        }

        itemsIndexed(runtime.projectFiles, key = { _, f -> f.relativePath }) { _, node ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenFileInEditor(node.relativePath) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Filled.Description,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(node.relativePath, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${node.language} • ${node.sizeBytes} bytes • Tap to edit",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(onClick = { pendingDeletePath = node.relativePath }) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Delete ${node.relativePath}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
    pendingDeletePath?.let { path ->
        com.example.ui.components.ConfirmDeleteDialog(
            title = "Delete this file?",
            message = "'$path' will be permanently removed from the project workspace.",
            onConfirm = { viewModel.deleteWorkspaceFile(project.id, path) },
            onDismiss = { pendingDeletePath = null }
        )
    }
}

@Composable
private fun AddOrEditBlockDialog(
    isGuided: Boolean,
    existing: UiBlock?,
    defaultTable: String,
    onDismiss: () -> Unit,
    onSave: (UiBlock) -> Unit
) {
    var selectedType by remember(existing) { mutableStateOf(existing?.type ?: UiBlockType.SQL_FORM) }
    var title by remember(existing) { mutableStateOf(existing?.title ?: "Quick Entry Form") }
    var subtitle by remember(existing) {
        mutableStateOf(existing?.subtitle ?: "Saves quietly to your local database")
    }
    var boundTable by remember(existing, defaultTable) {
        mutableStateOf(existing?.boundTable ?: defaultTable)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = {
            Text(
                when {
                    existing != null -> "Customize Section"
                    isGuided -> "Add a Section to Your App"
                    else -> "Add Visual Component"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    UiBlockType.entries.forEach { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = {
                                selectedType = type
                                if (existing == null) {
                                    title = if (isGuided) friendlyBlockLabel(type) else type.label
                                }
                            },
                            label = { Text(if (isGuided) friendlyBlockLabel(type) else type.label) }
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = friendlyBlockRoleHint(selectedType),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = subtitle,
                    onValueChange = { subtitle = it },
                    label = { Text("Short Note") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                if (!isGuided && (selectedType == UiBlockType.SQL_FORM || selectedType == UiBlockType.SQL_LIST)) {
                    OutlinedTextField(
                        value = boundTable,
                        onValueChange = { boundTable = it },
                        label = { Text("Table Name (PostgreSQL / SQLite)") },
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        UiBlock(
                            id = existing?.id ?: "blk_${System.currentTimeMillis()}",
                            type = selectedType,
                            title = title.ifBlank { selectedType.label },
                            subtitle = subtitle,
                            boundTable = boundTable.ifBlank { defaultTable },
                            boundCollection = existing?.boundCollection ?: "architecture"
                        )
                    )
                },
                shape = RoundedCornerShape(14.dp)
            ) { Text(if (existing != null) "Save" else "Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CreateWorkspaceFileDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String) -> Unit
) {
    var path by remember { mutableStateOf("lib/widgets/custom_module.dart") }
    var content by remember { mutableStateOf("// Custom offline Flutter module\nclass CustomModule {}\n") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("New Local Project File") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = path,
                    onValueChange = { path = it },
                    label = { Text("Relative File Path") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Initial Content") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(path, content) },
                enabled = path.isNotBlank(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Create File") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
