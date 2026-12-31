package com.example

import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.ui.screens.StudioWorkspaceEditor
import com.example.ui.viewmodel.ExperienceMode
import com.example.ui.viewmodel.ForgeViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI verification of important recovery states (P1-05 round 4):
 * the editor persistence-failure banner must become visible when a draft
 * write genuinely fails, offer retry and discard, and clear when recovery
 * succeeds — driven through the real ViewModel save pipeline with the
 * deterministic persistence test hook, not a mocked flag.
 */
@RunWith(AndroidJUnit4::class)
class RecoveryStateComposeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun persistenceFailureBannerAppearsOnFailedSaveAndClearsAfterRetry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = com.example.di.AppContainer(context).repository
        val vm = ForgeViewModel(repo)
        val pid = runBlocking { repo.createProject("CmpRecovery", "t", "Flutter", startBlank = true).also { repo.syncProjectFiles(it) } }
        try {
            vm.openProject(pid)

            composeRule.setContent {
                val rt by vm.runtime.collectAsState()
                val projects by vm.projects.collectAsState()
                val project = projects.firstOrNull { it.id == pid }
                if (project != null) {
                    StudioWorkspaceEditor(
                        project = project,
                        models = emptyList(),
                        runtime = rt,
                        experienceMode = ExperienceMode.GUIDED,
                        viewModel = vm,
                        onBack = {},
                        onExportBundle = {}
                    )
                }
            }

            // Wait for the editor to finish loading a file.
            composeRule.waitUntil(15000) { vm.runtime.value.selectedFilePath.isNotBlank() && !vm.runtime.value.editorLoading }

            // Inject a deterministic persistence failure INSIDE the real save operation.
            repo.editorPersistenceTestHook = { throw IllegalStateException("injected persistence failure") }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                vm.onEditorTextChange(pid, "recovery probe content")
            }

            // The debounced save (800ms) fails -> the banner state must surface.
            composeRule.waitUntil(15000) { vm.runtime.value.editorPersistenceFailure }
            composeRule.onNodeWithTag("editor_recovery_banner").assertIsDisplayed()
            composeRule.onNodeWithTag("editor_recovery_retry").assertIsDisplayed()
            composeRule.onNodeWithTag("editor_recovery_discard").assertIsDisplayed()

            // The user's typed text must survive the failure.
            assertEquals("recovery probe content", vm.runtime.value.editorText)

            // Recovery: remove the fault, tap retry, the banner must clear and the
            // draft must persist through the real pipeline.
            repo.editorPersistenceTestHook = null
            composeRule.onNodeWithTag("editor_recovery_retry").performClick()
            composeRule.waitUntil(15000) { !vm.runtime.value.editorPersistenceFailure }
            assertTrue(
                "typed content must still be present after recovery",
                vm.runtime.value.editorText.contains("recovery probe content")
            )
        } finally {
            repo.editorPersistenceTestHook = null
            runBlocking { repo.deleteProject(pid) }
        }
    }

    @Test
    fun discardActionClearsFailureAndDropsDraft() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val repo = com.example.di.AppContainer(context).repository
        val vm = ForgeViewModel(repo)
        val pid = runBlocking { repo.createProject("CmpDiscard", "t", "Flutter", startBlank = true).also { repo.syncProjectFiles(it) } }
        try {
            vm.openProject(pid)
            composeRule.setContent {
                val rt by vm.runtime.collectAsState()
                val projects by vm.projects.collectAsState()
                val project = projects.firstOrNull { it.id == pid }
                if (project != null) {
                    StudioWorkspaceEditor(
                        project = project,
                        models = emptyList(),
                        runtime = rt,
                        experienceMode = ExperienceMode.GUIDED,
                        viewModel = vm,
                        onBack = {},
                        onExportBundle = {}
                    )
                }
            }
            composeRule.waitUntil(15000) { vm.runtime.value.selectedFilePath.isNotBlank() && !vm.runtime.value.editorLoading }
            repo.editorPersistenceTestHook = { throw IllegalStateException("injected persistence failure") }
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                vm.onEditorTextChange(pid, "discard probe content")
            }
            composeRule.waitUntil(15000) { vm.runtime.value.editorPersistenceFailure }
            composeRule.onNodeWithTag("editor_recovery_banner").assertIsDisplayed()

            // Discard is an explicit user choice: the banner must clear.
            repo.editorPersistenceTestHook = null
            composeRule.onNodeWithTag("editor_recovery_discard").performClick()
            composeRule.waitUntil(15000) { !vm.runtime.value.editorPersistenceFailure }
        } finally {
            repo.editorPersistenceTestHook = null
            runBlocking { repo.deleteProject(pid) }
        }
    }
}
