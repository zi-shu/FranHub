package me.rerere.rikkahub.ui.pages.extensions.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Scissor01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.ui.components.RikkaConfirmDialog

/** 新建文件夹与重命名共用的名字输入框: 空名字和带斜杠的名字都不允许提交。 */
@Composable
internal fun WorkspaceEntryNameDialog(
    title: String,
    label: String,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    val trimmed = name.trim()
    val invalid = trimmed.isEmpty() || trimmed.contains('/') || trimmed.contains('\\') ||
        trimmed == "." || trimmed == ".."

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(label) },
                singleLine = true,
                isError = name.isNotEmpty() && invalid,
                supportingText = if (name.isNotEmpty() && invalid) {
                    { Text(stringResource(R.string.workspace_detail_name_invalid)) }
                } else null,
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(trimmed) }, enabled = !invalid) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

/** 批量删除的二次确认。 */
@Composable
internal fun WorkspaceDeleteManyDialog(
    count: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    RikkaConfirmDialog(
        show = true,
        title = stringResource(R.string.workspace_detail_delete_items, count),
        confirmText = stringResource(R.string.common_delete),
        dismissText = stringResource(R.string.common_cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    ) {
        Text(stringResource(R.string.workspace_detail_delete_items_confirm, count))
    }
}

/**
 * 用 root 删除的确认。
 *
 * 这条路径绕过普通删除的权限限制, 也会删掉挂载点以外的系统目录, 因此单独确认并写清不可撤销。
 */
@Composable
internal fun WorkspaceRootDeleteDialog(
    path: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    RikkaConfirmDialog(
        show = true,
        title = stringResource(R.string.workspace_delete_use_root),
        confirmText = stringResource(R.string.workspace_delete_use_root),
        dismissText = stringResource(R.string.common_cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    ) {
        Text(stringResource(R.string.workspace_detail_root_delete_confirm, path))
    }
}

/** 批量操作的结果, 例如粘贴与批量删除。 */
@Composable
internal fun WorkspaceResultDialog(
    message: String,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workspace_detail_operation_result)) },
        text = { Text(message, modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_confirm))
            }
        },
    )
}

/** 剪贴板状态条: 显示待粘贴的数量和移动/复制意图, 提供粘贴与清空。 */
@Composable
internal fun WorkspaceClipboardBar(
    clipboard: WorkspaceClipboard,
    pasting: Boolean,
    onPaste: () -> Unit,
    onClear: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (clipboard.isMove) HugeIcons.Scissor01 else HugeIcons.Copy01,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = stringResource(
                    if (clipboard.isMove) {
                        R.string.workspace_detail_clipboard_cut
                    } else {
                        R.string.workspace_detail_clipboard_copy
                    },
                    clipboard.paths.size,
                ),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onPaste, enabled = !pasting) {
                Text(stringResource(R.string.workspace_detail_paste))
            }
            IconButton(onClick = onClear) {
                Icon(
                    imageVector = HugeIcons.Cancel01,
                    contentDescription = stringResource(R.string.workspace_detail_clear_clipboard),
                )
            }
        }
    }
}

/** 导出与粘贴共用的一条进度条。 */
@Composable
internal fun WorkspaceOperationProgressCard(
    text: String,
    completed: Int,
    total: Int,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = CustomColors.listItemColors.containerColor,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
            )
            LinearWavyProgressIndicator(
                progress = { if (total > 0) completed.toFloat() / total else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
