package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ChevronRight
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.FolderClosed
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.chat.ChatDraftEntry
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.Folder
import kotlin.uuid.Uuid

/** 分组列表展开后的行：文件夹组头、组内草稿，或组内的一个会话。 */
private sealed interface GroupRow {
    data class Header(val group: ConversationGroup, val expanded: Boolean) : GroupRow
    data class Draft(val draft: DraftConversationItem) : GroupRow
    data class Session(val conversation: Conversation) : GroupRow
}

private fun buildGroupRows(
    groups: List<ConversationGroup>,
    collapsedGroupKeys: Set<String>,
): List<GroupRow> = buildList {
    groups.forEach { group ->
        val expanded = group.key !in collapsedGroupKeys
        add(GroupRow.Header(group, expanded))
        if (expanded) {
            // 还没发送过的草稿排在组内会话前面
            group.drafts.forEach { draft ->
                add(GroupRow.Draft(draft))
            }
            group.conversations.forEach { conversation ->
                add(GroupRow.Session(conversation))
            }
        }
    }
}

/**
 * DSH 风格的会话列表：按文件夹分段，组头可折叠，组内会话缩进排列。
 *
 * 与文件夹标签栏的区别：一次显示全部文件夹的会话，不再按单个文件夹筛选。
 * 组头名称用文件夹自己的名称（用户自己写的），不取工作区目录名。
 *
 * @param current 当前打开的会话，用于高亮并自动滚到它所在位置。
 * @param groups 已分好组的数据，文件夹顺序即展示顺序。
 * @param collapsedGroupKeys 处于折叠状态的组键，不在集合里即展开。
 * @param onToggleGroup 折叠或展开一个组。
 * @param conversationJobs 正在生成回复的会话 id，用于行内状态点。
 * @param drafts 会话 id 到输入草稿的映射，用于行内草稿提示。
 * @param listState 列表滚动状态，抽屉里与滚动位置保存共用。
 * @param header 列表顶部固定内容（抽屉头部）。
 * @param onRenameFolder 长按组头后重命名该文件夹，仅真实文件夹提供。
 * @param onDeleteFolder 长按组头后删除该文件夹，仅真实文件夹提供。
 * @param onNewConversationInFolder 在某文件夹里新建会话，入口在真实文件夹组头名称的右侧。
 * @param onOpenDraft 打开一条草稿所在的会话。
 * @param onDeleteDraft 删除一条草稿。
 */
@Composable
fun GroupedConversationList(
    current: Conversation,
    groups: List<ConversationGroup>,
    collapsedGroupKeys: Set<String>,
    onToggleGroup: (String) -> Unit,
    conversationJobs: Collection<Uuid>,
    drafts: Map<String, ChatDraftEntry>,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    onRenameFolder: (Folder) -> Unit = {},
    onDeleteFolder: (Folder) -> Unit = {},
    onNewConversationInFolder: (Folder) -> Unit = {},
    onOpenDraft: (DraftConversationItem) -> Unit = {},
    onDeleteDraft: (Uuid) -> Unit = {},
    onClick: (Conversation) -> Unit = {},
    onDelete: (Conversation) -> Unit = {},
    onRegenerateTitle: (Conversation) -> Unit = {},
    onPin: (Conversation) -> Unit = {},
    onMoveToAssistant: (Conversation) -> Unit = {},
    onMoveToFolder: (Conversation) -> Unit = {},
) {
    val rows = remember(groups, collapsedGroupKeys) {
        buildGroupRows(groups, collapsedGroupKeys)
    }
    val headerCount = if (header != null) 1 else 0
    var hasScrolledToCurrent by remember(current.id) { mutableStateOf(false) }

    // 当前会话所在组若处于折叠状态，先展开；只做一次，之后尊重用户的折叠操作
    LaunchedEffect(current.id, rows.size, hasScrolledToCurrent) {
        if (hasScrolledToCurrent) return@LaunchedEffect
        val owner = groups.firstOrNull { group ->
            group.conversations.any { it.id == current.id } ||
                group.drafts.any { it.conversationId == current.id }
        } ?: return@LaunchedEffect
        if (owner.key in collapsedGroupKeys) {
            onToggleGroup(owner.key)
            return@LaunchedEffect
        }
        val rowIndex = rows.indexOfFirst { row ->
            when (row) {
                is GroupRow.Session -> row.conversation.id == current.id
                is GroupRow.Draft -> row.draft.conversationId == current.id
                is GroupRow.Header -> false
            }
        }
        if (rowIndex < 0) return@LaunchedEffect
        val targetIndex = rowIndex + headerCount
        val isVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == targetIndex }
        if (!isVisible) {
            listState.scrollToItem(targetIndex)
        }
        hasScrolledToCurrent = true
    }

    LazyColumn(
        state = listState,
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (header != null) {
            item(key = "header", contentType = "header") {
                header()
            }
        }

        if (groups.isEmpty()) {
            item(key = "empty", contentType = "empty") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Text(
                        text = stringResource(R.string.chat_page_no_conversations),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }

        items(
            count = rows.size,
            key = { index ->
                when (val row = rows[index]) {
                    is GroupRow.Header -> "group_${row.group.key}"
                    is GroupRow.Draft -> "draft_${row.draft.conversationId}"
                    is GroupRow.Session -> row.conversation.id.toString()
                }
            },
            contentType = { index ->
                when (rows[index]) {
                    is GroupRow.Header -> "group_header"
                    is GroupRow.Draft -> "draft"
                    is GroupRow.Session -> "session"
                }
            },
        ) { index ->
            when (val row = rows[index]) {
                is GroupRow.Header -> {
                    FolderGroupHeader(
                        group = row.group,
                        expanded = row.expanded,
                        onToggle = { onToggleGroup(row.group.key) },
                        onRenameFolder = onRenameFolder,
                        onDeleteFolder = onDeleteFolder,
                        onNewConversation = row.group.folder?.let { folder ->
                            { onNewConversationInFolder(folder) }
                        },
                        // 组与组之间多留一点距离，组内会话按 2dp 靠紧
                        modifier = Modifier
                            .animateItem()
                            .then(if (index > 0) Modifier.padding(top = 8.dp) else Modifier),
                    )
                }

                is GroupRow.Draft -> {
                    DraftConversationRow(
                        draft = row.draft,
                        onOpen = { onOpenDraft(row.draft) },
                        onDelete = { onDeleteDraft(row.draft.conversationId) },
                        // 与组内会话同样的缩进，表示从属于上方文件夹
                        modifier = Modifier
                            .animateItem()
                            .padding(start = 14.dp),
                    )
                }

                is GroupRow.Session -> {
                    ConversationItem(
                        conversation = row.conversation,
                        draft = drafts[row.conversation.id.toString()],
                        selected = row.conversation.id == current.id,
                        loading = row.conversation.id in conversationJobs,
                        contentIndent = 14.dp,
                        onClick = onClick,
                        onDelete = onDelete,
                        onRegenerateTitle = onRegenerateTitle,
                        onPin = onPin,
                        onMoveToAssistant = onMoveToAssistant,
                        onMoveToFolder = onMoveToFolder,
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

/**
 * 组头：文件夹图标、文件夹名、折叠箭头。
 * 点一下折叠或展开；长按真实文件夹弹出重命名与删除。
 * 真实文件夹的名称右侧还有新建会话入口，未归类段没有长按菜单，也没有新建入口。
 */
@Composable
private fun FolderGroupHeader(
    group: ConversationGroup,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRenameFolder: (Folder) -> Unit,
    onDeleteFolder: (Folder) -> Unit,
    onNewConversation: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val folder = group.folder
    var menuExpanded by remember(group.key) { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        label = "groupArrow",
    )

    Box(modifier = modifier) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .combinedClickable(
                    onClick = onToggle,
                    onLongClick = { if (folder != null) menuExpanded = true },
                ),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (expanded) HugeIcons.FolderOpen else HugeIcons.FolderClosed,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onNewConversation != null) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onNewConversation),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = HugeIcons.MessageAdd01,
                            contentDescription = stringResource(
                                R.string.chat_page_new_chat_in_folder,
                                group.name,
                            ),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Icon(
                    imageVector = HugeIcons.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier
                        .size(14.dp)
                        .rotate(arrowRotation),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            folder?.let { target ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_page_rename)) },
                    onClick = {
                        menuExpanded = false
                        onRenameFolder(target)
                    },
                    leadingIcon = { Icon(HugeIcons.PencilEdit01, null) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_page_delete)) },
                    onClick = {
                        menuExpanded = false
                        onDeleteFolder(target)
                    },
                    leadingIcon = { Icon(HugeIcons.Delete01, null) },
                )
            }
        }
    }
}
