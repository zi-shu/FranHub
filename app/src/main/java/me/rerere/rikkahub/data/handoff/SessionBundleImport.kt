package me.rerere.rikkahub.data.handoff

import kotlinx.serialization.json.Json
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.repository.ConversationRepository
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.uuid.Uuid

enum class SessionImportMode {
    SKIP,
    REPLACE,
}

data class SessionImportCounts(
    val imported: Int = 0,
    val skipped: Int = 0,
    val replaced: Int = 0,
    val failed: List<String> = emptyList(),
)

/**
 * 会话 id 的稳定映射。
 *
 * 来源本身就是 UUID（手机导出的会话）时原样复用，这样手机 → 电脑 → 手机能更新同一条会话；
 * 其它来源（DSH 的会话 id）用 nameUUID 派生，重复导入永远落到同一个 id。
 */
fun sessionConversationId(sessionId: String): Uuid {
    val trimmed = sessionId.trim()
    runCatching { return Uuid.parse(trimmed) }
    val derived = UUID.nameUUIDFromBytes(trimmed.toByteArray(Charsets.UTF_8))
    return Uuid.parse(derived.toString())
}

/**
 * 把包内会话 JSON 还原成可入库的会话。
 *
 * 只重建用户与助手的文本消息；工作目录固定到会话文件夹本身，不带到某个会话子目录，
 * 因为同步单位就是 `<助手>/<会话文件夹>` 这一层。
 */
fun buildImportedConversation(
    document: SessionBundleDocument,
    folder: Folder,
    workspaceId: Uuid,
    relativePath: String,
): Conversation? {
    val nodes = document.messages.mapNotNull { message ->
        val text = message.text.trim()
        if (text.isEmpty()) return@mapNotNull null
        when (message.role) {
            "user" -> UIMessage.user(text).toMessageNode()
            "assistant" -> UIMessage.assistant(text).toMessageNode()
            else -> null
        }
    }
    if (nodes.isEmpty()) return null

    val createdAt = parseBundleTime(document.createdAt) ?: Instant.now()
    val updatedAt = parseBundleTime(document.updatedAt) ?: createdAt
    return Conversation(
        id = sessionConversationId(document.sessionId),
        assistantId = folder.assistantId,
        title = document.title.ifBlank { "导入的会话" },
        messageNodes = nodes,
        createAt = createdAt,
        updateAt = updatedAt,
        // 会话文件夹本身，不是某个会话子目录
        workspaceCwd = "/workspace/$relativePath",
        folderId = folder.id,
        config = ConversationConfig(workspaceId = workspaceId),
    )
}

/** 逐个导入 sessions 目录下的 JSON；单条失败不影响其余文件。 */
suspend fun importSessionFiles(
    files: List<File>,
    folder: Folder,
    workspaceId: Uuid,
    relativePath: String,
    conversationRepo: ConversationRepository,
    mode: SessionImportMode,
): SessionImportCounts {
    val json = Json { ignoreUnknownKeys = true }
    var imported = 0
    var skipped = 0
    var replaced = 0
    val failed = mutableListOf<String>()

    for (file in files.sortedBy { it.name }) {
        try {
            val document = json.decodeFromString(
                SessionBundleDocument.serializer(),
                file.readText(Charsets.UTF_8),
            )
            if (!document.format.startsWith("franhub.session.")) {
                failed += "${file.name}: 未知格式 ${document.format}"
                continue
            }
            val conversation = buildImportedConversation(
                document = document,
                folder = folder,
                workspaceId = workspaceId,
                relativePath = relativePath,
            )
            if (conversation == null) {
                skipped++
                continue
            }
            val existing = conversationRepo.getConversationById(conversation.id)
            when {
                existing == null -> {
                    conversationRepo.insertConversation(conversation)
                    imported++
                }

                mode == SessionImportMode.REPLACE -> {
                    conversationRepo.updateConversation(conversation)
                    replaced++
                }

                else -> skipped++
            }
        } catch (error: Exception) {
            failed += "${file.name}: ${error.message ?: "import failed"}"
        }
    }

    return SessionImportCounts(
        imported = imported,
        skipped = skipped,
        replaced = replaced,
        failed = failed,
    )
}

private fun parseBundleTime(value: String): Instant? =
    runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()
