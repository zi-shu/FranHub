package me.rerere.rikkahub.web.dto

import kotlinx.serialization.Serializable

// ========== 工作区 ==========

@Serializable
data class WorkspaceCapabilitiesDto(
    val rootfs: Boolean,
    val localFiles: Boolean,
    val fileWriteTools: Boolean,
    val terminal: Boolean,
)

@Serializable
data class WorkspaceSummaryDto(
    val id: String,
    val name: String,
    val type: String,
    val hasRootfs: Boolean,
    /** 执行环境内文件区的绝对路径，等于 agent 看到的 `/workspace` */
    val workspaceDir: String,
    val shellStatus: String,
    val capabilities: WorkspaceCapabilitiesDto,
)

@Serializable
data class WorkspaceListResponseDto(
    val workspaces: List<WorkspaceSummaryDto>,
)

// ========== 清单 ==========

@Serializable
data class ManifestEntryDto(
    val path: String,
    val isDir: Boolean,
    val size: Long,
    val mtime: Long,
    val sha256: String? = null,
)

@Serializable
data class ManifestPageDto(
    val entries: List<ManifestEntryDto>,
    val nextOffset: Int? = null,
    val hasMore: Boolean = false,
    /** 整份清单的条目总数，含目录。用来显示进度，翻页时不变 */
    val total: Int = 0,
    /** 为真表示结果不完整，调用方必须当错误处理，不能静默继续 */
    val truncated: Boolean = false,
)

// ========== 文件读写 ==========

@Serializable
data class WorkspaceFileWriteResultDto(
    val path: String,
    val size: Long,
    val sha256: String,
)

@Serializable
data class WorkspaceFileDeleteResultDto(
    val deleted: Boolean,
    val path: String,
)

// ========== 会话交接 ==========

@Serializable
data class HandoffExportRequestDto(
    // 空表示用会话绑定的工作区
    val workspaceId: String? = null,
    // 空表示用默认路径 .handoff/franhub-<会话 id 前 8 位>-<yyMMdd-HHmm>.md
    val path: String? = null,
    val includeReasoning: Boolean = true,
    val includeToolCalls: Boolean = true,
)

@Serializable
data class HandoffExportResultDto(
    val path: String,
    val workspaceId: String,
    val bytes: Long,
    val sha256: String,
    val messageCount: Int,
    val conversationId: String,
    /** 会话实际使用的工作目录，交接文件默认写在这里 */
    val workspaceCwd: String? = null,
    val truncated: Boolean,
)

@Serializable
data class HandoffImportRequestDto(
    val assistantId: String? = null,
    val folderId: String? = null,
    val workspaceId: String? = null,
    /** 新会话的工作目录，形如 /workspace/项目/会话。空表示按助手与文件夹推导 */
    val workspaceCwd: String? = null,
    val title: String? = null,
    val content: String,
)

@Serializable
data class HandoffImportResultDto(
    val conversationId: String,
    val assistantId: String,
    val title: String,
    val workspaceCwd: String? = null,
    val messageCount: Int,
)
