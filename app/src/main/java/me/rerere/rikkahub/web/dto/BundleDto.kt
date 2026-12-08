package me.rerere.rikkahub.web.dto

import kotlinx.serialization.Serializable

/** 整包导出请求。files 为空表示导出 path 下的整棵子树。 */
@Serializable
data class BundleExportRequestDto(
    val path: String = "",
    /** 会话文件夹 id。与 path 二选一，优先用它。 */
    val folderId: String? = null,
    val files: List<String>? = null,
    val exclude: List<String>? = null,
    val includeFiles: Boolean = true,
    val includeSessions: Boolean = true,
    val includeReasoning: Boolean = false,
    val includeToolCalls: Boolean = true,
    /** 超过默认体积/数量上限时必须显式置真，避免一次误请求搬走整个工作区。 */
    val allowLarge: Boolean = false,
)

@Serializable
data class BundleFileDto(
    val path: String,
    val size: Long,
    val mtime: Long,
)

@Serializable
data class BundleSessionDto(
    val id: String,
    val title: String,
    val markdownPath: String,
    val jsonPath: String,
    val bytes: Long,
)

@Serializable
data class BundleManifestDto(
    val format: String = "franhub.bundle.v1",
    val source: String = "franhub",
    val workspaceId: String,
    val workspaceName: String,
    val path: String,
    val exportedAt: String,
    val files: List<BundleFileDto>,
    val sessions: List<BundleSessionDto>,
)

@Serializable
data class FolderSyncDto(
    val id: String,
    val name: String,
    val assistantId: String,
    val assistantName: String,
    /** 磁盘相对路径：`<助手段>/<会话文件夹段>`。 */
    val path: String,
    val conversationCount: Int,
    val exists: Boolean,
)

@Serializable
data class FolderListDto(
    val folders: List<FolderSyncDto>,
)

@Serializable
data class BundleImportResultDto(
    val folderId: String,
    val path: String,
    val files: Int,
    val bytes: Long,
    val sessionsImported: Int,
    val sessionsSkipped: Int,
    val sessionsReplaced: Int,
    val failed: List<String>,
)
