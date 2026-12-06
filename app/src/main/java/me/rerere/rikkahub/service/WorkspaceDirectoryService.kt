package me.rerere.rikkahub.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.workspace.WorkspaceDirectoryNaming
import me.rerere.workspace.WorkspaceManager
import java.io.File

/**
 * 把会话的默认工作目录落到「助手 / 文件夹」两级目录上。
 *
 * 只做两件事：
 * 1. 会话没设过工作目录时，算出默认值 `<工作区根>/<助手>/<文件夹>`。
 * 2. 在宿主侧把该目录建出来，rootfs 里的 `/workspace` 立刻可见。
 *
 * 不搬文件、不删目录、不改数据库。用户自己设过的工作目录原样保留。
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
        val workspaceId = assistant.workspaceId ?: return conversation.workspaceCwd
        val folder = conversation.folderId?.let { folderRepository.getFolderById(it) }
        val cwd = WorkspaceDirectoryNaming.resolveCwd(
            storedCwd = conversation.workspaceCwd,
            assistantName = assistant.name,
            assistantId = assistant.id.toString(),
            folderName = folder?.name,
            folderId = folder?.id?.toString(),
        )
        if (!conversation.workspaceCwd.isNullOrBlank()) return cwd
        ensureDirectory(workspaceId.toString(), cwd)
        return cwd
    }

    /** 在工作区文件区里建出目录。远端工作区没有本地目录，跳过。 */
    private suspend fun ensureDirectory(workspaceId: String, cwd: String) = withContext(Dispatchers.IO) {
        val relative = WorkspaceDirectoryNaming.relativeToWorkspaceRoot(cwd)
        if (relative.isEmpty()) return@withContext
        val workspace = workspaceRepository.getById(workspaceId) ?: return@withContext
        if (!workspace.capabilities().localFiles) return@withContext
        val dir = File(workspaceManager.filesDir(workspace.root), relative)
        if (!dir.isDirectory) {
            dir.mkdirs()
        }
    }
}
