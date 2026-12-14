package me.rerere.rikkahub.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.workspace.FolderMoveCwd
import me.rerere.rikkahub.data.workspace.WorkspaceDirectoryNaming
import me.rerere.workspace.WorkspaceManager
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.uuid.Uuid

/**
 * 计算会话的默认工作目录。
 *
 * resolveCwd 只算路径、不落盘：归入文件夹时是 `<助手>/<文件夹>/<会话名>`，
 * 未归组时是 `<助手>/<会话名>`，会话名用标题快照加 id 后缀。
 * 目录在首次 write_file / edit_file / shell 时才由 ensureDirectory 懒建，
 * cwd 由 ChatService.materializeWorkspaceCwd 落库一次，之后不因标题变化而改名。
 * 不搬文件、不删目录。用户自己设过的工作目录原样保留。
 */
class WorkspaceDirectoryService(
    private val folderRepository: FolderRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceManager: WorkspaceManager,
) {
    /**
     * 返回本轮要用的工作目录。
     *
     * 没有绑定工作区时返回会话原值（通常为 null），调用方照旧处理。
     */
    suspend fun resolveCwd(conversation: Conversation, assistant: Assistant): String? {
        // 会话配置快照是后加的，老会话没有它；这时以助手自身的工作区绑定为准，
        // 否则老会话解析不出工作区，会退回到未设置状态。
        if (assistant.workspaceId == null) return conversation.workspaceCwd
        val stored = conversation.workspaceCwd?.trim().orEmpty()
        if (stored.isNotEmpty()) return stored
        val folder = conversation.folderId?.let { folderRepository.getFolderById(it) }
        // 会话目录懒建：这里只算路径不落盘。首次 write_file/edit_file/shell 时才建目录并落库。
        return WorkspaceDirectoryNaming.sessionCwd(
            assistantName = assistant.name,
            assistantId = assistant.id.toString(),
            folderName = folder?.name,
            folderId = folder?.id?.toString(),
            sessionTitle = conversation.title,
            sessionId = conversation.id.toString(),
            folderDirectoryVersion = folder?.directoryVersion ?: 0,
        )
    }

    /** 在工作区文件区里建出目录。远端工作区没有本地目录，跳过。 */
    suspend fun ensureDirectory(workspaceId: String, cwd: String) = withContext(Dispatchers.IO) {
        val relative = WorkspaceDirectoryNaming.relativeToWorkspaceRoot(cwd)
        if (relative.isEmpty()) return@withContext
        val workspace = workspaceRepository.getById(workspaceId) ?: return@withContext
        if (!workspace.capabilities().localFiles) return@withContext
        val dir = File(workspaceManager.filesDir(workspace.root), relative)
        if (!dir.isDirectory) {
            dir.mkdirs()
        }
    }

    /**
     * 会话换文件夹时，返回它应该改到的新工作目录；不该改时返回 null。
     *
     * 两个条件都满足才改：
     * 1. 当前 cwd 还是按旧文件夹算出来的默认值（用户自设的目录不动）；
     * 2. 旧目录不存在，或存在但里面没有任何文件（没写过东西，跟着走不会丢文件）。
     *
     * 用过工作区的会话保持原目录：文件留在原地，只换归档文件夹。
     */
    suspend fun rehomeCwdForFolderMove(
        conversation: Conversation,
        assistant: Assistant,
        newFolderId: Uuid?,
    ): String? {
        val stored = conversation.workspaceCwd
        if (stored.isNullOrBlank()) return null
        val workspaceId = conversation.config?.workspaceId ?: assistant.workspaceId ?: return null
        val oldFolder = conversation.folderId?.let { folderRepository.getFolderById(it) }
        val newFolder = newFolderId?.let { folderRepository.getFolderById(it) }
        val next = FolderMoveCwd.decide(
            storedCwd = stored,
            assistantName = assistant.name,
            assistantId = assistant.id.toString(),
            oldFolderName = oldFolder?.name,
            oldFolderId = oldFolder?.id?.toString(),
            oldFolderDirectoryVersion = oldFolder?.directoryVersion ?: 0,
            newFolderName = newFolder?.name,
            newFolderId = newFolder?.id?.toString(),
            newFolderDirectoryVersion = newFolder?.directoryVersion ?: 0,
            sessionTitle = conversation.title,
            sessionId = conversation.id.toString(),
        ) ?: return null
        if (!isDirectoryUnused(workspaceId.toString(), stored)) return null
        return next
    }

    /** 目录不存在，或存在但没有任何普通文件（只剩空子目录也算没用过）。 */
    private suspend fun isDirectoryUnused(workspaceId: String, rootfsCwd: String): Boolean =
        withContext(Dispatchers.IO) {
            val relative = WorkspaceDirectoryNaming.relativeToWorkspaceRoot(rootfsCwd)
            // /workspace 根不是会话目录，别把它判成「空的」
            if (relative.isEmpty()) return@withContext false
            val workspace = workspaceRepository.getById(workspaceId) ?: return@withContext true
            if (!workspace.capabilities().localFiles) return@withContext true
            val dir = File(workspaceManager.filesDir(workspace.root), relative)
            if (!dir.exists()) return@withContext true
            if (!dir.isDirectory) return@withContext false
            !hasAnyFile(dir)
        }

    /** 只看普通文件与软链接；不跟随软链接目录，避免目录环死循环。 */
    private fun hasAnyFile(dir: File): Boolean {
        var found = false
        Files.walkFileTree(
            dir.toPath(),
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile || attrs.isSymbolicLink) {
                        found = true
                        return FileVisitResult.TERMINATE
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                    FileVisitResult.CONTINUE
            },
        )
        return found
    }
}
