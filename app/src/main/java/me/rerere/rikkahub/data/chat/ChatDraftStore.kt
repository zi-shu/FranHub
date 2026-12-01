package me.rerere.rikkahub.data.chat

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.uuid.Uuid

/**
 * 会话输入框草稿的持久化存储。
 *
 * 一个会话最多保留一条草稿：输入框内容变化后自动落盘，再次进入该会话时读回。
 * 草稿条目带上会话所属文件夹，抽屉按当前文件夹筛选展示。
 *
 * 同一个文件里还保存 ask_user 工具卡片上尚未提交的答案。卡片所在的列表项被回收
 * 或用户切走会话后，答案仍能读回。
 *
 * 写盘先写 .tmp 再 rename，避免写到一半进程被杀留下损坏文件；读到损坏文件时改名
 * 隔离，不阻塞正常读写。
 *
 * 草稿文件不进入备份。备份只打包 settings、数据库与 upload/skills/fonts/media_creation
 * 四个目录（见 BackupManager.ATTACHMENT_FOLDERS），本文件所在的 chat_drafts 目录不在其中。
 * 这是有意为之：草稿引用本机 upload 目录里的附件，跨设备恢复会指向不存在的文件。
 */
@Serializable
data class ChatDraftEntry(
    val assistantId: String,
    val text: String,
    val updatedAt: Long,
    /** 草稿所属文件夹。null 表示未归类。 */
    val folderId: String? = null,
    /** 输入框里已添加的附件，只记路径，文件本身留在 upload 目录。 */
    val attachments: List<ChatDraftAttachment> = emptyList(),
)

/**
 * 草稿里的一条附件引用。
 *
 * 聊天框附件由 FilesManager 写入 filesDir/upload，该目录通过 proot 挂载为工作区的
 * /upload。草稿只记路径，恢复时检查文件是否还在，不存在就丢弃这一条。
 */
@Serializable
data class ChatDraftAttachment(
    /** image / video / audio / document */
    val type: String,
    val url: String,
    val fileName: String? = null,
    val mime: String? = null,
)

/** ask_user 卡片上一个问题的暂存答案。 */
@Serializable
data class AskUserAnswerEntry(
    val value: String,
    val updatedAt: Long,
)

@Serializable
private data class DraftFilePayload(
    val version: Int = 2,
    val drafts: Map<String, ChatDraftEntry> = emptyMap(),
    val askAnswers: Map<String, AskUserAnswerEntry> = emptyMap(),
)

class ChatDraftStore(private val rootDir: File) {

    companion object {
        const val MAX_CONVERSATIONS = 100
        const val MAX_TEXT_LENGTH = 10_000
        const val MAX_ASK_ANSWERS = 300
        const val FILE_NAME = "chat_drafts.json"
        /** 未提交的 ask_user 答案保留 7 天，过期条目在读写时丢弃。 */
        const val ASK_ANSWER_TTL_MS = 7L * 24 * 60 * 60 * 1000
        private const val TAG = "ChatDraftStore"
        private const val ASK_KEY_SEPARATOR = "/"
    }

    private val json = Json { ignoreUnknownKeys = true }

    private val ioLock = Mutex()

    private val _drafts = MutableStateFlow<Map<String, ChatDraftEntry>>(emptyMap())

    /** 全部草稿，key 为会话 id。写盘后同步刷新，供抽屉列表响应式显示草稿会话。 */
    val drafts: StateFlow<Map<String, ChatDraftEntry>> = _drafts.asStateFlow()

    private val _askAnswers = MutableStateFlow<Map<String, AskUserAnswerEntry>>(emptyMap())

    private val draftFile: File
        get() = File(rootDir, FILE_NAME)

    init {
        runCatching { readFromDisk() }.getOrDefault(DraftFilePayload()).let { payload ->
            _drafts.value = payload.drafts
            // 过期答案不留在内存，文件里的残留在下一次写盘时清掉
            _askAnswers.value = pruneAskAnswers(payload.askAnswers)
        }
    }

    /** 读某个会话的草稿文本；没有草稿返回 null。 */
    suspend fun load(conversationId: Uuid): String? = ioLock.withLock {
        _drafts.value[conversationId.toString()]?.text
    }

    /** 同步读某个会话的草稿条目，供界面直接取值。 */
    fun entryOf(conversationId: Uuid): ChatDraftEntry? = _drafts.value[conversationId.toString()]

    /**
     * 保存某个会话的草稿。文本空白且没有附件时清除草稿。
     * 文本超长截断，会话数超上限时按更新时间淘汰最老的。
     * 内容没有变化时不写盘，避免输入过程中反复重写文件。
     */
    suspend fun save(
        conversationId: Uuid,
        assistantId: Uuid,
        text: String,
        folderId: Uuid? = null,
        attachments: List<ChatDraftAttachment> = emptyList(),
    ) = ioLock.withLock {
        val key = conversationId.toString()
        val current = _drafts.value
        val newMap = upsertDraft(
            current = current,
            key = key,
            assistantId = assistantId.toString(),
            text = text,
            folderId = folderId?.toString(),
            attachments = attachments,
        )
        if (newMap !== current) {
            _drafts.value = newMap
            writeToDisk(newMap, _askAnswers.value)
        }
    }

    /** 清除某个会话的草稿。 */
    suspend fun clear(conversationId: Uuid) = ioLock.withLock {
        val key = conversationId.toString()
        val current = _drafts.value
        if (key in current) {
            val newMap = current - key
            _drafts.value = newMap
            writeToDisk(newMap, _askAnswers.value)
        }
    }

    /** 文件夹被删除后，把归在该文件夹下的草稿改回未归类，避免草稿在抽屉里消失。 */
    suspend fun clearFolder(folderId: Uuid) = ioLock.withLock {
        val target = folderId.toString()
        val current = _drafts.value
        if (current.none { it.value.folderId == target }) return@withLock
        val newMap = current.mapValues { (_, entry) ->
            if (entry.folderId == target) entry.copy(folderId = null) else entry
        }
        _drafts.value = newMap
        writeToDisk(newMap, _askAnswers.value)
    }

    /** 读 ask_user 卡片上某个问题暂存的答案。 */
    suspend fun loadAskAnswer(conversationId: String, toolCallId: String, questionId: String): String? =
        ioLock.withLock {
            _askAnswers.value[askKey(conversationId, toolCallId, questionId)]?.value
        }

    /** 同步读 ask_user 卡片上某个问题暂存的答案。 */
    fun askAnswerOf(conversationId: String, toolCallId: String, questionId: String): String? =
        _askAnswers.value[askKey(conversationId, toolCallId, questionId)]?.value

    /** 保存 ask_user 卡片上某个问题暂存的答案。空字符串删除该条。 */
    suspend fun saveAskAnswer(
        conversationId: String,
        toolCallId: String,
        questionId: String,
        value: String,
    ) = ioLock.withLock {
        val key = askKey(conversationId, toolCallId, questionId)
        val current = pruneAskAnswers(_askAnswers.value)
        val existing = current[key]
        val newMap = when {
            value.isBlank() -> if (existing != null) current - key else current
            existing?.value == value -> current
            else -> {
                var map = current + (key to AskUserAnswerEntry(value, System.currentTimeMillis()))
                if (map.size > MAX_ASK_ANSWERS) {
                    val dropCount = map.size - MAX_ASK_ANSWERS
                    map = map.entries
                        .sortedBy { it.value.updatedAt }
                        .drop(dropCount)
                        .associate { it.key to it.value }
                }
                map
            }
        }
        if (newMap != _askAnswers.value) {
            _askAnswers.value = newMap
            writeToDisk(_drafts.value, newMap)
        }
    }

    /** 清除某个工具调用下所有问题的暂存答案。提交或卡片失效时调用。 */
    suspend fun clearAskAnswers(conversationId: String, toolCallId: String) = ioLock.withLock {
        val prefix = conversationId + ASK_KEY_SEPARATOR + toolCallId + ASK_KEY_SEPARATOR
        val current = _askAnswers.value
        val newMap = current.filterKeys { !it.startsWith(prefix) }
        if (newMap.size != current.size) {
            _askAnswers.value = newMap
            writeToDisk(_drafts.value, newMap)
        }
    }

    /** 删除会话时清掉该会话所有未提交的答案。 */
    suspend fun clearAskAnswersOfConversation(conversationId: String) = ioLock.withLock {
        val prefix = conversationId + ASK_KEY_SEPARATOR
        val current = _askAnswers.value
        val newMap = current.filterKeys { !it.startsWith(prefix) }
        if (newMap.size != current.size) {
            _askAnswers.value = newMap
            writeToDisk(_drafts.value, newMap)
        }
    }

    private fun askKey(conversationId: String, toolCallId: String, questionId: String): String =
        conversationId + ASK_KEY_SEPARATOR + toolCallId + ASK_KEY_SEPARATOR + questionId

    /** 丢弃超过 [ASK_ANSWER_TTL_MS] 未更新的答案，避免长期残留挤占条目上限。 */
    private fun pruneAskAnswers(
        map: Map<String, AskUserAnswerEntry>,
        now: Long = System.currentTimeMillis(),
    ): Map<String, AskUserAnswerEntry> =
        map.filterValues { now - it.updatedAt <= ASK_ANSWER_TTL_MS }

    private fun upsertDraft(
        current: Map<String, ChatDraftEntry>,
        key: String,
        assistantId: String,
        text: String,
        folderId: String?,
        attachments: List<ChatDraftAttachment>,
    ): Map<String, ChatDraftEntry> {
        if (text.isBlank() && attachments.isEmpty()) {
            return if (key in current) current - key else current
        }
        val capped = text.take(MAX_TEXT_LENGTH)
        val existing = current[key]
        if (existing != null &&
            existing.text == capped &&
            existing.assistantId == assistantId &&
            existing.folderId == folderId &&
            existing.attachments == attachments
        ) {
            return current
        }
        val entry = ChatDraftEntry(
            assistantId = assistantId,
            text = capped,
            updatedAt = System.currentTimeMillis(),
            folderId = folderId,
            attachments = attachments,
        )
        var map = current + (key to entry)
        if (map.size > MAX_CONVERSATIONS) {
            val dropCount = map.size - MAX_CONVERSATIONS
            map = map.entries
                .sortedBy { it.value.updatedAt }
                .drop(dropCount)
                .associate { it.key to it.value }
        }
        return map
    }

    private fun readFromDisk(): DraftFilePayload {
        val file = draftFile
        if (!file.isFile) return DraftFilePayload()
        return try {
            json.decodeFromString<DraftFilePayload>(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            quarantineCorrupted(file, e)
            DraftFilePayload()
        }
    }

    private suspend fun writeToDisk(
        drafts: Map<String, ChatDraftEntry>,
        askAnswers: Map<String, AskUserAnswerEntry>,
    ) {
        withContext(Dispatchers.IO) {
            val file = draftFile
            runCatching {
                if (drafts.isEmpty() && askAnswers.isEmpty()) {
                    file.delete()
                    return@runCatching
                }
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                try {
                    tmp.writeText(
                        json.encodeToString(
                            DraftFilePayload.serializer(),
                            DraftFilePayload(drafts = drafts, askAnswers = askAnswers),
                        ),
                        Charsets.UTF_8,
                    )
                    if (!tmp.renameTo(file)) {
                        tmp.copyTo(file, overwrite = true)
                    }
                } finally {
                    if (tmp.exists()) tmp.delete()
                }
            }.onFailure {
                Log.e(TAG, "writeToDisk failed", it)
            }
        }
    }

    private fun quarantineCorrupted(file: File, cause: Exception) {
        val quarantined = runCatching {
            val target = File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}")
            if (file.renameTo(target)) {
                target.absolutePath
            } else {
                file.copyTo(target, overwrite = true)
                file.delete()
                target.absolutePath
            }
        }.getOrNull()
        if (quarantined != null) {
            Log.w(TAG, "corrupted chat draft file quarantined at: $quarantined")
        } else {
            Log.e(TAG, "failed to quarantine corrupted chat draft file", cause)
        }
    }
}
