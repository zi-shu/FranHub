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
    fun `new folder always gets four digit suffix`() {
        assertEquals("notes-abcd", WorkspaceDirectoryNaming.folderSegment("notes", id, 1))
        assertEquals("v2-abcd", WorkspaceDirectoryNaming.folderSegment("笔记 v2", id, 1))
        assertEquals("folder-abcd", WorkspaceDirectoryNaming.folderSegment("笔记", id, 1))
    }

    @Test
    fun `legacy folder keeps old segment`() {
        assertEquals("notes", WorkspaceDirectoryNaming.folderSegment("notes", id, 0))
        assertEquals("v2-abcdef", WorkspaceDirectoryNaming.folderSegment("笔记 v2", id, 0))
        assertEquals("folder-abcdef", WorkspaceDirectoryNaming.folderSegment("笔记", id, 0))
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
    fun `session cwd for grouped session nests under folder`() {
        val cwd = WorkspaceDirectoryNaming.sessionCwd(
            assistantName = "assistant1",
            assistantId = id,
            folderName = "notes",
            folderId = id,
            sessionTitle = "hello",
            sessionId = "112233445566",
        )
        assertEquals("/workspace/assistant1/notes/hello-1122", cwd)
    }

    @Test
    fun `session cwd for ungrouped session sits under assistant`() {
        val cwd = WorkspaceDirectoryNaming.sessionCwd(
            assistantName = "assistant1",
            assistantId = id,
            folderName = null,
            folderId = null,
            sessionTitle = "hello",
            sessionId = "112233445566",
        )
        assertEquals("/workspace/assistant1/hello-1122", cwd)
    }

    @Test
    fun `blank session title falls back to session id segment`() {
        val cwd = WorkspaceDirectoryNaming.sessionCwd(
            assistantName = "assistant1",
            assistantId = id,
            folderName = null,
            folderId = null,
            sessionTitle = "",
            sessionId = "112233445566",
        )
        assertEquals("/workspace/assistant1/session-1122", cwd)
    }

    @Test
    fun `pure chinese session title falls back to id`() {
        val cwd = WorkspaceDirectoryNaming.sessionCwd(
            assistantName = "assistant1",
            assistantId = id,
            folderName = null,
            folderId = null,
            sessionTitle = "验证集标注方案",
            sessionId = "112233445566",
        )
        assertEquals("/workspace/assistant1/session-1122", cwd)
    }

    @Test
    fun `relative path strips the workspace root`() {
        assertEquals("a/b", WorkspaceDirectoryNaming.relativeToWorkspaceRoot("/workspace/a/b"))
        assertEquals("a", WorkspaceDirectoryNaming.relativeToWorkspaceRoot("/workspace/a"))
    }
}
