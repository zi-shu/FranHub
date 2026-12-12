package me.rerere.rikkahub.data.handoff

import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.data.workspace.WorkspaceDirectoryNaming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.uuid.Uuid

class SessionBundleImportTest {

    private val folder = Folder(
        id = Uuid.parse("11111111-1111-4111-8111-111111111111"),
        assistantId = Uuid.parse("22222222-2222-4222-8222-222222222222"),
        name = "测试文件夹",
        createAt = Instant.parse("2026-12-01T00:00:00Z"),
    )
    private val workspaceId = Uuid.parse("33333333-3333-4333-8333-333333333333")

    private fun document(
        sessionId: String = "dsh-session-1",
        messages: List<SessionBundleMessage> = listOf(
            SessionBundleMessage("user", "第一问"),
            SessionBundleMessage("assistant", "第一答"),
        ),
    ) = SessionBundleDocument(
        sessionId = sessionId,
        title = "PC 交接",
        createdAt = "2026-12-07T10:00:00+08:00",
        updatedAt = "2026-12-07T10:05:00+08:00",
        exportedAt = "2026-12-07T10:10:00+08:00",
        messages = messages,
    )

    @Test
    fun `来源不是 UUID 时会话 id 稳定可复现`() {
        val first = sessionConversationId("dsh-session-1")
        val second = sessionConversationId("dsh-session-1")
        val other = sessionConversationId("dsh-session-2")

        assertEquals(first, second)
        assertNotEquals(first, other)
    }

    @Test
    fun `来源是 UUID 时原样复用`() {
        val id = "2f0e0d0a-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
        assertEquals(Uuid.parse(id), sessionConversationId(id))
    }

    @Test
    fun `导入会话挂到文件夹并把工作目录定在会话自己的目录`() {
        val conversation = buildImportedConversation(
            document = document(),
            folder = folder,
            assistantName = "测试助手",
            workspaceId = workspaceId,
        )

        assertNotNull(conversation)
        assertEquals(folder.id, conversation!!.folderId)
        assertEquals(folder.assistantId, conversation.assistantId)
        val cwd = conversation.workspaceCwd!!
        val folderCwd = WorkspaceDirectoryNaming.relativeCwd(
            assistantName = "测试助手",
            assistantId = folder.assistantId.toString(),
            folderName = folder.name,
            folderId = folder.id.toString(),
        )
        // 会话目录在同步单位（会话文件夹）之下，文件同步仍按文件夹整组走
        assertTrue(cwd, cwd.startsWith("/workspace/$folderCwd/"))
        assertNotEquals("/workspace/$folderCwd", cwd)
        assertTrue(cwd, cwd.endsWith(sessionConversationId("dsh-session-1").toString().take(4)))
        assertEquals(2, conversation.messageNodes.size)
        assertEquals(workspaceId, conversation.config?.workspaceId)
    }

    @Test
    fun `同名会话来自不同来源时落在不同目录`() {
        val first = buildImportedConversation(document("dsh-session-1"), folder, "测试助手", workspaceId)
        val second = buildImportedConversation(document("dsh-session-2"), folder, "测试助手", workspaceId)

        assertNotNull(first)
        assertNotNull(second)
        assertNotEquals(first!!.workspaceCwd, second!!.workspaceCwd)
    }

    @Test
    fun `空文本消息被跳过`() {
        val conversation = buildImportedConversation(
            document = document(
                messages = listOf(
                    SessionBundleMessage("user", "   "),
                    SessionBundleMessage("assistant", "有内容"),
                ),
            ),
            folder = folder,
            assistantName = "测试助手",
            workspaceId = workspaceId,
        )
        assertEquals(1, conversation?.messageNodes?.size)
    }

    @Test
    fun `没有可导入文本时返回 null`() {
        val conversation = buildImportedConversation(
            document = document(messages = listOf(SessionBundleMessage("tool", "忽略"))),
            folder = folder,
            assistantName = "测试助手",
            workspaceId = workspaceId,
        )
        assertNull(conversation)
    }
}
