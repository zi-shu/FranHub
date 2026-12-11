package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.Folder

/** 未归类分组在折叠状态里的键。文件夹分组用文件夹 id 的字符串作键。 */
const val UNGROUPED_GROUP_KEY = "ungrouped"

/**
 * 分组列表里的一个文件夹段。
 *
 * @property folder 对应的文件夹；null 表示「未归类」段，该段不能重命名或删除。
 * @property name 组头显示的名称。文件夹段用用户自己写的文件夹名，未归类段用界面文案。
 * @property conversations 段内会话，顺序沿用数据源顺序（置顶在前，其余按排序方式）。
 * @property drafts 段内还没发送过消息的新会话草稿，排在会话前面。
 */
data class ConversationGroup(
    val folder: Folder?,
    val name: String,
    val conversations: List<Conversation>,
    val drafts: List<DraftConversationItem> = emptyList(),
) {
    val key: String get() = folder?.id?.toString() ?: UNGROUPED_GROUP_KEY
}

/**
 * 把会话按文件夹分段。
 *
 * 规则：
 * 1. 文件夹段顺序沿用 [folders] 的顺序（仓库已按 sort_index、create_at 排好）。
 * 2. 没有会话的文件夹照样成段，保证文件夹结构可见。
 * 3. folderId 为空、或指向已删除文件夹的会话，全部归到最后的未归类段。
 * 4. 草稿按同样的规则跟会话一起归段；未归类段没有会话也没有草稿时不出现。
 *
 * @param folders 当前助手的文件夹，顺序即展示顺序。
 * @param conversations 当前助手的全部会话摘要，顺序即段内顺序。
 * @param ungroupedName 未归类段组头的文案。
 * @param drafts 当前助手还没落库的新会话草稿。
 * @return 文件夹段加可选的未归类段。
 */
fun buildConversationGroups(
    folders: List<Folder>,
    conversations: List<Conversation>,
    ungroupedName: String,
    drafts: List<DraftConversationItem> = emptyList(),
): List<ConversationGroup> {
    val byFolder = conversations.groupBy { it.folderId }
    val draftsByFolder = drafts.groupBy { it.folderId }
    val knownFolderIds = folders.mapTo(HashSet()) { it.id }

    val folderGroups = folders.map { folder ->
        ConversationGroup(
            folder = folder,
            name = folder.name,
            conversations = byFolder[folder.id].orEmpty(),
            drafts = draftsByFolder[folder.id].orEmpty(),
        )
    }

    val ungrouped = conversations.filter { conversation ->
        conversation.folderId == null || conversation.folderId !in knownFolderIds
    }
    val ungroupedDrafts = drafts.filter { draft ->
        draft.folderId == null || draft.folderId !in knownFolderIds
    }

    return if (ungrouped.isEmpty() && ungroupedDrafts.isEmpty()) {
        folderGroups
    } else {
        folderGroups + ConversationGroup(
            folder = null,
            name = ungroupedName,
            conversations = ungrouped,
            drafts = ungroupedDrafts,
        )
    }
}
