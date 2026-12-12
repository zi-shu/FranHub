package me.rerere.rikkahub.data.model

import java.time.Instant
import kotlin.uuid.Uuid

/**
 * 会话文件夹（助手内分组）。
 */
data class Folder(
    val id: Uuid = Uuid.random(),
    val assistantId: Uuid,
    val name: String,
    val sortIndex: Int = 0,
    val createAt: Instant = Instant.now(),
    /**
     * 目录段命名版本。
     *
     * 0 = 早期版本创建的文件夹，继续用旧的 6 位/无后缀目录名，升级不重命名；
     * 1 = 本次升级后新建的文件夹，目录段追加 4 位 id。
     */
    val directoryVersion: Int = LEGACY_DIRECTORY_VERSION,
) {
    companion object {
        const val LEGACY_DIRECTORY_VERSION = 0
        const val CURRENT_DIRECTORY_VERSION = 1
    }
}
