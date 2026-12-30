package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Grid3x3
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.AppProjectEntity
import com.example.data.local.LocalModelEntity
import com.example.engine.BlueprintCodec
import com.example.engine.ByokConfig
import com.example.engine.LiteRtRuntimeState
import com.example.ui.components.AiGenerationProgressCard
import com.example.ui.components.CalmHelperStrip
import com.example.ui.components.CalmStepJourneyBar
import com.example.ui.components.MetricBadge
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.components.rememberVoicePromptTrigger
import com.example.ui.viewmodel.ExperienceMode
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.example.ui.viewmodel.ForgeViewModel
import com.example.ui.viewmodel.WorkspaceRuntimeState

@Composable
fun StudioScreen(
    projects: List<AppProjectEntity>,
    models: List<LocalModelEntity>,
    vectorChunkCount: Int,
    runtime: WorkspaceRuntimeState,
    experienceMode: ExperienceMode,
    viewModel: ForgeViewModel,
    onRequestExportBundle: (AppProjectEntity) -> Unit
) {
    val activeProject = remember(projects, runtime.selectedProjectId) {
        projects.firstOrNull { it.id == runtime.selectedProjectId }
    }

    if (activeProject != null) {
        StudioWorkspaceEditor(
            project = activeProject,
            models = models,
            runtime = runtime,
            experienceMode = experienceMode,
            viewModel = viewModel,
            onBack = { viewModel.closeProject() },
            onExportBundle = { onRequestExportBundle(activeProject) }
        )
        return
    }

    var pendingDeleteProject by remember { mutableStateOf<com.example.data.local.AppProjectEntity?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var backupMode by remember { mutableStateOf<String?>(null) } // "export" or "restore"
    var pendingBackupPassphrase by remember { mutableStateOf<CharArray?>(null) }
    var pendingIncludeRecords by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<Pair<CharArray, android.net.Uri>?>(null) }
    var restorePreview by remember { mutableStateOf<com.example.data.repository.ForgeRepository.BackupPreview?>(null) }
    val backupCreateLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val pw = pendingBackupPassphrase
        pendingBackupPassphrase = null
        if (uri != null && pw != null) viewModel.exportEncryptedBackup(pw, uri, pendingIncludeRecords)
    }
    val backupOpenLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        val pw = pendingBackupPassphrase
        pendingBackupPassphrase = null
        if (uri != null && pw != null) {
            viewModel.previewEncryptedBackup(pw, uri) { result ->
                result.onSuccess { preview ->
                    pendingRestore = pw to uri
                    restorePreview = preview
                }.onFailure { err ->
                    viewModel.notifyMessage(err.message ?: "Could not read backup")
                }
            }
        }
    }
    val installedModelCount = remember(models) { models.count { it.isInstalled } }
    val liteRtState by viewModel.liteRtState.collectAsStateWithLifecycle()
    val byokConfig by viewModel.byokConfig.collectAsStateWithLifecycle()
    val isGuided = experienceMode == ExperienceMode.GUIDED

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("studio_hub_list"),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            CalmHeroCard(
                isGuided = isGuided,
                installedModels = installedModelCount,
                vectorChunks = vectorChunkCount,
                sqlTableCount = runtime.sqlTables.size,
                onNewProject = { showCreateDialog = true }
            )
        }

        if (isGuided) {
            item {
                CalmStepJourneyBar(
                    activeStep = if (projects.isEmpty()) 0 else 1,
                    steps = listOf("Say or Type", "Run Live", "Refine & ZIP")
                )
            }
        }

        item {
            AiFirstAppGeneratorCard(
                liteRtState = liteRtState,
                byokConfig = byokConfig,
                isGeneratingApp = runtime.isGeneratingApp,
                onGenerate = { prompt ->
                    viewModel.generateAppFromPrompt(prompt = prompt)
                },
                onStop = { viewModel.cancelAiGeneration() },
                onVoiceUnavailable = {
                    viewModel.notifyMessage("Voice input isn't available on this device — type your idea below.")
                }
            )
        }

        item {
            CalmStarterIdeasRow(
                onPickTemplate = { title, desc ->
                    viewModel.generateAppFromPrompt(prompt = "$title: $desc", explicitName = title)
                }
            )
        }

        item {
            StudioCard {
                Text(stringResource(R.string.backup_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.backup_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { backupMode = "export" },
                        modifier = Modifier.testTag("backup_export_button")
                    ) { Text(stringResource(R.string.backup_export)) }
                    OutlinedButton(
                        onClick = { backupMode = "restore" },
                        modifier = Modifier.testTag("backup_restore_button")
                    ) { Text(stringResource(R.string.backup_restore)) }
                }
            }
        }

        item {
            SectionHeader(
                title = if (isGuided) "Your Apps" else "Local App Projects",
                subtitle = if (isGuided) {
                    "Everything saves privately on your phone"
                } else {
                    "Flutter + PostgreSQL/SQLite full-stack workspaces"
                },
                icon = if (isGuided) Icons.Filled.Spa else Icons.Filled.Widgets,
                trailing = {
                    FilledTonalButton(
                        onClick = { showCreateDialog = true },
                        modifier = Modifier.testTag("create_project_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = stringResource(R.string.cd_create_project),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("New App")
                    }
                }
            )
        }

        if (projects.isEmpty()) {
            item {
                StudioCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "Start at your own pace",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Pick a calm starter idea above or tap 'New App'. Databases, AI, and encryption are handled quietly behind the scenes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(projects, key = { it.id }) { project ->
                ProjectOverviewCard(
                    project = project,
                    models = models,
                    isGuided = isGuided,
                    onRunFullScreen = { viewModel.launchGeneratedApp(project.id) },
                    onOpen = { viewModel.openProject(project.id) },
                    onExport = { onRequestExportBundle(project) },
                    onDelete = { pendingDeleteProject = project }
                )
            }
        }

        if (isGuided) {
            item {
                CalmHelperStrip(
                    title = "Love the technical details?",
                    message = "Tap 'Guided' in the top-left corner anytime to switch to Technical Mode for SQL consoles, Flutter code editing, on-device LiteRT models, and the experimental crypto lab."
                )
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    pendingDeleteProject?.let { project ->
        com.example.ui.components.ConfirmDeleteDialog(
            title = "Delete this app project?",
            message = "'${project.name}' and all of its generated files will be permanently removed from this device. Private preview tables and file history will also be deleted. Legacy shared tables remain in Data.",
            onConfirm = { viewModel.deleteProject(project.id) },
            onDismiss = { pendingDeleteProject = null }
        )

    if (backupMode != null) {
        var passphrase by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf("") }
        var includeRecords by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { backupMode = null },
            title = { Text(stringResource(if (backupMode == "export") R.string.backup_passphrase_title_export else R.string.backup_passphrase_title_restore)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (backupMode == "export") {
                        Text(stringResource(R.string.backup_passphrase_notice), style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text(stringResource(R.string.backup_passphrase_label)) },
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.testTag("backup_passphrase_input")
                    )
                    if (backupMode == "export") {
                        OutlinedTextField(
                            value = confirm,
                            onValueChange = { confirm = it },
                            label = { Text(stringResource(R.string.backup_passphrase_repeat)) },
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation()
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Checkbox(
                                checked = includeRecords,
                                onCheckedChange = { includeRecords = it },
                                modifier = Modifier.testTag("backup_include_records")
                            )
                            Text(stringResource(R.string.backup_include_records), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = passphrase.length >= 8 && (backupMode != "export" || passphrase == confirm),
                    onClick = {
                        pendingBackupPassphrase = passphrase.toCharArray()
                        pendingIncludeRecords = includeRecords
                        if (backupMode == "export") {
                            backupCreateLauncher.launch("pocketforge-backup.pfbk")
                        } else {
                            backupOpenLauncher.launch(arrayOf("application/octet-stream", "*/*"))
                        }
                        backupMode = null
                    },
                    modifier = Modifier.testTag("backup_passphrase_confirm")
                ) { Text(stringResource(if (backupMode == "export") R.string.backup_confirm_export else R.string.backup_confirm_restore)) }
            },
            dismissButton = {
                TextButton(onClick = { backupMode = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    if (restorePreview != null && pendingRestore != null) {
        val preview = restorePreview!!
        AlertDialog(
            onDismissRequest = {
                pendingRestore?.first?.fill('\u0000')
                pendingRestore = null
                restorePreview = null
            },
            title = { Text(stringResource(R.string.restore_preview_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    preview.projects.forEach { name ->
                        val files = preview.fileCounts[name] ?: 0
                        val tables = preview.recordTables[name].orEmpty()
                        Text(
                            "• $name — $files files" + if (tables.isNotEmpty()) ", records: ${tables.joinToString()}" else "",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (preview.projects.size > 1) {
                        Text(stringResource(R.string.restore_never_overwrites), style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text(stringResource(R.string.restore_never_overwrites), style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val pending = pendingRestore!!
                        pendingRestore = null
                        restorePreview = null
                        viewModel.restoreEncryptedBackup(pending.first, pending.second)
                    },
                    modifier = Modifier.testTag("restore_confirm_button")
                ) { Text(stringResource(R.string.restore_action)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingRestore?.first?.fill('\u0000')
                    pendingRestore = null
                    restorePreview = null
                }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    }

    if (showCreateDialog) {
        CreateProjectDialog(
            isGuided = isGuided,
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, desc, stack, startBlank ->
                if (startBlank) {
                    viewModel.createNewProject(name, desc, stack, startBlank = true)
                } else {
                    val prompt = listOf(name.trim(), desc.trim())
                        .filter { it.isNotBlank() }
                        .joinToString(" — ")
                    viewModel.generateAppFromPrompt(
                        prompt = prompt,
                        explicitName = name.trim(),
                        targetStack = stack
                    )
                }
                showCreateDialog = false
            }
        )
    }
}

@Composable
private fun CalmHeroCard(
    isGuided: Boolean,
    installedModels: Int,
    vectorChunks: Int,
    sqlTableCount: Int,
    onNewProject: () -> Unit
) {
    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_calm_studio_hero_1798602958394)
    } else {
        null
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)),
        shadowElevation = 1.dp
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 8.8f)
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
            ) {
                AsyncImage(
                    model = R.drawable.img_calm_studio_hero_1798602958394,
                    contentDescription = stringResource(R.string.cd_hero_banner),
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color(0xEB1D2D27),
                                    Color(0xBD1D2D27),
                                    Color(0x221D2D27)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusPill(
                        text = if (isGuided) stringResource(R.string.studio_tagline)
                        else stringResource(R.string.status_offline_ready),
                        color = Color(0xFFD7F1E5),
                        icon = Icons.Filled.OfflinePin
                    )
                    Text(
                        text = if (isGuided) "Build calmly, one step at a time" else "Sovereign Local Studio",
                        style = MaterialTheme.typography.headlineMedium,
                        color = Color(0xFFFCFBF8)
                    )
                    Text(
                        text = if (isGuided) {
                            "Create apps right on your phone. Private, offline, and auto-saved."
                        } else {
                            "Flutter cross-platform codegen • SQLite with PostgreSQL syntax support • Optional local AI • Crypto demos"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFE7ECE9)
                    )
                }
            }

            if (isGuided) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ready when you are",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = "No accounts, no required cloud, no pressure.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onNewProject,
                        modifier = Modifier.testTag("hero_new_app_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Create")
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricBadge(
                        label = "Local Models",
                        value = "$installedModels Active",
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBadge(
                        label = "RAG Vectors",
                        value = "$vectorChunks Chunks",
                        accent = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBadge(
                        label = "PG / SQLite",
                        value = "$sqlTableCount Tables",
                        accent = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiFirstAppGeneratorCard(
    liteRtState: LiteRtRuntimeState,
    byokConfig: ByokConfig,
    isGeneratingApp: Boolean,
    onGenerate: (String) -> Unit,
    onStop: () -> Unit,
    onVoiceUnavailable: () -> Unit
) {
    var prompt by remember { mutableStateOf("") }
    val launchVoice = rememberVoicePromptTrigger(
        promptHint = "Say what app or game you want to build",
        onResult = { spoken ->
            prompt = if (prompt.isBlank()) spoken else "$prompt $spoken"
        },
        onUnavailable = onVoiceUnavailable
    )
    val engineBadge = when {
        liteRtState.loadedModelName != null ->
            "On-Device LLM: ${liteRtState.loadedModelName} (${liteRtState.loadedBackend})"
        byokConfig.enabled && byokConfig.hasStoredKey ->
            "Optional BYOK: ${byokConfig.provider.displayName}"
        else ->
            "Instant Offline Engine • Load LiteRT-LM in AI Brain"
    }
    val ideas = listOf(
        "Calculator" to "A calculator with dark mode and saved calculation history",
        "Snake game" to "A playable Snake arcade game with speed controls and high scores",
        "Tic-Tac-Toe" to "A Tic-Tac-Toe game with smart local AI opponent and scoreboard",
        "ADHD tracker" to "An ADHD focus tracker with timer, daily wins summary, and notes search",
        "Budget app" to "A private offline budget and expense tracker with category breakdown"
    )

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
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
                    text = "Say or Type Your App Idea",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            StatusPill(
                text = engineBadge,
                color = MaterialTheme.colorScheme.primary,
                icon = Icons.Filled.Memory
            )
            Text(
                text = "Tap the mic or type what you want. ForgeLocal builds a real interactive app or game with local SQLite storage and synced Flutter code.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                ideas.forEach { (chipLabel, fullPrompt) ->
                    FilterChip(
                        selected = prompt == fullPrompt,
                        onClick = { prompt = fullPrompt },
                        label = { Text(chipLabel, style = MaterialTheme.typography.labelMedium) }
                    )
                }
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("Describe the app or game to build") },
                placeholder = { Text("e.g., A calculator with dark mode or a Snake game") },
                trailingIcon = {
                    IconButton(
                        onClick = launchVoice,
                        modifier = Modifier.testTag("home_voice_prompt_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Mic,
                            contentDescription = "Speak your app idea",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                shape = RoundedCornerShape(14.dp),
                minLines = 1,
                maxLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("home_ai_app_prompt_input")
            )
            Button(
                onClick = {
                    onGenerate(prompt)
                    prompt = ""
                },
                enabled = prompt.isNotBlank() && !isGeneratingApp,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("home_ai_generate_app_button")
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (isGeneratingApp) "Generating App..." else "Build App Now",
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }

        AiGenerationProgressCard(
            liteRtState = liteRtState,
            isGeneratingApp = isGeneratingApp,
            onStop = onStop
        )
    }
}

private data class CalmTemplate(
    val title: String,
    val subtitle: String,
    val icon: ImageVector
)

@Composable
private fun CalmStarterIdeasRow(
    onPickTemplate: (String, String) -> Unit
) {
    val templates = listOf(
        CalmTemplate("Dark Mode Calculator", "Precision calculator with light/dark switch and SQLite history", Icons.Filled.Calculate),
        CalmTemplate("Neon Snake Arcade", "Playable canvas Snake game with touch controls and high scores", Icons.Filled.SportsEsports),
        CalmTemplate("Tic-Tac-Toe Arena", "1P vs smart local Minimax AI or 2P Pass & Play scoreboard", Icons.Filled.Grid3x3),
        CalmTemplate("ADHD Focus Companion", "Calm countdown timer, daily wins queue, and offline notes AI", Icons.Filled.Spa),
        CalmTemplate("Offline Notepad", "Fast multi-note scratchpad with tags, search, and local DB", Icons.Filled.EditNote),
        CalmTemplate("Private Study Cards", "Interactive flip flashcards with mastery tracking offline", Icons.Filled.Book)
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = "Ready-Made Starter Apps",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = "Tap any idea to open a working starter app you can customize.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            templates.forEach { tpl ->
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .width(210.dp)
                        .clickable { onPickTemplate(tpl.title, tpl.subtitle) }
                        .testTag("starter_template_${tpl.title}")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = tpl.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(tpl.title, style = MaterialTheme.typography.titleSmall)
                        Text(
                            tpl.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectOverviewCard(
    project: AppProjectEntity,
    models: List<LocalModelEntity>,
    isGuided: Boolean,
    onRunFullScreen: () -> Unit,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val blueprint = remember(project.blueprintJson) {
        BlueprintCodec.fromJson(project.blueprintJson, project.name)
    }
    val archName = remember(models, project.primaryModelId) {
        models.find { it.id == project.primaryModelId }?.name ?: "Local Architect"
    }
    val coderName = remember(models, project.coderModelId) {
        models.find { it.id == project.coderModelId }?.name ?: "Local Coder"
    }

    StudioCard(
        modifier = Modifier
            .clickable(onClick = onOpen)
            .testTag("project_card_${project.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (project.deletionState == "deletion_incomplete") {
                    Text(
                        text = stringResource(R.string.deletion_incomplete_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Text(
                    text = project.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_project_${project.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete project ${project.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (isGuided) {
            StatusPill(
                text = "Runnable Offline App • Private Local DB",
                color = MaterialTheme.colorScheme.primary,
                icon = Icons.Filled.CheckCircle
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onRunFullScreen,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1.2f)
                        .heightIn(min = 48.dp)
                        .testTag("run_project_${project.id}")
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Run App", style = MaterialTheme.typography.labelLarge)
                }
                FilledTonalButton(
                    onClick = onOpen,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_project_${project.id}")
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Studio", style = MaterialTheme.typography.labelLarge)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusPill(
                    text = "${blueprint.blocks.size} UI Blocks",
                    color = MaterialTheme.colorScheme.primary,
                    icon = Icons.Filled.Storage
                )
                StatusPill(
                    text = "Source project",
                    color = MaterialTheme.colorScheme.tertiary,
                    icon = Icons.Filled.Security
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Multi-Model: $archName + $coderName",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onRunFullScreen,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("run_project_${project.id}")
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Run")
                }
                FilledTonalButton(
                    onClick = onOpen,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("open_project_${project.id}")
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Studio")
                }
                FilledTonalButton(
                    onClick = onExport,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("export_project_${project.id}")
                ) {
                    Icon(
                        Icons.Filled.Download,
                        contentDescription = stringResource(R.string.cd_export_flutter),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateProjectDialog(
    isGuided: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, String, String, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var startBlank by remember { mutableStateOf(false) }
    val stacks = listOf(
        "Flutter + SQLite with PostgreSQL syntax support + Local RAG",
        "Flutter + local planning + encrypted studio vault",
        "Offline CRUD with local storage"
    )
    var selectedStack by remember { mutableStateOf(stacks.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text(if (isGuided) "Name Your New App" else "New Offline App Project") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (isGuided) {
                        "Saved privately on your phone with its own local database."
                    } else {
                        "Creates an offline Flutter + PostgreSQL/SQLite workspace."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("App Name") },
                    placeholder = { Text("e.g., Calm Daily Planner") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_project_name_input")
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("What should it help you do?") },
                    placeholder = { Text("Keep track of ideas and tasks privately") },
                    shape = RoundedCornerShape(14.dp),
                    minLines = 1,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("new_project_desc_input")
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "How should we build it?",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !startBlank,
                            onClick = { startBlank = false },
                            label = { Text("Generate with AI") }
                        )
                        FilterChip(
                            selected = startBlank,
                            onClick = { startBlank = true },
                            label = { Text("Start Blank") }
                        )
                    }
                    Text(
                        text = if (!startBlank) {
                            "On-device AI generates tailored screens, a private local database, and Flutter code end-to-end and opens your live app right away."
                        } else {
                            "Opens an empty screen so you can add only the sections you want, one by one."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (!isGuided) {
                    Text("Target Cross-Platform Stack", style = MaterialTheme.typography.labelLarge)
                    stacks.forEach { stack ->
                        FilterChip(
                            selected = selectedStack == stack,
                            onClick = { selectedStack = stack },
                            label = { Text(stack, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name, description, selectedStack, startBlank) },
                enabled = name.isNotBlank(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.testTag("confirm_create_project_button")
            ) {
                Text(if (!startBlank) "Generate App" else "Create Blank")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
