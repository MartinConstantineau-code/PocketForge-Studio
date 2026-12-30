package com.example.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DashboardCustomize
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.outlined.DashboardCustomize
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.AppProjectEntity
import com.example.ui.components.CalmFloatingSnackbar
import com.example.ui.components.FullScreenGeneratedAppOverlay
import com.example.ui.screens.DataRagScreen
import com.example.ui.screens.ModelsAgentsScreen
import com.example.ui.screens.SecurityVaultScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.ForgeLocalTheme
import com.example.ui.viewmodel.ExperienceMode
import com.example.ui.viewmodel.ForgeViewModel

private data class NavDestination(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val Destinations = listOf(
    NavDestination(R.string.nav_studio, Icons.Filled.DashboardCustomize, Icons.Outlined.DashboardCustomize, "nav_studio"),
    NavDestination(R.string.nav_models, Icons.Filled.Memory, Icons.Outlined.Memory, "nav_models"),
    NavDestination(R.string.nav_data, Icons.Filled.Storage, Icons.Outlined.Storage, "nav_data"),
    NavDestination(R.string.nav_vault, Icons.Filled.Security, Icons.Outlined.Security, "nav_vault")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForgeLocalApp(viewModel: ForgeViewModel) {
    val darkTheme by viewModel.darkTheme.collectAsStateWithLifecycle()
    val experienceMode by viewModel.experienceMode.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val models by viewModel.localModels.collectAsStateWithLifecycle()
    val pipelines by viewModel.pipelines.collectAsStateWithLifecycle()
    val vectorDocuments by viewModel.vectorDocuments.collectAsStateWithLifecycle()
    val vectorChunkCount by viewModel.vectorChunkCount.collectAsStateWithLifecycle()
    val fineTuneSamples by viewModel.fineTuneSamples.collectAsStateWithLifecycle()
    val fineTuneAdapters by viewModel.fineTuneAdapters.collectAsStateWithLifecycle()
    val vaultSecrets by viewModel.vaultSecrets.collectAsStateWithLifecycle()
    val runtime by viewModel.runtime.collectAsStateWithLifecycle()
    val security by viewModel.security.collectAsStateWithLifecycle()

    var currentTab by remember { mutableIntStateOf(0) }
    var pendingExportProject by remember { mutableStateOf<AppProjectEntity?>(null) }
    var pendingImportModelRole by remember { mutableStateOf("CODER") }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(runtime.statusBanner) {
        val message = runtime.statusBanner
        if (!message.isNullOrBlank()) {
            snackbarHostState.showSnackbar(message)
            viewModel.clearStatusBanner()
        }
    }

    val exportBundleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        val project = pendingExportProject
        if (uri != null && project != null) {
            viewModel.exportProjectZip(project.id, uri)
        }
        pendingExportProject = null
    }

    val importLiteRtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveDisplayName(context, uri) ?: "custom_model.litertlm"
            viewModel.importLiteRtModelFile(uri, fileName)
        }
    }

    val importModelLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveDisplayName(context, uri) ?: "custom_model.litertlm"
            viewModel.importLocalModelUri(uri, fileName, pendingImportModelRole)
        }
    }

    val importRagDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveDisplayName(context, uri) ?: "imported_doc.txt"
            viewModel.importDocumentViaSaf(uri, fileName, "imported")
        }
    }

    ForgeLocalTheme(darkTheme = darkTheme) {
        val navBarColors = NavigationBarItemDefaults.colors(
            selectedIconColor = MaterialTheme.colorScheme.primary,
            selectedTextColor = MaterialTheme.colorScheme.primary,
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
        )
        val navRailColors = NavigationRailItemDefaults.colors(
            selectedIconColor = MaterialTheme.colorScheme.primary,
            selectedTextColor = MaterialTheme.colorScheme.primary,
            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
        )

        val launchedProject = remember(projects, runtime.launchedAppProjectId) {
            projects.firstOrNull { it.id == runtime.launchedAppProjectId }
        }


        if (launchedProject != null && runtime.htmlOwnerId == launchedProject.id && runtime.runnableAppHtml.isNotBlank()) {
            val appBridge = remember(viewModel, launchedProject.id) { viewModel.createOfflineAppBridge(launchedProject.id) }
            FullScreenGeneratedAppOverlay(
                appName = launchedProject.name,
                htmlContent = runtime.runnableAppHtml,
                reloadKey = "${launchedProject.id}_${runtime.runtimeReloadNonce}_$darkTheme",
                darkTheme = darkTheme,
                bridge = appBridge,
                onEditCode = {
                    currentTab = 0
                    viewModel.editProjectFromFullScreen(launchedProject.id)
                },
                onExit = { viewModel.exitLaunchedApp() }
            )
            return@ForgeLocalTheme
        }

        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = {
                    SnackbarHost(hostState = snackbarHostState) { data ->
                        CalmFloatingSnackbar(snackbarData = data)
                    }
                },
                topBar = {
                    if (runtime.selectedProjectId == null || currentTab != 0) {
                        Column {
                            CenterAlignedTopAppBar(
                                title = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.primary)
                                        )
                                        Text(
                                            text = stringResource(R.string.app_name),
                                            style = MaterialTheme.typography.headlineSmall,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                    }
                                },
                                navigationIcon = {
                                    Box(modifier = Modifier.padding(start = 12.dp)) {
                                        val isTech = experienceMode == ExperienceMode.TECHNICAL
                                        Surface(
                                            onClick = { viewModel.toggleExperienceMode() },
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (isTech) {
                                                MaterialTheme.colorScheme.primaryContainer
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            border = BorderStroke(
                                                0.85.dp,
                                                if (isTech) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                                else MaterialTheme.colorScheme.outlineVariant
                                            ),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("toggle_experience_mode_button")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isTech) Icons.Filled.Code else Icons.Filled.Spa,
                                                    contentDescription = stringResource(R.string.cd_toggle_mode),
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Text(
                                                    text = experienceMode.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                            }
                                        }
                                    }
                                },
                                actions = {
                                    IconButton(
                                        onClick = { viewModel.toggleDarkTheme() },
                                        modifier = Modifier.testTag("toggle_theme_button")
                                    ) {
                                        Surface(
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(0.85.dp, MaterialTheme.colorScheme.outlineVariant),
                                            modifier = Modifier.size(36.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = if (darkTheme) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                                    contentDescription = stringResource(R.string.cd_toggle_theme),
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(6.dp))
                                },
                                colors = TopAppBarDefaults.topAppBarColors(
                                    containerColor = MaterialTheme.colorScheme.background
                                )
                            )
                            HorizontalDivider(
                                thickness = 0.6.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
                            )
                        }
                    }
                },
                bottomBar = {
                    if (!useNavigationRail) {
                        Column {
                            HorizontalDivider(
                                thickness = 0.6.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
                            )
                            NavigationBar(
                                windowInsets = WindowInsets.navigationBars,
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp
                            ) {
                                Destinations.forEachIndexed { idx, dest ->
                                    val selected = currentTab == idx
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { currentTab = idx },
                                        colors = navBarColors,
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                                contentDescription = stringResource(dest.labelRes)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = stringResource(dest.labelRes),
                                                style = MaterialTheme.typography.labelMedium
                                            )
                                        },
                                        modifier = Modifier.testTag(dest.testTag)
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useNavigationRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxHeight()
                        ) {
                            Destinations.forEachIndexed { idx, dest ->
                                val selected = currentTab == idx
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentTab = idx },
                                    colors = navRailColors,
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = stringResource(dest.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(dest.labelRes)) },
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 860.dp)
                        ) {
                            AnimatedContent(
                                targetState = currentTab,
                                transitionSpec = {
                                    fadeIn(animationSpec = tween(220)) togetherWith
                                        fadeOut(animationSpec = tween(180))
                                },
                                label = "main_tab_transition"
                            ) { tab ->
                                when (tab) {
                                    0 -> StudioScreen(
                                        projects = projects,
                                        models = models,
                                        vectorChunkCount = vectorChunkCount,
                                        runtime = runtime,
                                        experienceMode = experienceMode,
                                        viewModel = viewModel,
                                        onRequestExportBundle = { project ->
                                            pendingExportProject = project
                                            val slug = project.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "forgelocal_app" }
                                            exportBundleLauncher.launch("${slug}_forgelocal.zip")
                                        }
                                    )
                                    1 -> ModelsAgentsScreen(
                                        models = models,
                                        pipelines = pipelines,
                                        fineTuneSamples = fineTuneSamples,
                                        fineTuneAdapters = fineTuneAdapters,
                                        runtime = runtime,
                                        experienceMode = experienceMode,
                                        viewModel = viewModel,
                                        onImportModelFile = { role ->
                                            pendingImportModelRole = role
                                            importModelLauncher.launch(arrayOf("*/*"))
                                        },
                                        onImportLiteRtFile = {
                                            importLiteRtLauncher.launch(arrayOf("*/*"))
                                        },
                                        onOpenProjectInStudio = { projectId ->
                                            viewModel.openProject(projectId)
                                            currentTab = 0
                                        }
                                    )
                                    2 -> DataRagScreen(
                                        vectorDocuments = vectorDocuments,
                                        vectorChunkCount = vectorChunkCount,
                                        runtime = runtime,
                                        experienceMode = experienceMode,
                                        viewModel = viewModel,
                                        onImportDocumentSaf = {
                                            importRagDocLauncher.launch(arrayOf("text/*", "application/json"))
                                        }
                                    )
                                    3 -> SecurityVaultScreen(
                                        secrets = vaultSecrets,
                                        security = security,
                                        experienceMode = experienceMode,
                                        viewModel = viewModel
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    } catch (_: Exception) {
        null
    }
}
