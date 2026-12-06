package me.rerere.rikkahub.data.handoff

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandoffMarkdownTest {
    private fun node(message: UIMessage) = MessageNode(messages = listOf(message), selectIndex = 0)

    private fun render(
        nodes: List<MessageNode>,
        options: HandoffRenderOptions = HandoffRenderOptions(),
        title: String = "会话标题",
    ) = renderHandoffMarkdown(
        title = title,
        nodes = nodes,
        conversationId = "3f2c0000-0000-0000-0000-000000000001",
        assistantName = "助手甲",
        workspaceId = "0f0b0000-0000-0000-0000-000000000002",
        workspaceCwd = "/workspace/foo",
        createdAt = "2026-12-06T10:00:00+08:00",
        updatedAt = "2026-12-06T21:00:00+08:00",
        exportedAt = "2026-12-06T21:45:00+08:00",
        options = options,
    )

    @Test
    fun `renders front matter and per-role headings`() {
        val document = render(listOf(node(UIMessage.user("你好")), node(UIMessage.assistant("在"))))
        assertTrue(document.markdown.startsWith("---\nhandoff: franhub\n"))
        assertTrue(document.markdown.contains("conversation_id: \"3f2c0000-0000-0000-0000-000000000001\""))
        assertTrue(document.markdown.contains("# 会话标题"))
        assertTrue(document.markdown.contains("## 用户\n\n你好"))
        assertTrue(document.markdown.contains("## 助手\n\n在"))
        assertEquals(2, document.messageCount)
        assertFalse(document.truncated)
    }

    @Test
    fun `blank title falls back to a placeholder`() {
        val document = render(listOf(node(UIMessage.user("x"))), title = "")
        assertTrue(document.markdown.contains("title: \"未命名会话\""))
        assertTrue(document.markdown.contains("# 未命名会话"))
    }

    @Test
    fun `reasoning is included or dropped by option`() {
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Reasoning("先想一想"), UIMessagePart.Text("答案")),
        )
        val withReasoning = render(listOf(node(message)))
        assertTrue(withReasoning.markdown.contains("> 先想一想"))
        val without = render(listOf(node(message)), HandoffRenderOptions(includeReasoning = false))
        assertFalse(without.markdown.contains("> 先想一想"))
        assertTrue(without.markdown.contains("答案"))
    }

    @Test
    fun `tool call renders name input and output`() {
        val tool = UIMessagePart.Tool(
            toolCallId = "call-1",
            toolName = "read_file",
            input = """{"path":"a.kt"}""",
            output = listOf(UIMessagePart.Text("文件内容")),
        )
        val document = render(listOf(node(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool)))))
        assertTrue(document.markdown.contains("**工具** `read_file`"))
        assertTrue(document.markdown.contains("""{"path":"a.kt"}"""))
        assertTrue(document.markdown.contains("文件内容"))
    }

    @Test
    fun `tool calls can be dropped by option`() {
        val tool = UIMessagePart.Tool(toolCallId = "call-1", toolName = "read_file", input = "{}")
        val document = render(
            listOf(node(UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool)))),
            HandoffRenderOptions(includeToolCalls = false),
        )
        assertFalse(document.markdown.contains("read_file"))
    }

    @Test
    fun `attachments are referenced instead of inlined`() {
        val message = UIMessage(
            role = MessageRole.USER,
            parts = listOf(UIMessagePart.Image(url = "file:///data/user/photo.png")),
        )
        val document = render(listOf(node(message)))
        assertTrue(document.markdown.contains("[图片] file:///data/user/photo.png"))
        assertFalse(document.markdown.contains("base64"))
    }

    @Test
    fun `notice parts stay out of the handoff`() {
        val message = UIMessage(
            role = MessageRole.USER,
            parts = listOf(UIMessagePart.Notice(title = "后台命令", text = "已完成"), UIMessagePart.Text("正文")),
        )
        val document = render(listOf(node(message)))
        assertFalse(document.markdown.contains("后台命令"))
        assertTrue(document.markdown.contains("正文"))
    }

    @Test
    fun `only the selected branch of a node is exported`() {
        val node = MessageNode(
            messages = listOf(UIMessage.assistant("旧回答"), UIMessage.assistant("新回答")),
            selectIndex = 1,
        )
        val document = render(listOf(node))
        assertTrue(document.markdown.contains("新回答"))
        assertFalse(document.markdown.contains("旧回答"))
        assertEquals(1, document.messageCount)
    }

    @Test
    fun `oversized output is truncated and marked`() {
        val big = "字".repeat(400)
        val nodes = listOf(node(UIMessage.user(big)), node(UIMessage.user(big)))
        val roomy = render(nodes, HandoffRenderOptions(maxBytes = 100_000))
        assertFalse(roomy.truncated)
        assertEquals(2, roomy.messageCount)

        // 预算刚好放不下第二条消息：只丢后一条，并且仍然标注截断
        val tight = render(nodes, HandoffRenderOptions(maxBytes = roomy.sizeBytes - 100))
        assertTrue(tight.truncated)
        assertEquals(1, tight.messageCount)
        assertTrue(tight.markdown.contains("交接文件在上一处截断"))
        // 前置元数据在任何情况下都要完整
        assertTrue(tight.markdown.startsWith("---\nhandoff: franhub\n"))
    }
}
