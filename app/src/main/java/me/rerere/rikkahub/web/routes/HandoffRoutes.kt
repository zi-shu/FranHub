package me.rerere.rikkahub.web.routes

import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.handoff.HandoffRenderOptions
import me.rerere.rikkahub.data.handoff.renderHandoffMarkdown
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.workspace.WorkspaceDirectoryNaming
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.WorkspaceDirectoryService
import me.rerere.rikkahub.web.BadRequestException
import me.rerere.rikkahub.web.NotFoundException
import me.rerere.rikkahub.web.dto.HandoffExportRequestDto
import me.rerere.rikkahub.web.dto.HandoffExportResultDto
import me.rerere.rikkahub.web.dto.HandoffImportRequestDto
import me.rerere.rikkahub.web.dto.HandoffImportResultDto
import me.rerere.rikkahub.data.workspace.WorkspaceManifest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.uuid.Uuid

private val handoffTimestampFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
private val handoffPathFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyMMdd-HHmm")

/**
 * 会话交接端点。
 *
 * 会话内容存在数据库里，不像 DSH 那样随时写进文件。所以这里提供一个显式动作：
 * 把会话渲染成 Markdown 写进工作区。写完之后它就是一个普通文件，跟着文件端点走。
 */
fun Route.handoffRoutes(
    chatService: ChatService,
    conversationRepo: ConversationRepository,
    workspaceRepository: WorkspaceRepository,
    settingsStore: SettingsStore,
    workspaceDirectoryService: WorkspaceDirectoryService,
) {
    // POST /api/conversations/{id}/handoff
    post("/conversations/{id}/handoff") {
        val conversationId = call.pathParameters["id"].toUuid()
        val request = call.receive<HandoffExportRequestDto>()
        // 合并内存中的活动会话与数据库，正在生成时也能拿到最新内容
        val conversation = chatService.getConversation(conversationId)
            ?: throw NotFoundException("Conversation not found: $conversationId")
        val settings = settingsStore.settingsFlow.value
        val assistant = settings.getAssistantOf(conversation)
        val workspaceId = request.workspaceId?.toUuidOrNull()
            ?: assistant.workspaceId
            ?: throw BadRequestException("Conversation is not bound to a workspace")
        val workspace = workspaceRepository.getById(workspaceId.toString())
            ?: throw NotFoundException("Workspace not found: $workspaceId")

        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        // 会话的工作目录是运行时解析出来的：库里存空时按「助手 / 文件夹」推导，
        // 所以老会话也能拿到一个真实目录，不会落到 /workspace 根上
        val workspaceCwd = runCatching {
            workspaceDirectoryService.resolveCwd(conversation, assistant)
        }.getOrNull()
        val document = renderHandoffMarkdown(
            title = conversation.title,
            nodes = conversation.messageNodes,
            conversationId = conversation.id.toString(),
            assistantName = assistant.name,
            workspaceId = workspace.id,
            workspaceCwd = workspaceCwd,
            createdAt = formatInstant(conversation.createAt, zone),
            updatedAt = formatInstant(conversation.updateAt, zone),
            exportedAt = formatInstant(now, zone),
            options = HandoffRenderOptions(
                includeReasoning = request.includeReasoning,
                includeToolCalls = request.includeToolCalls,
            ),
        )
        val path = request.path?.takeIf { it.isNotBlank() }
            ?: defaultHandoffPath(conversation.id, now, zone, workspaceCwd)
        val entry = workspaceRepository.writeText(workspace.id, path, document.markdown, overwrite = true)

        call.respond(
            HttpStatusCode.Created,
            HandoffExportResultDto(
                path = entry.path,
                workspaceId = workspace.id,
                bytes = document.sizeBytes.toLong(),
                sha256 = WorkspaceManifest.sha256(document.markdown.toByteArray(Charsets.UTF_8)),
                messageCount = document.messageCount,
                conversationId = conversation.id.toString(),
                workspaceCwd = workspaceCwd,
                truncated = document.truncated,
            )
        )
    }

    // POST /api/conversations/import
    post("/conversations/import") {
        val request = call.receive<HandoffImportRequestDto>()
        if (request.content.isBlank()) throw BadRequestException("content is required")
        val settings = settingsStore.settingsFlow.value
        val assistantId = request.assistantId?.let { parseUuid(it, "assistantId") }
            ?: settings.getCurrentAssistant().id
        val title = request.title?.takeIf { it.isNotBlank() } ?: "PC 交接"
        val workspaceId = request.workspaceId?.let { parseUuid(it, "workspaceId") }?.also { id ->
            workspaceRepository.getById(id.toString())
                ?: throw NotFoundException("Workspace not found: $id")
        }
        val workspaceCwd = request.workspaceCwd?.trim()?.takeIf { it.isNotEmpty() }?.also { cwd ->
            // 只接受 /workspace 下的子目录：根目录是历史散碎文件区，会话不该落在那里
            if (!cwd.startsWith("${WorkspaceDirectoryNaming.WORKSPACE_ROOT}/") || cwd.contains("..")) {
                throw BadRequestException("workspaceCwd 必须是 /workspace 下的子目录：$cwd")
            }
        }
        val conversation = Conversation(
            id = Uuid.random(),
            assistantId = assistantId,
            title = title,
            // 只导一条纯文本消息：工具调用与推理块跨模型无意义，原样搬过来只会带坏下一轮请求
            messageNodes = listOf(UIMessage.user(request.content).toMessageNode()),
            folderId = request.folderId?.let { parseUuid(it, "folderId") },
            workspaceCwd = workspaceCwd,
            // 指定工作区时固定到会话配置上；不指定就跟随助手
            config = workspaceId?.let { ConversationConfig(workspaceId = it) },
        )
        conversationRepo.insertConversation(conversation)
        call.respond(
            HttpStatusCode.Created,
            HandoffImportResultDto(
                conversationId = conversation.id.toString(),
                assistantId = conversation.assistantId.toString(),
                title = conversation.title,
                workspaceCwd = conversation.workspaceCwd,
                messageCount = conversation.messageNodes.size,
            )
        )
    }
}

private fun String.toUuidOrNull(): Uuid? =
    takeIf { it.isNotBlank() }?.let { runCatching { Uuid.parse(it) }.getOrNull() }

private fun parseUuid(value: String, name: String): Uuid =
    value.toUuidOrNull() ?: throw BadRequestException("Invalid $name: $value")

private fun formatInstant(instant: Instant, zone: ZoneId): String =
    handoffTimestampFormatter.format(instant.atZone(zone))

private fun defaultHandoffPath(
    conversationId: Uuid,
    now: Instant,
    zone: ZoneId,
    workspaceCwd: String?,
): String {
    val shortId = conversationId.toString().replace("-", "").take(8)
    val name = "franhub-$shortId-${handoffPathFormatter.format(now.atZone(zone))}.md"
    // 交接文件写进会话自己的工作目录，这样它随该目录一起被同步，不会留在工作区根上
    val relative = workspaceCwd?.let { WorkspaceDirectoryNaming.relativeToWorkspaceRoot(it) }.orEmpty()
    return if (relative.isEmpty()) ".handoff/$name" else "$relative/.handoff/$name"
}
