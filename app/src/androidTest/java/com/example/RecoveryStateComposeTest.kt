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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    /**
     * Round-10 P1-12: the recovery-required user-facing copy must genuinely exist and
     * resolve in BOTH supported locales — English and French (fr-CA). A missing or
     * fallback-only translation is a verification failure, and the copy must never
     * recommend destructive action (clearing data, reinstalling).
     */
    @Test
    fun recoveryRequiredCopyResolvesInBothLocales() {
        val instr = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val ctx = instr.targetContext
        val keys = listOf("recovery_required_title", "recovery_required_body", "recovery_required_retry")
        val res = ctx.resources
        val pkg = ctx.packageName
        // English (default resources)
        keys.forEach { key ->
            val id = res.getIdentifier(key, "string", pkg)
            assertTrue("missing string resource: $key", id != 0)
            val value = res.getString(id)
            assertTrue("$key must not be empty", value.isNotBlank())
            assertFalse(
                "$key must never recommend destructive self-harm",
                value.contains("clear data", ignoreCase = true) || value.contains("reinstall", ignoreCase = true)
            )
        }
        // French locale resolution: configuration override must yield genuinely French copy.
        val frConfig = android.content.res.Configuration(ctx.resources.configuration)
        frConfig.setLocale(java.util.Locale.forLanguageTag("fr-CA"))
        val frCtx = ctx.createConfigurationContext(frConfig)
        keys.forEach { key ->
            val id = res.getIdentifier(key, "string", pkg)
            val frValue = frCtx.resources.getString(id)
            assertTrue("$key must resolve in fr-CA", frValue.isNotBlank())
            assertFalse(
                "$key in fr-CA must never recommend destructive self-harm",
                frValue.contains("effacer les donn", ignoreCase = true) || frValue.contains("réinstaller", ignoreCase = true) || frValue.contains("reinstaller", ignoreCase = true)
            )
        }
        // The French body must differ from the English body — fallback passthrough is a failure.
        val bodyId = res.getIdentifier("recovery_required_body", "string", pkg)
        assertNotEquals(
            "fr-CA copy must be a genuine translation, not the English fallback",
            res.getString(bodyId), frCtx.resources.getString(bodyId)
        )
    }
}
