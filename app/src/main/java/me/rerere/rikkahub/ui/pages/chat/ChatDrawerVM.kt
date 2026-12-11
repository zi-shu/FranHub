package me.rerere.rikkahub.ui.pages.chat

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.insertSeparators
import androidx.paging.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.chat.ChatDraftEntry
import me.rerere.rikkahub.data.chat.ChatDraftStore
import me.rerere.rikkahub.data.datastore.ConversationSortOrder
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.Folder
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.utils.toLocalString
import java.time.LocalDate
import java.time.ZoneId
import kotlin.uuid.Uuid

class ChatDrawerVM(
    private val context: Application,
    private val settingsStore: SettingsStore,
    private val conversationRepo: ConversationRepository,
    private val folderRepo: FolderRepository,
    private val chatService: ChatService,
    private val memoryConsolidationScheduler: MemoryConsolidationScheduler,
    private val savedStateHandle: SavedStateHandle,
    private val draftStore: ChatDraftStore,
) : ViewModel() {

    private val assistantIdFlow = settingsStore.settingsFlow
        .map { it.assistantId }
        .distinctUntilChanged()

    private val sortOrderFlow = settingsStore.settingsFlow
        .map { it.displaySetting.conversationSortOrder }
        .distinctUntilChanged()

    // 列表样式开关：true 表示按文件夹分组的 DSH 风格列表
    private val groupedListFlow = settingsStore.settingsFlow
        .map { it.displaySetting.groupedConversationList }
        .distinctUntilChanged()

    // 当前选中的文件夹筛选，null 表示「未归类」视图
    private val _selectedFolderId = MutableStateFlow<Uuid?>(null)
    val selectedFolderId: StateFlow<Uuid?> = _selectedFolderId.asStateFlow()

    // 当前助手的文件夹列表（Room Flow，增删改自动刷新）
    val folders: StateFlow<List<Folder>> = assistantIdFlow
        .flatMapLatest { folderRepo.getFoldersOfAssistant(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 分组列表的折叠状态，键是文件夹 id 字符串或 UNGROUPED_GROUP_KEY；缺席即展开
    private val _collapsedGroupKeys = MutableStateFlow<Set<String>>(emptySet())
    val collapsedGroupKeys: StateFlow<Set<String>> = _collapsedGroupKeys.asStateFlow()

    // 未发送过消息的新会话留下的输入草稿。老样式按当前文件夹筛选后显示在抽屉顶部，
    // 分组样式把它们放回各自所属的文件夹段。会话落库后从草稿区移出，
    // 改为在会话列表对应那一行显示草稿文本。
    val draftConversations: StateFlow<List<DraftConversationItem>> = combine(
        draftStore.drafts,
        assistantIdFlow,
        conversationRepo.getAllIdsFlow(),
        _selectedFolderId,
        groupedListFlow,
    ) { drafts, assistantId, persistedIds, folderId, grouped ->
        drafts.entries
            .asSequence()
            .filter {
                it.key !in persistedIds &&
                    it.value.assistantId == assistantId.toString() &&
                    // 分组样式一次显示全部文件夹，草稿不再按选中文件夹筛选
                    (grouped || it.value.folderId == folderId?.toString())
            }
            .sortedByDescending { it.value.updatedAt }
            .mapNotNull { entry ->
                runCatching { Uuid.parse(entry.key) }.getOrNull()?.let { id ->
                    DraftConversationItem(
                        conversationId = id,
                        text = entry.value.text,
                        updatedAt = entry.value.updatedAt,
                        folderId = entry.value.folderId?.let { runCatching { Uuid.parse(it) }.getOrNull() },
                    )
                }
            }
            .toList()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * 分组列表的数据。只在分组样式开启时查询，关闭时返回空表，避免白跑一次全量查询。
     * 组头名称用文件夹自己的 name，不取工作区目录名。
     * 草稿与会话分开收：草稿变化只重组分段，不重启一次会话全量查询。
     */
    val groupedConversations: StateFlow<List<ConversationGroup>> = combine(
        assistantIdFlow,
        folders,
        sortOrderFlow,
        groupedListFlow,
    ) { assistantId, folderList, sortOrder, grouped ->
        GroupedQuery(assistantId, folderList, sortOrder, grouped)
    }
        .flatMapLatest { query ->
            if (!query.grouped) {
                flowOf(emptyList())
            } else {
                combine(
                    conversationRepo.getConversationSummariesOfAssistant(query.assistantId, query.sortOrder),
                    draftConversations,
                ) { conversations, drafts ->
                    buildConversationGroups(
                        folders = query.folders,
                        conversations = conversations,
                        ungroupedName = context.getString(R.string.chat_page_group_ungrouped),
                        drafts = drafts,
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // 当前助手的记忆库是否正在后台整理；没开记忆的助手即使共用的全局记忆库在整理也不显示
    val memoryDreaming: StateFlow<Boolean> = settingsStore.settingsFlow
        .map { settings -> settings.getCurrentAssistant().takeIf { it.enableMemory }?.memoryId }
        .distinctUntilChanged()
        .flatMapLatest { memoryId ->
            if (memoryId == null) flowOf(false) else memoryConsolidationScheduler.statusOf(memoryId).map { it.running }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** 全部草稿，key 为会话 id。会话列表用它给已落库会话显示行内草稿文本。 */
    val drafts: StateFlow<Map<String, ChatDraftEntry>> = draftStore.drafts

    val conversations: Flow<PagingData<ConversationListItem>> =
        combine(assistantIdFlow, _selectedFolderId, sortOrderFlow) { assistantId, folderId, sortOrder ->
            Triple(assistantId, folderId, sortOrder)
        }
            .flatMapLatest { (assistantId, folderId, sortOrder) ->
                val paging = if (folderId == null) {
                    conversationRepo.getUnfiledConversationsOfAssistantPaging(assistantId, sortOrder)
                } else {
                    conversationRepo.getConversationsOfFolderPaging(folderId, sortOrder)
                }
                paging.map { pagingData ->
                    pagingData
                        .map { ConversationListItem.Item(it) }
                        .insertSeparators<ConversationListItem.Item, ConversationListItem> { before, after ->
                            when {
                                after == null -> null
                                after.conversation.isPinned -> {
                                    if (before == null) ConversationListItem.PinnedHeader else null
                                }

                                else -> {
                                    // 日期分组跟随排序依据：按创建时间排序时以创建日期分组
                                    val afterDate = after.conversation.sortDate(sortOrder)
                                    val sameGroup = before != null &&
                                        !before.conversation.isPinned &&
                                        before.conversation.sortDate(sortOrder) == afterDate
                                    if (sameGroup) {
                                        null
                                    } else {
                                        ConversationListItem.DateHeader(
                                            date = afterDate,
                                            label = getDateLabel(afterDate),
                                            sortOrder = sortOrder,
                                        )
                                    }
                                }
                            }
                        }
                }
            }
            .cachedIn(viewModelScope)

    val scrollIndex: Int get() = savedStateHandle["scrollIndex"] ?: 0
    val scrollOffset: Int get() = savedStateHandle["scrollOffset"] ?: 0

    init {
        // 助手切换时重置文件夹筛选，回到「聊天」视图，
        // 避免继续显示上一个助手文件夹内的会话（文件夹是助手内分组）
        viewModelScope.launch {
            assistantIdFlow.collect {
                _selectedFolderId.value = null
                _collapsedGroupKeys.value = emptySet()
            }
        }
    }

    fun saveScrollPosition(index: Int, offset: Int) {
        savedStateHandle["scrollIndex"] = index
        savedStateHandle["scrollOffset"] = offset
    }

    fun selectFolder(folderId: Uuid?) {
        _selectedFolderId.value = folderId
    }

    /** 折叠或展开一个分组。 */
    fun toggleGroup(key: String) {
        _collapsedGroupKeys.update { collapsed ->
            if (key in collapsed) collapsed - key else collapsed + key
        }
    }

    fun createFolder(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val assistantId = assistantIdFlow.first()
            folderRepo.createFolder(assistantId, trimmed)
        }
    }

    fun renameFolder(folderId: Uuid, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            folderRepo.renameFolder(folderId, trimmed)
        }
    }

    /**
     * 删除文件夹。若文件夹内有正在生成回复的会话，拒绝删除并返回 false（UI 层据此提示用户）。
     */
    fun deleteFolder(folderId: Uuid): Boolean {
        if (chatService.hasGeneratingConversationInFolder(folderId)) {
            return false
        }
        viewModelScope.launch {
            // 经 ChatService 删除：会同步清空活跃 session 内存态的 folderId，避免整对象保存写回已删文件夹
            chatService.deleteFolder(folderId)
            if (_selectedFolderId.value == folderId) {
                _selectedFolderId.value = null
            }
        }
        return true
    }

    fun moveConversationToFolder(conversationId: Uuid, folderId: Uuid?) {
        viewModelScope.launch {
            // 经 ChatService 移动：活跃会话会先同步内存态，避免后续整对象保存覆盖 folder_id
            chatService.moveConversationToFolder(conversationId, folderId)
        }
    }

    fun deleteDraft(conversationId: Uuid) {
        viewModelScope.launch { draftStore.clear(conversationId) }
    }

    private fun Conversation.sortDate(sortOrder: ConversationSortOrder): LocalDate {
        val instant = when (sortOrder) {
            ConversationSortOrder.UPDATE_TIME -> updateAt
            ConversationSortOrder.CREATE_TIME -> createAt
        }
        return instant.atZone(ZoneId.systemDefault()).toLocalDate()
    }

    private fun getDateLabel(date: LocalDate): String {
        val today = LocalDate.now()
        val yesterday = today.minusDays(1)
        return when (date) {
            today -> context.getString(R.string.chat_page_today)
            yesterday -> context.getString(R.string.chat_page_yesterday)
            else -> date.toLocalString(date.year != today.year)
        }
    }

    private data class GroupedQuery(
        val assistantId: Uuid,
        val folders: List<Folder>,
        val sortOrder: ConversationSortOrder,
        val grouped: Boolean,
    )
}
