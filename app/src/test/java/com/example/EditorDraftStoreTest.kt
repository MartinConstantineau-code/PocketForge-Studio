package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.EditorDraftStore
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P0-02 regression tests: uncommitted editor edits must survive navigation,
 * lifecycle events and recoverable interruptions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EditorDraftStoreTest {

    private fun store() = EditorDraftStore(ApplicationProvider.getApplicationContext<Context>())

    @Test
    fun `draft survives a store restart, simulating process death`() = runTest {
        val first = store()
        first.saveDraft(1L, "lib/main.dart", "abc123", "edited content")
        // A brand-new instance reads from the same durable directory.
        val second = store()
        val draft = second.loadDraft(1L, "lib/main.dart")
        assertNotNull(draft)
        assertEquals("edited content", draft!!.content)
        assertEquals("abc123", draft.baseSha256)
        second.clearDraft(1L, "lib/main.dart")
    }

    @Test
    fun `drafts are isolated per project and per file`() = runTest {
        val s = store()
        s.saveDraft(1L, "a.txt", "h", "one")
        s.saveDraft(1L, "b.txt", "h", "two")
        s.saveDraft(2L, "a.txt", "h", "other project")
        assertEquals("one", s.loadDraft(1L, "a.txt")!!.content)
        assertEquals("two", s.loadDraft(1L, "b.txt")!!.content)
        assertEquals("other project", s.loadDraft(2L, "a.txt")!!.content)
        assertEquals(2, s.listDrafts(1L).size)
        s.clearProject(1L)
        s.clearProject(2L)
    }

    @Test
    fun `clearing a draft removes it completely`() = runTest {
        val s = store()
        s.saveDraft(3L, "x.txt", "h", "data")
        s.clearDraft(3L, "x.txt")
        assertNull(s.loadDraft(3L, "x.txt"))
    }

    @Test
    fun `overwrite updates the existing draft`() = runTest {
        val s = store()
        s.saveDraft(4L, "f.txt", "h", "v1")
        s.saveDraft(4L, "f.txt", "h", "v2 longer content")
        assertEquals("v2 longer content", s.loadDraft(4L, "f.txt")!!.content)
        assertEquals(1, s.listDrafts(4L).size)
        s.clearProject(4L)
    }

    @Test
    fun `no tmp files are left behind after save`() = runTest {
        val s = store()
        s.saveDraft(5L, "f.txt", "h", "content")
        val dir = java.io.File(
            ApplicationProvider.getApplicationContext<Context>().filesDir,
            "editor_drafts/5"
        )
        val leftovers = dir.listFiles { f -> f.name.endsWith(".tmp") }
        assertTrue(leftovers == null || leftovers.isEmpty())
        s.clearProject(5L)
    }

    @Test
    fun `multiline content round trips exactly`() = runTest {
        val s = store()
        val content = "line1\nline2\n\nline4 with unicode éè\n"
        s.saveDraft(6L, "f.txt", "h", content)
        assertEquals(content, s.loadDraft(6L, "f.txt")!!.content)
        s.clearProject(6L)
    }

    @Test
    fun `sha256 is stable`() {
        assertEquals(EditorDraftStore.sha256("hello"), EditorDraftStore.sha256("hello"))
        assertTrue(EditorDraftStore.sha256("hello") != EditorDraftStore.sha256("hellp"))
    }
}
