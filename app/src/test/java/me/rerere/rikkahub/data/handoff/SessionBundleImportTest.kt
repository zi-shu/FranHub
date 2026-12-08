package me.rerere.rikkahub.data.handoff

import me.rerere.rikkahub.data.model.Folder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun `导入会话挂到文件夹并把工作目录定在文件夹本身`() {
        val conversation = buildImportedConversation(
            document = document(),
            folder = folder,
            workspaceId = workspaceId,
            relativePath = "assistant-abc/folder-def",
        )

        assertNotNull(conversation)
        assertEquals(folder.id, conversation!!.folderId)
        assertEquals(folder.assistantId, conversation.assistantId)
        assertEquals("/workspace/assistant-abc/folder-def", conversation.workspaceCwd)
        assertEquals(2, conversation.messageNodes.size)
        assertEquals(workspaceId, conversation.config?.workspaceId)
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
            workspaceId = workspaceId,
            relativePath = "a/b",
        )
        assertEquals(1, conversation?.messageNodes?.size)
    }

    @Test
    fun `没有可导入文本时返回 null`() {
        val conversation = buildImportedConversation(
            document = document(messages = listOf(SessionBundleMessage("tool", "忽略"))),
            folder = folder,
            workspaceId = workspaceId,
            relativePath = "a/b",
        )
        assertNull(conversation)
    }
}
