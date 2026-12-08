package me.rerere.rikkahub.data.handoff

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 包内会话 JSON 的格式标识。客户端按它判断要不要导入。 */
const val SESSION_BUNDLE_FORMAT = "franhub.session.v1"

@Serializable
data class SessionBundleMessage(
    val role: String,
    val text: String,
)

/** 没有进 JSON 的内容计数，给接收方提示缺失了什么。 */
@Serializable
data class SessionBundleOmitted(
    @SerialName("tool_calls") val toolCalls: Int = 0,
    val reasoning: Int = 0,
    val attachments: Int = 0,
    val other: Int = 0,
)

@Serializable
data class SessionBundleDocument(
    val format: String = SESSION_BUNDLE_FORMAT,
    val source: String = "franhub",
    @SerialName("session_id") val sessionId: String,
    val title: String,
    @SerialName("workspace_cwd") val workspaceCwd: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("exported_at") val exportedAt: String,
    val messages: List<SessionBundleMessage>,
    val omitted: SessionBundleOmitted = SessionBundleOmitted(),
)

private val bundleTimeFormat: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

/**
 * 把一段会话转成可重建的结构化数据。
 *
 * 只保留用户与助手的文本：工具调用、推理块、附件跨模型或需要附件合并，第一版不搬，
 * 只计数。系统消息是来源环境的提示词，也不带过去。
 */
fun buildSessionBundleDocument(
    conversation: Conversation,
    workspaceCwd: String?,
    exportedAt: Instant,
    zone: ZoneId,
): SessionBundleDocument {
    val selected = conversation.messageNodes.mapNotNull { node -> node.messages.getOrNull(node.selectIndex) }
    val messages = ArrayList<SessionBundleMessage>(selected.size)
    var toolCalls = 0
    var reasoning = 0
    var attachments = 0
    var other = 0

    selected.forEach { message ->
        message.parts.forEach { part ->
            when (part) {
                is UIMessagePart.Text -> Unit
                is UIMessagePart.Reasoning -> reasoning++
                is UIMessagePart.ToolCall, is UIMessagePart.ToolResult, is UIMessagePart.Tool -> toolCalls++
                is UIMessagePart.Image, is UIMessagePart.Video,
                is UIMessagePart.Audio, is UIMessagePart.Document -> attachments++
                else -> other++
            }
        }
        if (message.role != MessageRole.USER && message.role != MessageRole.ASSISTANT) {
            if (message.toText().isNotBlank()) other++
            return@forEach
        }
        val text = message.toText().trim()
        if (text.isNotEmpty()) {
            messages += SessionBundleMessage(role = message.role.name.lowercase(), text = text)
        }
    }

    return SessionBundleDocument(
        sessionId = conversation.id.toString(),
        title = conversation.title.ifBlank { "未命名会话" },
        workspaceCwd = workspaceCwd,
        createdAt = bundleTimeFormat.format(conversation.createAt.atZone(zone)),
        updatedAt = bundleTimeFormat.format(conversation.updateAt.atZone(zone)),
        exportedAt = bundleTimeFormat.format(exportedAt.atZone(zone)),
        messages = messages,
        omitted = SessionBundleOmitted(
            toolCalls = toolCalls,
            reasoning = reasoning,
            attachments = attachments,
            other = other,
        ),
    )
}
