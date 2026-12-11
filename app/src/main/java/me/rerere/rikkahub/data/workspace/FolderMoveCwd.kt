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
        newFolderName: String?,
        newFolderId: String?,
        sessionTitle: String,
        sessionId: String,
    ): String? {
        val stored = storedCwd?.trim().orEmpty()
        if (stored.isEmpty()) return null
        val generatedSegment = WorkspaceDirectoryNaming.sessionSegment(sessionTitle, sessionId)
        val looksGenerated = stored.substringAfterLast('/') == generatedSegment
        val expectedOld = WorkspaceDirectoryNaming.sessionCwd(
            assistantName = assistantName,
            assistantId = assistantId,
            folderName = oldFolderName,
            folderId = oldFolderId,
            sessionTitle = sessionTitle,
            sessionId = sessionId,
        )
        if (stored != expectedOld && !looksGenerated) return null
        val next = WorkspaceDirectoryNaming.sessionCwd(
            assistantName = assistantName,
            assistantId = assistantId,
            folderName = newFolderName,
            folderId = newFolderId,
            sessionTitle = sessionTitle,
            sessionId = sessionId,
        )
        return next.takeIf { it != stored }
    }
}
