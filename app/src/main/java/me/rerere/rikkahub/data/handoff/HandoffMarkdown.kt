package me.rerere.rikkahub.data.handoff

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.MessageNode

/** 交接文件的渲染选项。 */
data class HandoffRenderOptions(
    val includeReasoning: Boolean = true,
    val includeToolCalls: Boolean = true,
    /** 输出上限，按 UTF-8 字节计。取值要留出余量，写到工作区时另有 2 MB 硬上限。 */
    val maxBytes: Int = DEFAULT_MAX_BYTES,
) {
    companion object {
        const val DEFAULT_MAX_BYTES: Int = 1_800_000
    }
}

data class HandoffDocument(
    val markdown: String,
    val messageCount: Int,
    val truncated: Boolean,
    val sizeBytes: Int,
)

/**
 * 把一段会话渲染成交接用的 Markdown。
 *
 * 只导当前选中的分支（`selectIndex`），不导分叉的其它候选。附件不内联 base64：
 * 交接文件要进工作区参与同步，内联图片会让文件涨到几十 MB。附件只留一行引用。
 *
 * 输入只有标题、消息节点与几个字符串，不碰 Android API，因此可在 JVM 单测里直接验证。
 */
fun renderHandoffMarkdown(
    title: String,
    nodes: List<MessageNode>,
    conversationId: String,
    assistantName: String,
    workspaceId: String?,
    workspaceCwd: String?,
    createdAt: String,
    updatedAt: String,
    exportedAt: String,
    options: HandoffRenderOptions = HandoffRenderOptions(),
): HandoffDocument {
    val buffer = BoundedBuffer(options.maxBytes)
    val selected = nodes.mapNotNull { node -> node.messages.getOrNull(node.selectIndex) }

    // 头部与截断说明不占预算：它们体积固定，丢了反而让文件读不出来
    buffer.appendFixed(frontMatter(
        title = title,
        conversationId = conversationId,
        assistantName = assistantName,
        workspaceId = workspaceId,
        workspaceCwd = workspaceCwd,
        createdAt = createdAt,
        updatedAt = updatedAt,
        exportedAt = exportedAt,
        messageCount = selected.size,
    ))
    buffer.appendFixed("# ${displayTitle(title)}\n\n")

    var written = 0
    for (message in selected) {
        if (buffer.truncated) break
        val mark = buffer.mark()
        buffer.append("## ${roleHeading(message.role)}\n\n")
        for (part in message.parts) {
            if (buffer.truncated) break
            renderPart(buffer, part, options)
        }
        if (buffer.truncated) {
            // 一条消息要么写完整，要么整条撤掉，不留只有标题没有正文的空块
            buffer.restore(mark)
            break
        }
        buffer.append("\n")
        written++
    }

    if (buffer.truncated) {
        buffer.appendFixed("> 输出超过 ${options.maxBytes} 字节上限，交接文件在上一处截断。\n")
    }

    return HandoffDocument(
        markdown = buffer.finish(),
        messageCount = written,
        truncated = buffer.truncated,
        sizeBytes = buffer.sizeBytes,
    )
}

@Suppress("DEPRECATION")
private fun renderPart(buffer: BoundedBuffer, part: UIMessagePart, options: HandoffRenderOptions) {
    when (part) {
        is UIMessagePart.Text -> {
            if (part.text.isNotBlank()) {
                buffer.append("${part.text.trimEnd()}\n\n")
            }
        }

        is UIMessagePart.Reasoning -> {
            if (!options.includeReasoning) return
            val lines = part.reasoning.lines().filter { it.isNotBlank() }
            if (lines.isEmpty()) return
            buffer.append("> 推理\n>\n")
            lines.forEach { line -> buffer.append("> $line\n") }
            buffer.append("\n")
        }

        is UIMessagePart.Tool -> {
            if (!options.includeToolCalls) return
            buffer.append("**工具** `${part.toolName}`\n\n")
            buffer.append("输入：\n\n```json\n${part.input.trim()}\n```\n\n")
            val output = renderToolOutput(part.output)
            if (output.isNotBlank()) {
                buffer.append("输出：\n\n```text\n${output.trimEnd()}\n```\n\n")
            }
        }

        is UIMessagePart.ServerTool -> {
            if (!options.includeToolCalls) return
            buffer.append("**服务端工具** `${part.toolName}`\n\n")
            val input = part.input?.toString()?.takeIf { it.isNotBlank() && it != "null" }
            if (input != null) {
                buffer.append("输入：\n\n```json\n$input\n```\n\n")
            }
            val output = part.output?.toString()?.takeIf { it.isNotBlank() && it != "null" }
            if (output != null) {
                buffer.append("输出：\n\n```json\n$output\n```\n\n")
            }
        }

        is UIMessagePart.Image -> buffer.append("[图片] ${part.url}\n\n")
        is UIMessagePart.Video -> buffer.append("[视频] ${part.url}\n\n")
        is UIMessagePart.Audio -> buffer.append("[音频] ${part.url}\n\n")
        is UIMessagePart.Document -> buffer.append("[文档] ${part.fileName} ${part.url}\n\n")

        // 运行时通知只给界面看，不进交接内容。
        is UIMessagePart.Notice -> Unit

        is UIMessagePart.ToolCall -> {
            if (!options.includeToolCalls) return
            buffer.append("**工具** `${part.toolName}`\n\n")
            buffer.append("输入：\n\n```json\n${part.arguments.trim()}\n```\n\n")
        }

        is UIMessagePart.ToolResult -> {
            if (!options.includeToolCalls) return
            buffer.append("**工具结果** `${part.toolName}`\n\n")
            buffer.append("```json\n${part.content.toString()}\n```\n\n")
        }

        is UIMessagePart.Search -> Unit
    }
}

private fun renderToolOutput(parts: List<UIMessagePart>): String = buildString {
    parts.forEach { part ->
        when (part) {
            is UIMessagePart.Text -> append(part.text).append('\n')
            is UIMessagePart.Reasoning -> append("> ").append(part.reasoning).append('\n')
            is UIMessagePart.Image -> append("[图片] ").append(part.url).append('\n')
            is UIMessagePart.Document -> append("[文档] ").append(part.fileName).append(' ').append(part.url).append('\n')
            is UIMessagePart.Video -> append("[视频] ").append(part.url).append('\n')
            is UIMessagePart.Audio -> append("[音频] ").append(part.url).append('\n')
            else -> Unit
        }
    }
}

private fun frontMatter(
    title: String,
    conversationId: String,
    assistantName: String,
    workspaceId: String?,
    workspaceCwd: String?,
    createdAt: String,
    updatedAt: String,
    exportedAt: String,
    messageCount: Int,
): String = buildString {
    append("---\n")
    append("handoff: franhub\n")
    append("conversation_id: ${yamlString(conversationId)}\n")
    append("title: ${yamlString(displayTitle(title))}\n")
    append("assistant: ${yamlString(assistantName)}\n")
    append("workspace_id: ${yamlString(workspaceId)}\n")
    append("workspace_cwd: ${yamlString(workspaceCwd)}\n")
    append("created_at: ${yamlString(createdAt)}\n")
    append("updated_at: ${yamlString(updatedAt)}\n")
    append("exported_at: ${yamlString(exportedAt)}\n")
    append("message_count: $messageCount\n")
    append("---\n\n")
}

private fun roleHeading(role: MessageRole): String = when (role) {
    MessageRole.USER -> "用户"
    MessageRole.ASSISTANT -> "助手"
    MessageRole.SYSTEM -> "系统"
    MessageRole.TOOL -> "工具"
}

private fun displayTitle(title: String): String = title.ifBlank { "未命名会话" }

/** YAML 双引号字符串。标题里出现冒号、井号时也要能原样读回。 */
private fun yamlString(value: String?): String {
    if (value == null) return "\"\""
    val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
    return "\"$escaped\""
}

/**
 * 带字节预算的字符串缓冲。
 *
 * 每次只追加完整片段：片段放不下就停下并置 [truncated]，不会写出半句话。
 * [appendFixed] 不参与预算，用于体积固定且必须完整的那几行。
 */
private class BoundedBuffer(private val limit: Int) {
    private val builder = StringBuilder()

    /** 回滚点：同时记字符数与字节数，恢复后两者一致。 */
    data class Mark(val length: Int, val bytes: Int)

    var truncated: Boolean = false
        private set

    var sizeBytes: Int = 0
        private set

    fun mark(): Mark = Mark(builder.length, sizeBytes)

    fun restore(mark: Mark) {
        builder.setLength(mark.length)
        sizeBytes = mark.bytes
    }

    fun appendFixed(text: String) {
        if (text.isEmpty()) return
        builder.append(text)
        sizeBytes += text.toByteArray(Charsets.UTF_8).size
    }

    fun append(text: String) {
        if (truncated || text.isEmpty()) return
        val size = text.toByteArray(Charsets.UTF_8).size
        if (sizeBytes + size > limit) {
            truncated = true
            return
        }
        builder.append(text)
        sizeBytes += size
    }

    fun finish(): String = builder.toString()
}
