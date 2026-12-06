package me.rerere.rikkahub.data.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceDirectoryNamingTest {
    private val id = "abcdef123456"

    @Test
    fun `ascii name passes through unchanged`() {
        assertEquals("notes", WorkspaceDirectoryNaming.segment("notes", "folder", id))
        assertEquals("v0.3.6", WorkspaceDirectoryNaming.segment("v0.3.6", "folder", id))
        assertEquals("my_folder-2", WorkspaceDirectoryNaming.segment("my_folder-2", "folder", id))
    }

    @Test
    fun `pure chinese name falls back to prefixed id`() {
        assertEquals("folder-abcdef", WorkspaceDirectoryNaming.segment("笔记", "folder", id))
        assertEquals("assistant-abcdef", WorkspaceDirectoryNaming.segment("助手", "assistant", id))
    }

    @Test
    fun `mixed name keeps ascii part and appends id`() {
        assertEquals("v2-abcdef", WorkspaceDirectoryNaming.segment("笔记 v2", "folder", id))
    }

    @Test
    fun `illegal characters become underscores`() {
        assertEquals("a_b_c", WorkspaceDirectoryNaming.segment("a/b:c", "folder", id))
        assertEquals("a_b", WorkspaceDirectoryNaming.segment("a  b", "folder", id))
    }

    @Test
    fun `dot only names never escape the parent directory`() {
        assertEquals("folder-abcdef", WorkspaceDirectoryNaming.segment("..", "folder", id))
        assertEquals("folder-abcdef", WorkspaceDirectoryNaming.segment(".", "folder", id))
        assertEquals("folder-abcdef", WorkspaceDirectoryNaming.segment("   ", "folder", id))
    }

    @Test
    fun `long names are truncated within the limit`() {
        val long = "a".repeat(100)
        assertEquals(WorkspaceDirectoryNaming.MAX_SEGMENT_LENGTH, WorkspaceDirectoryNaming.segment(long, "folder", id).length)

        val longChinese = "笔记".repeat(40) + "a".repeat(100)
        val segment = WorkspaceDirectoryNaming.segment(longChinese, "folder", id)
        assertTrue(segment.length <= WorkspaceDirectoryNaming.MAX_SEGMENT_LENGTH)
        assertTrue(segment.endsWith("-abcdef"))
    }

    @Test
    fun `stored cwd wins over default`() {
        val resolved = WorkspaceDirectoryNaming.resolveCwd(
            storedCwd = "/workspace/custom/place",
            assistantName = "助手1",
            assistantId = id,
            folderName = "笔记",
            folderId = id,
        )
        assertEquals("/workspace/custom/place", resolved)
    }

    @Test
    fun `blank stored cwd resolves to folder directory`() {
        val resolved = WorkspaceDirectoryNaming.resolveCwd(
            storedCwd = "  ",
            assistantName = "assistant1",
            assistantId = id,
            folderName = "notes",
            folderId = id,
        )
        assertEquals("/workspace/assistant1/notes", resolved)
    }

    @Test
    fun `conversation without folder resolves to assistant directory`() {
        val resolved = WorkspaceDirectoryNaming.resolveCwd(
            storedCwd = null,
            assistantName = "assistant1",
            assistantId = id,
            folderName = null,
            folderId = null,
        )
        assertEquals("/workspace/assistant1", resolved)
    }

    @Test
    fun `relative path strips the workspace root`() {
        assertEquals("a/b", WorkspaceDirectoryNaming.relativeToWorkspaceRoot("/workspace/a/b"))
        assertEquals("a", WorkspaceDirectoryNaming.relativeToWorkspaceRoot("/workspace/a"))
    }
}
