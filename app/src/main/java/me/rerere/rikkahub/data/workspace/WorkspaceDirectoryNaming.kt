package me.rerere.rikkahub.data.workspace

/**
 * 工作区目录命名规则。
 *
 * 目录名一律限定在 ASCII 可见字符内。原因：rootfs 里的 shell、脚本与同步工具都按字节处理路径，
 * 中文目录名在 proot、adb push 与跨平台同步里都会变成麻烦。显示名仍用中文，落盘名用 ASCII。
 *
 * 规则：
 * 1. 只保留 `A-Za-z0-9._-`，其余字符换成 `_`。
 * 2. 连续 `_` 压成一个，去首尾的 `_`、`.`、`-`。
 * 3. 早期版本的文件夹：原名含非 ASCII 字符时，追加 `-<稳定 id 前 6 位>`。
 * 4. 本次升级后新建的文件夹与所有新会话：一律追加 `-<稳定 id 前 4 位>`。
 * 5. 截断到 [MAX_SEGMENT_LENGTH]。
 *
 * 旧文件夹的目录段保持旧规则，不随升级改名；新文件夹由 [Folder.directoryVersion] 选择新规则。
 */
object WorkspaceDirectoryNaming {
    const val MAX_SEGMENT_LENGTH = 64

    /** 工作区文件区在 rootfs 内的挂载点，与 WorkspaceManager.ROOTFS_WORKSPACE_DIR 一致。 */
    const val WORKSPACE_ROOT = "/workspace"

    private val ILLEGAL = Regex("[^A-Za-z0-9._-]")
    private val REPEATED_UNDERSCORE = Regex("_+")
    private val TRIM_CHARS = charArrayOf('_', '.', '-', ' ')

    /**
     * 把用户可见的名字转成安全的目录片段。
     *
     * @param raw 显示名，可含中文。
     * @param fallbackPrefix 结果为空时的前缀，例如 `folder`、`assistant`。
     * @param stableId 稳定 id，取前 6 位做后缀，保证回退名唯一且不随改名变化。
     */
    fun segment(raw: String, fallbackPrefix: String, stableId: String): String {
        val suffix = "-" + stableId.take(6).lowercase()
        val hasNonAscii = raw.any { it.code > 127 }
        val limit = if (hasNonAscii) MAX_SEGMENT_LENGTH - suffix.length else MAX_SEGMENT_LENGTH
        val body = raw
            .replace(ILLEGAL, "_")
            .replace(REPEATED_UNDERSCORE, "_")
            .trim(*TRIM_CHARS)
            .take(limit)
            .trim(*TRIM_CHARS)
        if (body.isEmpty()) return "$fallbackPrefix$suffix"
        return if (hasNonAscii) "$body$suffix" else body
    }

    /** 新目录段的统一规则：无论名字是否 ASCII，都追加 4 位 id。 */
    private fun segmentFour(raw: String, fallbackPrefix: String, stableId: String): String {
        val suffix = "-" + stableId.take(4).lowercase()
        val body = raw
            .replace(ILLEGAL, "_")
            .replace(REPEATED_UNDERSCORE, "_")
            .trim(*TRIM_CHARS)
            .take(MAX_SEGMENT_LENGTH - suffix.length)
            .trim(*TRIM_CHARS)
        if (body.isEmpty()) return "$fallbackPrefix$suffix"
        return "$body$suffix"
    }

    fun assistantSegment(assistantName: String, assistantId: String): String =
        segment(assistantName, "assistant", assistantId)

    /**
     * 文件夹目录段。
     *
     * @param directoryVersion 0 = 早期文件夹，保留旧命名；1 = 升级后新建，用 4 位后缀。
     */
    fun folderSegment(folderName: String, folderId: String, directoryVersion: Int = 0): String =
        if (directoryVersion >= 1) {
            segmentFour(folderName, "folder", folderId)
        } else {
            segment(folderName, "folder", folderId)
        }

    fun sessionSegment(sessionTitle: String, sessionId: String): String =
        segmentFour(sessionTitle, "session", sessionId)

    /** 早期版本的会话目录段：6 位且只给非 ASCII 名加后缀。只用于兼容识别旧 cwd。 */
    fun legacySessionSegment(sessionTitle: String, sessionId: String): String =
        segment(sessionTitle, "session", sessionId)

    /**
     * 会话默认工作目录的相对片段。
     *
     * 有文件夹时是 `<助手>/<文件夹>`，没有文件夹时是 `<助手>`。
     */
    fun relativeCwd(
        assistantName: String,
        assistantId: String,
        folderName: String?,
        folderId: String?,
        folderDirectoryVersion: Int = 0,
    ): String {
        val assistant = assistantSegment(assistantName, assistantId)
        if (folderName == null || folderId == null) return assistant
        return "$assistant/${folderSegment(folderName, folderId, folderDirectoryVersion)}"
    }

    /**
     * 解析会话实际使用的工作目录。
     *
     * 会话自己设过值就原样返回，不覆盖用户的选择。
     *
     * 没设过时给默认值：归入文件夹的会话用 `<工作区根>/<助手>/<文件夹>`，
     * 没有文件夹的会话用 `<工作区根>/<助手>`。
     */
    fun resolveCwd(
        storedCwd: String?,
        assistantName: String,
        assistantId: String,
        folderName: String?,
        folderId: String?,
        folderDirectoryVersion: Int = 0,
    ): String {
        val stored = storedCwd?.trim().orEmpty()
        if (stored.isNotEmpty()) return stored
        return "$WORKSPACE_ROOT/${relativeCwd(
            assistantName,
            assistantId,
            folderName,
            folderId,
            folderDirectoryVersion,
        )}"
    }

    /**
     * 会话默认工作目录：归入文件夹时是 `<助手>/<文件夹>/<会话名>`，
     * 未归组时是 `<助手>/<会话名>`。会话名用标题快照加 id 后缀，稳定且可读。
     * 只算路径，不落盘；目录由首次写入时懒建。
     */
    fun sessionCwd(
        assistantName: String,
        assistantId: String,
        folderName: String?,
        folderId: String?,
        sessionTitle: String,
        sessionId: String,
        folderDirectoryVersion: Int = 0,
    ): String = "$WORKSPACE_ROOT/${relativeCwd(
        assistantName,
        assistantId,
        folderName,
        folderId,
        folderDirectoryVersion,
    )}/" +
        sessionSegment(sessionTitle, sessionId)

    /** 由 rootfs 路径取其中的相对片段，用于在宿主侧定位目录。 */
    fun relativeToWorkspaceRoot(rootfsPath: String): String =
        rootfsPath.removePrefix(WORKSPACE_ROOT).trimStart('/')
}
