package me.rerere.rikkahub.web.routes

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.handoff.HandoffRenderOptions
import me.rerere.rikkahub.data.handoff.SessionBundleDocument
import me.rerere.rikkahub.data.handoff.SessionImportMode
import me.rerere.rikkahub.data.handoff.buildSessionBundleDocument
import me.rerere.rikkahub.data.handoff.importSessionFiles
import me.rerere.rikkahub.data.handoff.renderHandoffMarkdown
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.workspace.WorkspaceDirectoryNaming
import me.rerere.rikkahub.data.workspace.WorkspaceManifest
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.WorkspaceDirectoryService
import me.rerere.rikkahub.web.BadRequestException
import me.rerere.rikkahub.web.NotFoundException
import me.rerere.rikkahub.web.dto.BundleExportRequestDto
import me.rerere.rikkahub.web.dto.BundleFileDto
import me.rerere.rikkahub.web.dto.BundleImportResultDto
import me.rerere.rikkahub.web.dto.BundleManifestDto
import me.rerere.rikkahub.web.dto.BundleSessionDto
import me.rerere.rikkahub.web.dto.ErrorResponse
import me.rerere.rikkahub.web.dto.FolderListDto
import me.rerere.rikkahub.web.dto.FolderSyncDto
import me.rerere.workspace.TarArchive
import me.rerere.workspace.WorkspaceManager
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.Deflater
import kotlin.uuid.Uuid

private const val BUNDLE_FORMAT = "franhub.bundle.v1"
/** 单个包的默认上限：超过就要求客户端显式 allowLarge，防止误导出整个工作区。 */
private const val MAX_BUNDLE_FILES = 20_000
private const val MAX_BUNDLE_BYTES = 4L * 1024 * 1024 * 1024
private const val MAX_IMPORT_BYTES = MAX_BUNDLE_BYTES
/** 解压后的总量上限，防止压缩炸弹把手机写满。 */
private const val MAX_EXTRACTED_BYTES = 8L * 1024 * 1024 * 1024
private val bundleJson = Json {
    prettyPrint = true
    encodeDefaults = true
}
private val bundleFileStamp: DateTimeFormatter = DateTimeFormatter.ofPattern("yyMMdd-HHmm")
private val bundleTimeFormat: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

private data class BundleFile(
    val path: String,
    val file: File,
    val size: Long,
    val mtime: Long,
)

private data class BundleSession(
    val id: String,
    val title: String,
    val markdown: ByteArray,
    val json: ByteArray,
    val updatedAt: Instant,
)

/** 同步单位：`<助手>/<会话文件夹>`。folderId 与 path 至少给一个。 */
private data class SyncScope(
    val folderId: Uuid?,
    val relativePath: String,
)

/**
 * 整包端点，前缀 `/api/workspaces/{id}/bundle`。
 *
 * 同步单位是「会话文件夹」，不是 `/api/workspaces` 返回的 rootfs 工作区：
 * - 文件夹：`/workspace/<助手>/<会话文件夹>`，对应 DSH 的一个项目文件夹；
 * - 组内每个会话可以在其下有独立目录，同步时一并带上。
 *
 * 包内 `files/` 是该文件夹的文件，`sessions/` 是只属于该文件夹的会话。
 * 「DSH 同步模式」关闭时导出与导入返回 403。
 */
fun Route.bundleRoutes(
    workspaceRepository: WorkspaceRepository,
    workspaceManager: WorkspaceManager,
    chatService: ChatService,
    conversationRepo: ConversationRepository,
    folderRepository: FolderRepository,
    settingsStore: SettingsStore,
    workspaceDirectoryService: WorkspaceDirectoryService,
) {
    route("/workspaces") {
        // GET /api/workspaces/{id}/folders
        get("{id}/folders") {
            val workspace = requireWorkspace(workspaceRepository, call.pathParameters["id"])
            if (!workspace.capabilities().localFiles) {
                throw BadRequestException("Only local workspaces support folder listing")
            }
            val settings = settingsStore.settingsFlow.value
            val rootDir = workspaceManager.filesDir(workspace.root)
            val folders = ArrayList<FolderSyncDto>()
            for (assistant in settings.assistants) {
                val list = folderRepository.getFoldersOfAssistant(assistant.id).first()
                for (folder in list) {
                    val path = WorkspaceDirectoryNaming.relativeCwd(
                        assistantName = assistant.name,
                        assistantId = assistant.id.toString(),
                        folderName = folder.name,
                        folderId = folder.id.toString(),
                        folderDirectoryVersion = folder.directoryVersion,
                    )
                    folders += FolderSyncDto(
                        id = folder.id.toString(),
                        name = folder.name,
                        assistantId = assistant.id.toString(),
                        assistantName = assistant.name,
                        path = path,
                        conversationCount = conversationRepo.countConversationsInFolder(folder.id),
                        exists = File(rootDir, path).isDirectory,
                    )
                }
            }
            call.respond(FolderListDto(folders.sortedBy { it.path }))
        }

        // POST /api/workspaces/{id}/bundle/export
        post("{id}/bundle/export") {
            val settings = settingsStore.settingsFlow.value
            if (!settings.webServerDshSyncMode) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("DSH sync mode is disabled", HttpStatusCode.Forbidden.value),
                )
                return@post
            }

            val workspace = requireWorkspace(workspaceRepository, call.pathParameters["id"])
            if (!workspace.capabilities().localFiles) {
                throw BadRequestException("Only local workspaces support bundle export")
            }

            // 解析失败必须报错。之前退回默认值，一个写坏的 JSON 就会导出整个工作区。
            val request = try {
                call.receive<BundleExportRequestDto>()
            } catch (error: Exception) {
                throw BadRequestException(
                    "Invalid bundle export request: ${error.message ?: "parse error"}",
                )
            }
            val scope = resolveScope(request.folderId, request.path, settings, folderRepository)
            val rootDir = workspaceManager.filesDir(workspace.root).canonicalFile
            val baseDir = resolveExportBaseDir(
                rootDir = rootDir,
                relativePath = scope.relativePath,
                folderScoped = scope.folderId != null,
            )

            val excludes = WorkspaceManifest.parseExcludes(request.exclude?.joinToString(","))
            // 目录不存在时 baseDir 不是目录：folderId 来源按空文件集继续，只搬会话。
            val files = if (!request.includeFiles || !baseDir.isDirectory) {
                emptyList()
            } else {
                collectFiles(baseDir, request.files, excludes)
            }
            val totalBytes = files.sumOf { it.size }
            if (!request.allowLarge &&
                (files.size > MAX_BUNDLE_FILES || totalBytes > MAX_BUNDLE_BYTES)
            ) {
                call.respond(
                    HttpStatusCode.PayloadTooLarge,
                    ErrorResponse(
                        "Bundle too large: ${files.size} files, $totalBytes bytes. " +
                            "Pass files or allowLarge=true.",
                        HttpStatusCode.PayloadTooLarge.value,
                    ),
                )
                return@post
            }
            val sessions = if (!request.includeSessions) {
                emptyList()
            } else {
                collectSessions(
                    scope = scope,
                    chatService = chatService,
                    conversationRepo = conversationRepo,
                    settingsStore = settingsStore,
                    workspaceDirectoryService = workspaceDirectoryService,
                    includeReasoning = request.includeReasoning,
                    includeToolCalls = request.includeToolCalls,
                )
            }

            val now = Instant.now()
            val zone = ZoneId.systemDefault()
            val manifest = BundleManifestDto(
                format = BUNDLE_FORMAT,
                workspaceId = workspace.id,
                workspaceName = workspace.name,
                path = scope.relativePath,
                exportedAt = bundleTimeFormat.format(now.atZone(zone)),
                files = files.map { BundleFileDto(it.path, it.size, it.mtime) },
                sessions = sessions.map {
                    BundleSessionDto(
                        id = it.id,
                        title = it.title,
                        markdownPath = "sessions/${it.id}.md",
                        jsonPath = "sessions/${it.id}.json",
                        bytes = (it.markdown.size + it.json.size).toLong(),
                    )
                },
            )
            val manifestBytes = bundleJson.encodeToString(BundleManifestDto.serializer(), manifest)
                .toByteArray(Charsets.UTF_8)

            val fileName = "franhub-bundle-${bundleFileStamp.format(now.atZone(zone))}.tar.gz"
            call.response.header(
                HttpHeaders.ContentDisposition,
                "attachment; filename=\"$fileName\"",
            )
            call.response.header("X-Bundle-Files", files.size.toString())
            call.response.header("X-Bundle-Sessions", sessions.size.toString())
            call.response.header("X-Bundle-Bytes", totalBytes.toString())
            call.respondOutputStream(ContentType("application", "gzip")) {
                val gzip = object : GZIPOutputStream(this, 64 * 1024) {
                    init {
                        // 图片与视频本来就压不动，level 1 省 CPU；文本仍有足够压缩比
                        def.setLevel(Deflater.BEST_SPEED)
                    }
                }
                try {
                    val writer = TarArchive.TarWriter(gzip)
                    writer.bytes("manifest.json", manifestBytes)
                    sessions.forEach { session ->
                        writer.bytes("sessions/${session.id}.md", session.markdown)
                        writer.bytes("sessions/${session.id}.json", session.json)
                    }
                    files.forEach { entry ->
                        writer.file("files/${entry.path}", entry.file, mtime = entry.mtime)
                    }
                    writer.finish()
                } finally {
                    runCatching { gzip.finish() }
                }
            }
        }

        // PUT /api/workspaces/{id}/bundle/import?folderId=&mode=skip|replace
        put("{id}/bundle/import") {
            val settings = settingsStore.settingsFlow.value
            if (!settings.webServerDshSyncMode) {
                call.respond(
                    HttpStatusCode.Forbidden,
                    ErrorResponse("DSH sync mode is disabled", HttpStatusCode.Forbidden.value),
                )
                return@put
            }

            val workspace = requireWorkspace(workspaceRepository, call.pathParameters["id"])
            if (!workspace.capabilities().localFiles) {
                throw BadRequestException("Only local workspaces support bundle import")
            }

            val folderId = call.request.queryParameters["folderId"]?.trim().orEmpty()
            if (folderId.isEmpty()) throw BadRequestException("folderId is required")
            val folder = folderRepository.getFolderById(parseUuid(folderId, "folderId"))
                ?: throw NotFoundException("Folder not found: $folderId")
            val assistant = settings.assistants.firstOrNull { it.id == folder.assistantId }
                ?: throw NotFoundException("Assistant not found for folder: $folderId")
            val relativePath = WorkspaceDirectoryNaming.relativeCwd(
                assistantName = assistant.name,
                assistantId = assistant.id.toString(),
                folderName = folder.name,
                folderId = folder.id.toString(),
                folderDirectoryVersion = folder.directoryVersion,
            )
            val mode = when (call.request.queryParameters["mode"]?.trim()?.lowercase()) {
                null, "", "skip" -> SessionImportMode.SKIP
                "replace" -> SessionImportMode.REPLACE
                else -> throw BadRequestException("mode must be skip or replace")
            }

            val declaredBytes = call.request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            if (declaredBytes != null && declaredBytes > MAX_IMPORT_BYTES) {
                call.respond(
                    HttpStatusCode.PayloadTooLarge,
                    ErrorResponse(
                        "Bundle too large: $declaredBytes bytes",
                        HttpStatusCode.PayloadTooLarge.value,
                    ),
                )
                return@put
            }

            val rootDir = workspaceManager.filesDir(workspace.root).canonicalFile
            val targetDir = resolveInside(rootDir, relativePath)
            if (!targetDir.isDirectory && !targetDir.mkdirs()) {
                throw IOException("Cannot create folder: ${targetDir.absolutePath}")
            }
            val stagingParent = requireNotNull(rootDir.parentFile) {
                "Workspace root has no parent directory: ${rootDir.absolutePath}"
            }
            val staging = Files.createTempDirectory(stagingParent.toPath(), ".dsh-import-").toFile()
            try {
                val limited = LimitedInputStream(call.receiveChannel().toInputStream(), MAX_IMPORT_BYTES)
                try {
                    GZIPInputStream(limited).use { gzip ->
                        TarArchive.extract(
                            input = LimitedInputStream(gzip, MAX_EXTRACTED_BYTES),
                            targetDir = staging,
                            filter = { relative ->
                                relative.startsWith("files/") || relative.startsWith("sessions/")
                            },
                        )
                    }
                } catch (error: IOException) {
                    throw BadRequestException("Invalid or truncated bundle: ${error.message}")
                }

                val (moved, moveFailures) = moveStagedFiles(File(staging, "files"), targetDir)
                val sessionFiles = File(staging, "sessions")
                    .listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".json") }
                    .orEmpty()
                val counts = importSessionFiles(
                    files = sessionFiles,
                    folder = folder,
                    assistantName = assistant.name,
                    workspaceId = parseUuid(workspace.id, "workspaceId"),
                    conversationRepo = conversationRepo,
                    mode = mode,
                )
                invalidateManifestCache(workspace.id)

                call.respond(
                    BundleImportResultDto(
                        folderId = folder.id.toString(),
                        path = relativePath,
                        files = moved,
                        bytes = limited.totalBytes,
                        sessionsImported = counts.imported,
                        sessionsSkipped = counts.skipped,
                        sessionsReplaced = counts.replaced,
                        failed = moveFailures + counts.failed,
                    ),
                )
            } finally {
                runCatching { staging.deleteRecursively() }
            }
        }
    }
}

/** 从 folderId 或 path 解析同步单位。path 必须至少两级，rootfs 根不允许。 */
private suspend fun resolveScope(
    folderId: String?,
    explicitPath: String?,
    settings: me.rerere.rikkahub.data.datastore.Settings,
    folderRepository: FolderRepository,
): SyncScope {
    if (!folderId.isNullOrBlank()) {
        val id = parseUuid(folderId, "folderId")
        val folder = folderRepository.getFolderById(id)
            ?: throw NotFoundException("Folder not found: $folderId")
        val assistant = settings.assistants.firstOrNull { it.id == folder.assistantId }
            ?: throw NotFoundException("Assistant not found for folder: $folderId")
        return SyncScope(
            folderId = folder.id,
            relativePath = WorkspaceDirectoryNaming.relativeCwd(
                assistantName = assistant.name,
                assistantId = assistant.id.toString(),
                folderName = folder.name,
                folderId = folder.id.toString(),
                folderDirectoryVersion = folder.directoryVersion,
            ),
        )
    }

    val relative = normalizeRelative(explicitPath)
    if (relative.isEmpty()) {
        throw BadRequestException("必须指定会话文件夹（folderId 或 path）")
    }
    if (relative.split('/').size < 2) {
        throw BadRequestException("path 必须形如 <助手>/<会话文件夹>")
    }
    return SyncScope(folderId = null, relativePath = relative)
}

/**
 * 解析导出用的文件夹目录。
 *
 * 按会话文件夹（folderId）导出时允许目录还不存在，此时按空文件集继续，包只带会话。
 * 按 path 导出时仍要求目录存在，避免拿着失效路径的旧调用方静默拿到空包。
 */
internal fun resolveExportBaseDir(rootDir: File, relativePath: String, folderScoped: Boolean): File {
    val dir = resolveInside(rootDir, relativePath)
    if (!dir.isDirectory && !folderScoped) {
        throw NotFoundException("会话文件夹还没有文件：$relativePath")
    }
    return dir
}

/**
 * 取要放进包里的文件。
 *
 * files 为空时导出整个会话文件夹（跳过排除目录）；给了文件清单时逐个校验，缺的跳过，
 * 因为客户端可能拿着上一轮清单来取，文件已经被人删掉。
 */
private fun collectFiles(
    baseDir: File,
    requested: List<String>?,
    excludes: Set<String>,
): List<BundleFile> {
    if (requested.isNullOrEmpty()) {
        return WorkspaceManifest.walk(baseDir, excludes, hash = false)
            .asSequence()
            .filter { !it.isDir }
            .map { entry ->
                val file = File(baseDir, entry.path)
                BundleFile(
                    path = entry.path,
                    file = file,
                    size = entry.sizeBytes,
                    mtime = entry.mtime,
                )
            }
            .toList()
    }

    return requested.mapNotNull { raw ->
        val relative = normalizeRelative(raw)
        if (relative.isEmpty()) return@mapNotNull null
        val file = runCatching { resolveInside(baseDir, relative) }.getOrNull() ?: return@mapNotNull null
        if (!file.isFile) return@mapNotNull null
        BundleFile(
            path = relative,
            file = file,
            size = file.length(),
            mtime = file.lastModified(),
        )
    }.distinctBy { it.path }
}

/** 收集属于该会话文件夹的会话，按更新时间倒序。 */
private suspend fun collectSessions(
    scope: SyncScope,
    chatService: ChatService,
    conversationRepo: ConversationRepository,
    settingsStore: SettingsStore,
    workspaceDirectoryService: WorkspaceDirectoryService,
    includeReasoning: Boolean,
    includeToolCalls: Boolean,
): List<BundleSession> {
    val settings = settingsStore.settingsFlow.value
    val zone = ZoneId.systemDefault()
    val now = Instant.now()
    val result = ArrayList<Pair<Conversation, BundleSession>>()
    val cwdRoot = "/workspace/${scope.relativePath}"

    for (id in conversationRepo.getAllConversationIds()) {
        val uuid = runCatching { Uuid.parse(id) }.getOrNull() ?: continue
        val conversation = chatService.getConversation(uuid) ?: continue
        if (!belongsToScope(conversation, scope, cwdRoot)) continue
        val assistant = settings.getAssistantOf(conversation)
        val cwd = runCatching {
            workspaceDirectoryService.resolveCwd(conversation, assistant)
        }.getOrNull()
        val markdown = renderHandoffMarkdown(
            title = conversation.title,
            nodes = conversation.messageNodes,
            conversationId = conversation.id.toString(),
            assistantName = assistant.name,
            workspaceId = null,
            workspaceCwd = cwd,
            createdAt = bundleTimeFormat.format(conversation.createAt.atZone(zone)),
            updatedAt = bundleTimeFormat.format(conversation.updateAt.atZone(zone)),
            exportedAt = bundleTimeFormat.format(now.atZone(zone)),
            options = HandoffRenderOptions(
                includeReasoning = includeReasoning,
                includeToolCalls = includeToolCalls,
            ),
        )
        val document = buildSessionBundleDocument(
            conversation = conversation,
            workspaceCwd = cwd,
            exportedAt = now,
            zone = zone,
        )
        val json = bundleJson.encodeToString(SessionBundleDocument.serializer(), document)
        result += conversation to BundleSession(
            id = conversation.id.toString(),
            title = conversation.title.ifBlank { "未命名会话" },
            markdown = markdown.markdown.toByteArray(Charsets.UTF_8),
            json = json.toByteArray(Charsets.UTF_8),
            updatedAt = conversation.updateAt,
        )
    }

    return result.sortedByDescending { it.first.updateAt }.map { it.second }
}

private fun belongsToScope(conversation: Conversation, scope: SyncScope, cwdRoot: String): Boolean {
    if (scope.folderId != null && conversation.folderId == scope.folderId) return true
    val cwd = conversation.workspaceCwd?.trim()?.trimEnd('/') ?: return false
    return cwd == cwdRoot || cwd.startsWith("$cwdRoot/")
}

/** 把暂存目录里的文件搬到会话文件夹；软链接跳过并记录，避免把工作区链到外部。 */
private fun moveStagedFiles(source: File, target: File): Pair<Int, List<String>> {
    if (!source.isDirectory) return 0 to emptyList()
    var moved = 0
    val failed = mutableListOf<String>()
    Files.walkFileTree(
        source.toPath(),
        object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val relative = source.toPath().relativize(file)
                return try {
                    if (Files.isSymbolicLink(file)) {
                        failed += "$relative: symlink skipped"
                        FileVisitResult.CONTINUE
                    } else {
                        val destination = target.toPath().resolve(relative)
                        destination.parent?.toFile()?.mkdirs()
                        Files.move(file, destination, StandardCopyOption.REPLACE_EXISTING)
                        moved++
                        FileVisitResult.CONTINUE
                    }
                } catch (error: Exception) {
                    failed += "$relative: ${error.message}"
                    FileVisitResult.CONTINUE
                }
            }

            override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                failed += "${source.toPath().relativize(file)}: ${exc.message}"
                return FileVisitResult.CONTINUE
            }
        },
    )
    return moved to failed
}

/** 统计请求体字节数，超过上限立即中断。Content-Length 缺失时靠它兜底。 */
private class LimitedInputStream(
    private val delegate: InputStream,
    private val limit: Long,
) : InputStream() {
    var totalBytes: Long = 0
        private set

    override fun read(): Int {
        val value = delegate.read()
        if (value >= 0) count(1)
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = delegate.read(buffer, offset, length)
        if (read > 0) count(read.toLong())
        return read
    }

    private fun count(bytes: Long) {
        totalBytes += bytes
        if (totalBytes > limit) {
            throw IOException("Bundle exceeds the import limit: $limit bytes")
        }
    }
}

/** 统一成 `/` 分隔、无首尾斜杠；含 `..` 或 NUL 直接拒绝。 */
private fun normalizeRelative(raw: String?): String {
    val path = raw.orEmpty().trim().replace('\\', '/').trim('/')
    if (path.contains('\u0000')) throw BadRequestException("Invalid path")
    if (path.split('/').any { it == ".." }) throw BadRequestException("Invalid path: $raw")
    return path
}

private fun resolveInside(root: File, relative: String): File {
    val target = if (relative.isEmpty()) root else File(root, relative).canonicalFile
    if (target != root && !target.path.startsWith(root.path + File.separator)) {
        throw BadRequestException("Path escapes the workspace: $relative")
    }
    return target
}

private suspend fun requireWorkspace(
    workspaceRepository: WorkspaceRepository,
    id: String?,
): WorkspaceEntity {
    val raw = id?.trim().orEmpty()
    if (raw.isEmpty()) throw BadRequestException("Missing workspace id")
    return workspaceRepository.getById(raw) ?: throw NotFoundException("Workspace not found: $raw")
}

private fun parseUuid(value: String, name: String): Uuid =
    runCatching { Uuid.parse(value.trim()) }.getOrNull()
        ?: throw BadRequestException("Invalid $name: $value")
