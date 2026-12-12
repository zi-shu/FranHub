package me.rerere.rikkahub.data.workspace

/**
 * 会话换文件夹时，工作目录要不要跟着换的判定。
 *
 * 只算路径，不碰磁盘。调用方在此基础上再确认目录确实没写过文件（[WorkspaceDirectoryService]）。
 *
 * 规则：
 * 1. 会话没有 cwd → 不动；
 * 2. cwd 是用户自设的目录（末段不是按标题+会话 id 生成的会话目录名）→ 不动；
 * 3. 新旧默认目录相同（两个纯 ASCII 同名文件夹会算到同一条路径）→ 不动；
 * 4. 其余情况返回新目录。
 *
 * 第 2 条用「末段是否为会话目录名」判断，而不是要求 cwd 精确等于旧文件夹的默认值：
 * 旧版本换文件夹不改 cwd，会留下「归档在新文件夹、目录还停在旧文件夹」的会话，
 * 这类目录末段仍是会话目录名，应当允许纠正。用户自设的 `/workspace/我的目录` 不会被认成生成目录。
 */
object FolderMoveCwd {
    fun decide(
        storedCwd: String?,
        assistantName: String,
        assistantId: String,
        oldFolderName: String?,
        oldFolderId: String?,
        oldFolderDirectoryVersion: Int = 0,
        newFolderName: String?,
        newFolderId: String?,
        newFolderDirectoryVersion: Int = 0,
        sessionTitle: String,
        sessionId: String,
    ): String? {
        val stored = storedCwd?.trim().orEmpty()
        if (stored.isEmpty()) return null
        val generatedSegment = WorkspaceDirectoryNaming.sessionSegment(sessionTitle, sessionId)
        val legacySegment = WorkspaceDirectoryNaming.legacySessionSegment(sessionTitle, sessionId)
        val looksGenerated = stored.substringAfterLast('/') in setOf(generatedSegment, legacySegment)
        val oldFolderPath = WorkspaceDirectoryNaming.relativeCwd(
            assistantName = assistantName,
            assistantId = assistantId,
            folderName = oldFolderName,
            folderId = oldFolderId,
            folderDirectoryVersion = oldFolderDirectoryVersion,
        )
        val newFolderPath = WorkspaceDirectoryNaming.relativeCwd(
            assistantName = assistantName,
            assistantId = assistantId,
            folderName = newFolderName,
            folderId = newFolderId,
            folderDirectoryVersion = newFolderDirectoryVersion,
        )
        // 同一个文件夹（或两个老文件夹算出同一路径）不需要改 cwd。
        if (oldFolderPath == newFolderPath) return null
        val expectedOld = WorkspaceDirectoryNaming.sessionCwd(
            assistantName = assistantName,
            assistantId = assistantId,
            folderName = oldFolderName,
            folderId = oldFolderId,
            sessionTitle = sessionTitle,
            sessionId = sessionId,
            folderDirectoryVersion = oldFolderDirectoryVersion,
        )
        if (stored != expectedOld && !looksGenerated) return null
        val next = WorkspaceDirectoryNaming.sessionCwd(
            assistantName = assistantName,
            assistantId = assistantId,
            folderName = newFolderName,
            folderId = newFolderId,
            sessionTitle = sessionTitle,
            sessionId = sessionId,
            folderDirectoryVersion = newFolderDirectoryVersion,
        )
        return next.takeIf { it != stored }
    }
}
