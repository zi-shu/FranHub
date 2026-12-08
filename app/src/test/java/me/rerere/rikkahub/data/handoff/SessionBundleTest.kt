package me.rerere.rikkahub.data.handoff

import kotlinx.serialization.json.Json
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import kotlin.uuid.Uuid

class SessionBundleTest {

    private fun sampleConversation(): Conversation = Conversation(
        id = Uuid.parse("2f0e0d0a-1a2b-4c3d-8e9f-0a1b2c3d4e5f"),
        assistantId = Uuid.random(),
        title = "交接测试",
        messageNodes = listOf(
            UIMessage.user("第一问").toMessageNode(),
            UIMessage.assistant("第一答").toMessageNode(),
        ),
    )

    @Test
    fun `只保留用户与助手的文本消息`() {
        val document = buildSessionBundleDocument(
            conversation = sampleConversation(),
            workspaceCwd = "/workspace/助手/文件夹",
            exportedAt = Instant.parse("2026-12-07T12:00:00Z"),
            zone = ZoneId.of("Asia/Shanghai"),
        )

        assertEquals(SESSION_BUNDLE_FORMAT, document.format)
        assertEquals(listOf("user", "assistant"), document.messages.map { it.role })
        assertEquals(listOf("第一问", "第一答"), document.messages.map { it.text })
        assertEquals("/workspace/助手/文件夹", document.workspaceCwd)
    }

    @Test
    fun `JSON 字段名与约定一致`() {
        val document = buildSessionBundleDocument(
            conversation = sampleConversation(),
            workspaceCwd = null,
            exportedAt = Instant.parse("2026-12-07T12:00:00Z"),
            zone = ZoneId.of("Asia/Shanghai"),
        )
        // 生产侧 bundleJson 开了 encodeDefaults；这里保持一致，否则 null 与 0 值字段会被省略
        val json = Json { encodeDefaults = true }
            .encodeToString(SessionBundleDocument.serializer(), document)

        assertTrue(json.contains("\"session_id\""))
        assertTrue(json.contains("\"workspace_cwd\""))
        assertTrue(json.contains("\"created_at\""))
        assertTrue(json.contains("\"tool_calls\""))
    }
}
