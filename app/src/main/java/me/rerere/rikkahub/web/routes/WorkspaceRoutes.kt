package me.rerere.rikkahub.web.routes

import io.ktor.http.ContentType
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.put
import io.ktor.server.routing.route
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.workspace.WorkspaceManifest
import me.rerere.rikkahub.data.workspace.WorkspaceManifestEntry
import me.rerere.rikkahub.web.BadRequestException
import me.rerere.rikkahub.web.NotFoundException
import me.rerere.rikkahub.web.dto.ManifestEntryDto
import me.rerere.rikkahub.web.dto.ManifestPageDto
import me.rerere.rikkahub.web.dto.WorkspaceCapabilitiesDto
import me.rerere.rikkahub.web.dto.WorkspaceFileDeleteResultDto
import me.rerere.rikkahub.web.dto.WorkspaceFileWriteResultDto
import me.rerere.rikkahub.web.dto.WorkspaceListResponseDto
import me.rerere.rikkahub.web.dto.WorkspaceSummaryDto
import me.rerere.workspace.WorkspaceDeleteFailure
import me.rerere.workspace.WorkspaceManager
import me.rerere.workspace.WorkspaceStorageArea
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** 远端工作区逐目录列举时的上限，与 `WorkspaceFileSystem` 的默认 `maxListEntries` 保持一致。 */
private const val REMOTE_LIST_LIMIT = 500

/** 整份清单的缓存时长。一次请求会翻很多页，每页重算一遍遍历没有意义。 */
private const val MANIFEST_CACHE_TTL_MS = 60_000L
private const val MANIFEST_CACHE_MAX = 8

private data class CachedManifest(
    val expiresAt: Long,
    val entries: List<WorkspaceManifestEntry>,
    val truncated: Boolean,
)

private val manifestCache = ConcurrentHashMap<String, CachedManifest>()

/**
 * 工作区文件端点，前缀 `/api/workspaces`，供局域网内的 PC 读写工作区文件。
 *
 * 与 `/api/files` 的区别：那条线管应用私有目录与上传附件，这条线管工作区的文件区，
 * 也就是 agent 通过工具看到的那一份文件。两者语义不同，因此不复用。
 */
fun Route.workspaceRoutes(
    workspaceRepository: WorkspaceRepository,
    workspaceManager: WorkspaceManager,
) {
    route("/workspaces") {
        // GET /api/workspaces
        get {
            val workspaces = workspaceRepository.listFlow().first()
            call.respond(
                WorkspaceListResponseDto(
                    workspaces = workspaces.map { workspace ->
                        workspace.toSummary(hasRootfs = workspace.hasRootfs(workspaceManager))
                    }
                )
            )
        }

        // GET /api/workspaces/{id}/manifest?path=&exclude=&hash=&offset=&limit=
        get("{id}/manifest") {
            val workspace = requireWorkspace(workspaceRepository, call.pathParameters["id"])
            val startPath = call.request.queryParameters["path"].orEmpty()
            val excludes = WorkspaceManifest.parseExcludes(call.request.queryParameters["exclude"])
            val hash = call.request.queryParameters["hash"]?.toBooleanStrictOrNull() ?: true
            val offset = call.request.queryParameters["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val limit = call.request.queryParameters["limit"]?.toIntOrNull() ?: WorkspaceManifest.MAX_PAGE_SIZE

            val cacheKey = buildString {
                append(workspace.id).append('|')
                append(startPath.trim().trim('/')).append('|')
                append(excludes.sorted().joinToString(",")).append('|')
                append(hash).append('|')
                append(workspaceManager.fileRevision())
            }
            val now = System.currentTimeMillis()
            val cached = manifestCache[cacheKey]?.takeIf { it.expiresAt > now } ?: run {
                val (entries, truncated) = manifestEntries(
                    workspaceRepository = workspaceRepository,
                    workspaceManager = workspaceManager,
                    workspace = workspace,
                    startPath = startPath,
                    excludes = excludes,
                    hash = hash,
                )
                val fresh = CachedManifest(now + MANIFEST_CACHE_TTL_MS, entries, truncated)
                if (manifestCache.size >= MANIFEST_CACHE_MAX) {
                    manifestCache.entries.removeIf { it.value.expiresAt <= now }
                    if (manifestCache.size >= MANIFEST_CACHE_MAX) manifestCache.clear()
                }
                manifestCache[cacheKey] = fresh
                fresh
            }
            val page = WorkspaceManifest.page(cached.entries, offset, limit)
            call.respond(
                ManifestPageDto(
                    entries = page.entries.map { it.toDto() },
                    nextOffset = page.nextOffset,
                    hasMore = page.hasMore,
                    total = cached.entries.size,
                    truncated = cached.truncated,
                )
            )
        }

        // GET /api/workspaces/{id}/file?path=
        get("{id}/file") {
            val workspace = requireWorkspace(workspaceRepository, call.pathParameters["id"])
            val path = requirePath(call.request.queryParameters["path"])
            ensureLocalFileExists(workspaceRepository, workspace.id, path)
            call.respondOutputStream(contentType = contentTypeOf(path)) {
                mapFileError(path) {
                    workspaceRepository.exportFile(
                        id = workspace.id,
                        area = WorkspaceStorageArea.FILES,
                        path = path,
                        outputStream = this,
                    )
                }
            }
        }

        // PUT /api/workspaces/{id}/file?path=&overwrite=
        put("{id}/file") {
            val workspace = requireWorkspace(workspaceRepository, call.pathParameters["id"])
            val path = requirePath(call.request.queryParameters["path"])
            val overwrite = call.request.queryParameters["overwrite"]?.toBooleanStrictOrNull() ?: true
            val text = call.receiveText()
            val entry = mapFileError(path) {
                workspaceRepository.writeText(workspace.id, path, text, overwrite)
            }
            invalidateManifestCache(workspace.id)
            call.respond(
                WorkspaceFileWriteResultDto(
                    path = entry.path,
                    size = entry.sizeBytes,
                    sha256 = WorkspaceManifest.sha256(text.toByteArray(Charsets.UTF_8)),
                )
            )
        }

        // DELETE /api/workspaces/{id}/file?path=&recursive=
        delete("{id}/file") {
            val workspace = requireWorkspace(workspaceRepository, call.pathParameters["id"])
            val path = requirePath(call.request.queryParameters["path"])
            val recursive = call.request.queryParameters["recursive"]?.toBooleanStrictOrNull() ?: false
            val result = workspaceRepository.deleteFile(
                id = workspace.id,
                area = WorkspaceStorageArea.FILES,
                path = path,
                recursive = recursive,
            )
            if (!result.deleted) throw result.failure.toApiException(path, result.detail)
            invalidateManifestCache(workspace.id)
            call.respond(WorkspaceFileDeleteResultDto(deleted = true, path = path))
        }
    }
}

private suspend fun requireWorkspace(workspaceRepository: WorkspaceRepository, id: String?): WorkspaceEntity {
    if (id.isNullOrBlank()) throw BadRequestException("Missing workspace id")
    return workspaceRepository.getById(id) ?: throw NotFoundException("Workspace not found: $id")
}

/**
 * 写入或删除后让该工作区的清单缓存失效。
 *
 * 不失效的话，客户端刚推上去的文件在接下来 60 秒的清单里看不到，
 * 会被判成「手机已删」而反过来删掉本地文件。
 */
internal fun invalidateManifestCache(workspaceId: String) {
    manifestCache.keys.removeIf { key -> key.startsWith("$workspaceId|") }
}

private fun requirePath(raw: String?): String {
    val path = raw?.trim()?.takeIf { it.isNotEmpty() } ?: throw BadRequestException("Missing path")
    if (path.contains('\u0000')) throw BadRequestException("Invalid path")
    return path
}

/**
 * 列清单。本地工作区直接遍历宿主机目录，不受单个目录 500 条的限制。
 * 远端工作区退回逐目录列举，并把截断显式报出来。
 */
private suspend fun manifestEntries(
    workspaceRepository: WorkspaceRepository,
    workspaceManager: WorkspaceManager,
    workspace: WorkspaceEntity,
    startPath: String,
    excludes: Set<String>,
    hash: Boolean,
): Pair<List<WorkspaceManifestEntry>, Boolean> {
    val relative = startPath.trim().trim('/')
    if (workspace.capabilities().localFiles) {
        val rootDir = workspaceManager.filesDir(workspace.root).canonicalFile
        val target = if (relative.isEmpty()) rootDir else File(rootDir, relative).canonicalFile
        if (target != rootDir && !target.path.startsWith(rootDir.path + File.separator)) {
            throw BadRequestException("Invalid path: $startPath")
        }
        if (!target.isDirectory) throw NotFoundException("Directory not found: $startPath")
        val entries = WorkspaceManifest.walk(target, excludes, hash).map { entry ->
            if (relative.isEmpty()) entry else entry.copy(path = "$relative/${entry.path}")
        }
        return entries to false
    }

    val collected = ArrayList<WorkspaceManifestEntry>()
    var truncated = false
    val pending = ArrayDeque<String>()
    pending.addLast(relative)
    while (pending.isNotEmpty()) {
        val dir = pending.removeLast()
        val listing = workspaceRepository.listFiles(workspace.id, WorkspaceStorageArea.FILES, dir)
        if (listing.size >= REMOTE_LIST_LIMIT) truncated = true
        listing.forEach { item ->
            if (item.isDirectory && item.name in excludes) return@forEach
            collected.add(
                WorkspaceManifestEntry(
                    path = item.path.trimStart('/'),
                    isDir = item.isDirectory,
                    sizeBytes = item.sizeBytes,
                    mtime = item.updatedAt,
                )
            )
            if (item.isDirectory) pending.addLast(item.path)
        }
    }
    collected.sortBy { it.path }
    return collected to truncated
}

/** 本地工作区能直接判断目标是否存在，远端工作区只能交给后端抛错。 */
private suspend fun ensureLocalFileExists(
    workspaceRepository: WorkspaceRepository,
    workspaceId: String,
    path: String,
) {
    val local = workspaceRepository.resolveFile(workspaceId, WorkspaceStorageArea.FILES, path) ?: return
    if (!local.isFile) throw NotFoundException("File does not exist: $path")
}

private inline fun <T> mapFileError(path: String, block: () -> T): T = try {
    block()
} catch (e: IllegalArgumentException) {
    val message = e.message.orEmpty()
    if (message.contains("does not exist", ignoreCase = true)) {
        throw NotFoundException("File does not exist: $path")
    }
    throw BadRequestException(message.ifBlank { "Invalid path: $path" })
}

private fun WorkspaceDeleteFailure?.toApiException(path: String, detail: String?): RuntimeException {
    val suffix = detail?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
    return when (this) {
        WorkspaceDeleteFailure.NOT_FOUND -> NotFoundException("File does not exist: $path")
        WorkspaceDeleteFailure.NEED_RECURSIVE -> BadRequestException("Directory is not empty: $path$suffix")
        WorkspaceDeleteFailure.INVALID_PATH -> BadRequestException("Invalid path: $path$suffix")
        else -> BadRequestException("Delete failed: $path$suffix")
    }
}

private fun WorkspaceEntity.hasRootfs(workspaceManager: WorkspaceManager): Boolean =
    capabilities().rootfs && runCatching { workspaceManager.hasRootfs(root) }.getOrDefault(false)

private fun WorkspaceEntity.toSummary(hasRootfs: Boolean): WorkspaceSummaryDto {
    val capabilities = capabilities()
    return WorkspaceSummaryDto(
        id = id,
        name = name,
        type = type,
        hasRootfs = hasRootfs,
        workspaceDir = workspaceDir(),
        shellStatus = shellStatus,
        capabilities = WorkspaceCapabilitiesDto(
            rootfs = capabilities.rootfs,
            localFiles = capabilities.localFiles,
            fileWriteTools = capabilities.fileWriteTools,
            terminal = capabilities.terminal,
        ),
    )
}

private fun WorkspaceManifestEntry.toDto() = ManifestEntryDto(
    path = path,
    isDir = isDir,
    size = sizeBytes,
    mtime = mtime,
    sha256 = sha256,
)

private fun contentTypeOf(path: String): ContentType =
    when (path.substringAfterLast('.', "").lowercase()) {
        "md" -> ContentType("text", "markdown")
        "txt", "log", "conf", "config", "diff", "patch", "ini", "toml", "env" -> ContentType.Text.Plain
        "json" -> ContentType.Application.Json
        "yml", "yaml" -> ContentType("text", "yaml")
        "png" -> ContentType.Image.PNG
        "jpg", "jpeg" -> ContentType.Image.JPEG
        "gif" -> ContentType.Image.GIF
        "webp" -> ContentType("image", "webp")
        "svg" -> ContentType.Image.SVG
        "pdf" -> ContentType.Application.Pdf
        "html", "htm" -> ContentType.Text.Html
        "css" -> ContentType.Text.CSS
        "xml" -> ContentType.Text.Xml
        "csv" -> ContentType.Text.CSV
        "mp4" -> ContentType("video", "mp4")
        "mp3" -> ContentType.Audio.MPEG
        "wav" -> ContentType("audio", "wav")
        "ogg" -> ContentType("audio", "ogg")
        "go", "py", "rs", "java", "kt", "kts", "c", "cpp", "h", "cs", "rb", "php", "swift",
        "dart", "scala", "sh", "bash", "zsh", "js", "ts", "tsx", "jsx", "vue", "scss", "less",
        "sql", "graphql", "proto" -> ContentType.Text.Plain
        else -> ContentType.Application.OctetStream
    }
