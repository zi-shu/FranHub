package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.content.Intent
import android.os.Build
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingToolbarDefaults.ScreenOffset
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Alert02
import me.rerere.hugeicons.stroke.ArrowTurnBackward
import me.rerere.hugeicons.stroke.Bash
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.CheckList
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.File02
import me.rerere.hugeicons.stroke.FileEdit
import me.rerere.hugeicons.stroke.FileExport
import me.rerere.hugeicons.stroke.FileImport
import me.rerere.hugeicons.stroke.FileView
import me.rerere.hugeicons.stroke.CloudServer
import me.rerere.hugeicons.stroke.FingerPrint
import me.rerere.hugeicons.stroke.FolderAdd
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderOpen
import me.rerere.hugeicons.stroke.PencilEdit01
import me.rerere.hugeicons.stroke.Refresh01
import me.rerere.hugeicons.stroke.Route01
import me.rerere.hugeicons.stroke.Scissor01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.hugeicons.stroke.Share08
import me.rerere.hugeicons.stroke.Shield01
import me.rerere.hugeicons.stroke.Tag01
import me.rerere.hugeicons.stroke.Tick01
import me.rerere.hugeicons.stroke.Wrench01
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.tools.WorkspaceFileWriteToolNames
import me.rerere.rikkahub.data.ai.tools.resolveWorkspaceToolApproval
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.WorkspaceStorageMount
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.ai.ExtensionEmptyState
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.CardGroupIcon
import me.rerere.rikkahub.ui.components.ui.CardGroupValue
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceButtons
import me.rerere.rikkahub.ui.components.ui.ConnectedChoiceLabel
import me.rerere.rikkahub.ui.components.ui.ImagePreviewDialog
import me.rerere.rikkahub.ui.components.ui.ItemAction
import me.rerere.rikkahub.ui.components.ui.ItemActionMenu
import me.rerere.rikkahub.ui.components.ui.PagerTab
import me.rerere.rikkahub.ui.components.ui.PagerTabs
import me.rerere.rikkahub.ui.components.ui.cardGroupItemShape
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.fileSizeToString
import me.rerere.rikkahub.utils.writeClipboardText
import me.rerere.ui.components.RikkaConfirmDialog
import me.rerere.workspace.RootfsInstallProgress
import me.rerere.workspace.RootfsInstallStage
import me.rerere.workspace.WorkspaceDeleteFailure
import me.rerere.workspace.WorkspaceFileEntry
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.workspace.WorkspaceStorageArea
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf
import java.io.File
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ListItem
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import me.rerere.ai.provider.ModelType
import me.rerere.rikkahub.data.ai.subagent.SubagentConfig
import me.rerere.rikkahub.ui.context.LocalSettings
import kotlin.math.roundToInt

private enum class WorkspaceDetailTab(
    override val icon: ImageVector,
    @param:StringRes private val labelRes: Int,
) : PagerTab {
    BASIC(HugeIcons.Settings03, R.string.workspace_detail_tab_basic),
    FILES(HugeIcons.File02, R.string.workspace_detail_tab_files);

    override val label: String
        @Composable get() = stringResource(labelRes)
}

@Composable
fun WorkspaceDetailPage(id: String) {
    val navController = LocalNavController.current
    val vm: WorkspaceDetailVM = koinViewModel(parameters = { parametersOf(id) })
    val state by vm.state.collectAsStateWithLifecycle()
    val installProgress by vm.installProgress.collectAsStateWithLifecycle()
    val installError by vm.installError.collectAsStateWithLifecycle()
    val settingsError by vm.settingsError.collectAsStateWithLifecycle()
    val pagerState = rememberPagerState { WorkspaceDetailTab.entries.size }
    var deleteTarget by remember { mutableStateOf<WorkspaceFileEntry?>(null) }
    var newFolderRequested by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<WorkspaceFileEntry?>(null) }
    var rootDeleteTarget by remember { mutableStateOf<WorkspaceFileEntry?>(null) }
    var showInstallDialog by remember { mutableStateOf(false) }
    var previewImageUri by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val fileName = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex >= 0) cursor.getString(nameIndex) else null
            } else null
        } ?: uri.lastPathSegment ?: "imported_file"
        val inputStream = context.contentResolver.openInputStream(uri) ?: return@rememberLauncherForActivityResult
        vm.importFile(inputStream, fileName)
    }
    var exportTarget by remember { mutableStateOf<WorkspaceFileEntry?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*"),
    ) { uri ->
        val entry = exportTarget.also { exportTarget = null } ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        vm.exportFile(entry, uri, context.contentResolver)
    }
    var pendingExportSelectionExit by remember { mutableStateOf<(() -> Unit)?>(null) }
    val directoryExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        val exitSelection = pendingExportSelectionExit
        pendingExportSelectionExit = null
        vm.exportFilesToDirectory(uri, context.contentResolver)
        if (uri != null) exitSelection?.invoke()
    }

    val onFilesTab = pagerState.currentPage == WorkspaceDetailTab.FILES.ordinal

    BackHandler(enabled = onFilesTab && state.path.isNotBlank()) {
        vm.goUp()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.workspace?.name ?: stringResource(R.string.workspace_detail_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = { BackButton() },
                actions = {
                    if (onFilesTab) {
                        IconButton(onClick = { newFolderRequested = true }) {
                            Icon(
                                HugeIcons.FolderAdd,
                                contentDescription = stringResource(R.string.workspace_detail_new_folder),
                            )
                        }
                        IconButton(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                            Icon(
                                HugeIcons.FileImport,
                                contentDescription = stringResource(R.string.workspace_detail_import_file),
                            )
                        }
                    }
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(HugeIcons.Refresh01, contentDescription = null)
                    }
                    if (state.workspace?.supportsTerminal() == true) {
                        IconButton(onClick = { navController.navigate(Screen.WorkspaceTerminal(id)) }) {
                            Icon(HugeIcons.ComputerTerminal01, contentDescription = null)
                        }
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            PagerTabs(
                pagerState = pagerState,
                tabs = WorkspaceDetailTab.entries,
                modifier = Modifier.padding(vertical = 4.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
            )

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) { page ->
                when (WorkspaceDetailTab.entries[page]) {
                    WorkspaceDetailTab.BASIC -> WorkspaceBasicPage(
                        workspace = state.workspace,
                        installProgress = installProgress,
                        onInstallRootfs = { showInstallDialog = true },
                        onToolApprovalChange = vm::setToolApproval,
                        onSubagentConfigChange = vm::setSubagentConfig,
                        onShellCompatibilityModeChange = vm::setShellCompatibilityMode,
                        onStorageMountsChange = vm::setStorageMounts,
                        onEditSsh = { navController.navigate(Screen.WorkspaceSshEditor(id)) },
                    )

                    WorkspaceDetailTab.FILES -> WorkspaceFilesPage(
                        state = state,
                        isActive = onFilesTab,
                        clipboard = state.clipboard,
                        pasting = state.pasting,
                        pasteCompleted = state.pasteCompleted,
                        pasteTotal = state.pasteTotal,
                        canRootDelete = state.workspace?.capabilities()?.rootfs == true &&
                            state.workspace?.shellStatus == WorkspaceShellStatus.READY.name,
                        onSelectArea = vm::selectArea,
                        onGoUp = vm::goUp,
                        onNavigate = vm::navigateTo,
                        onResolveImage = { entry, area -> vm.resolveImageFile(entry, area) },
                        onOpen = { entry ->
                            when {
                                entry.isDirectory -> vm.open(entry)

                                entry.name.substringAfterLast('.').equals("svg", ignoreCase = true) ->
                                    navController.navigate(
                                        Screen.WorkspaceFileEditor(id, state.area.name, entry.path)
                                    )

                                else -> when (entry.detectFileType()) {
                                    WorkspaceFileType.TEXT -> navController.navigate(
                                        Screen.WorkspaceFileEditor(id, state.area.name, entry.path)
                                    )

                                    WorkspaceFileType.IMAGE -> vm.exportToCacheFile(entry, context.cacheDir) { file ->
                                        // 传绝对路径 (而非 content:// URI): Coil 可直接加载,
                                        // 预览弹窗的保存按钮 saveMessageImage 只认 "/" 开头路径, content URI 会报错
                                        previewImageUri = file.absolutePath
                                    }

                                    WorkspaceFileType.OTHER -> vm.exportToCacheFile(entry, context.cacheDir) { file ->
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            file,
                                        )
                                        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                                            file.extension.lowercase()
                                        ) ?: "*/*"
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(uri, mime)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        runCatching {
                                            context.startActivity(Intent.createChooser(intent, null))
                                        }
                                    }
                                }
                            }
                        },
                        onDelete = { deleteTarget = it },
                        onDeleteMany = { entries -> vm.deleteEntries(entries) },
                        onRootDelete = { rootDeleteTarget = it },
                        onRename = { renameTarget = it },
                        onCopy = vm::copyToClipboard,
                        onCut = vm::cutToClipboard,
                        onPaste = vm::pasteClipboard,
                        onClearClipboard = vm::clearClipboard,
                        onBatchExport = { entries, onStarted ->
                            if (vm.prepareBatchExport(entries)) {
                                pendingExportSelectionExit = onStarted
                                directoryExportLauncher.launch(null)
                            }
                        },
                        onExport = { entry ->
                            exportTarget = entry
                            exportLauncher.launch(entry.name)
                        },
                        onShare = { entry ->
                            vm.exportToCacheFile(entry, context.cacheDir) { file ->
                                val uri = FileProvider.getUriForFile(
                                    context,
                                    "${context.packageName}.fileprovider",
                                    file,
                                )
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "application/octet-stream"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, null))
                            }
                        },
                    )
                }
            }
        }
    }

    state.exportResult?.let { result ->
        AlertDialog(
            onDismissRequest = vm::dismissExportResult,
            title = { Text("导出结果") },
            text = { Text(result, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = vm::dismissExportResult) { Text(stringResource(R.string.common_confirm)) }
            },
        )
    }

    state.workspace?.let { workspace ->
        if (showInstallDialog) {
            InstallRootfsDialog(
                workspace = workspace,
                onDismiss = { showInstallDialog = false },
                onConfirm = { url ->
                    vm.installRootfs(url)
                    showInstallDialog = false
                },
            )
        }
    }

    installError?.let { message ->
        AlertDialog(
            onDismissRequest = vm::dismissInstallError,
            title = { Text(stringResource(R.string.workspace_detail_rootfs_install_failed)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = vm::dismissInstallError) {
                    Text(stringResource(R.string.common_confirm))
                }
            },
        )
    }

    settingsError?.let { message ->
        AlertDialog(
            onDismissRequest = vm::dismissSettingsError,
            title = { Text(stringResource(R.string.workspace_detail_settings_save_failed)) },
            text = { Text(message.ifBlank { stringResource(R.string.workspace_detail_settings_save_failed) }) },
            confirmButton = {
                TextButton(onClick = vm::dismissSettingsError) {
                    Text(stringResource(R.string.common_confirm))
                }
            },
        )
    }

    previewImageUri?.let { uri ->
        ImagePreviewDialog(
            images = listOf(uri),
            onDismissRequest = { previewImageUri = null },
        )
    }

    deleteTarget?.let { entry ->
        RikkaConfirmDialog(
            show = true,
            title = if (entry.isDirectory) stringResource(R.string.workspace_detail_delete_directory) else stringResource(R.string.workspace_detail_delete_file),
            confirmText = stringResource(R.string.common_delete),
            dismissText = stringResource(R.string.common_cancel),
            onConfirm = {
                vm.delete(entry)
                deleteTarget = null
            },
            onDismiss = { deleteTarget = null },
        ) {
            Text(stringResource(R.string.workspace_detail_will_delete, entry.path))
        }
    }

    state.deleteFailure?.let { failure ->
        AlertDialog(
            onDismissRequest = vm::dismissDeleteFailure,
            title = { Text(stringResource(R.string.workspace_delete_failed_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(deleteFailureText(failure))
                    state.deleteFailurePath?.takeIf { it.isNotBlank() }?.let { path ->
                        Text(stringResource(R.string.workspace_delete_failed_path, path))
                    }
                    state.deleteFailureDetail?.takeIf { it.isNotBlank() }?.let { detail ->
                        Text(
                            text = stringResource(R.string.workspace_delete_failed_detail, detail),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.deleteFailureCanUseRoot) {
                        Text(
                            text = stringResource(R.string.workspace_delete_root_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                if (state.deleteFailureCanUseRoot) {
                    TextButton(onClick = vm::confirmRootDelete) {
                        Text(stringResource(R.string.workspace_delete_use_root))
                    }
                } else {
                    TextButton(onClick = vm::dismissDeleteFailure) {
                        Text(stringResource(R.string.common_confirm))
                    }
                }
            },
            dismissButton = if (state.deleteFailureCanUseRoot) {
                {
                    TextButton(onClick = vm::dismissDeleteFailure) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            } else {
                null
            },
        )
    }

    if (newFolderRequested) {
        WorkspaceEntryNameDialog(
            title = stringResource(R.string.workspace_detail_new_folder),
            label = stringResource(R.string.workspace_detail_new_folder_name),
            initialName = "",
            onDismiss = { newFolderRequested = false },
            onConfirm = { name ->
                vm.createDirectory(name)
                newFolderRequested = false
            },
        )
    }

    renameTarget?.let { entry ->
        WorkspaceEntryNameDialog(
            title = stringResource(R.string.workspace_detail_rename),
            label = stringResource(R.string.workspace_detail_rename_name),
            initialName = entry.name,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                vm.renameEntry(entry, name)
                renameTarget = null
            },
        )
    }

    rootDeleteTarget?.let { entry ->
        WorkspaceRootDeleteDialog(
            path = entry.path,
            onDismiss = { rootDeleteTarget = null },
            onConfirm = {
                vm.delete(entry, forceRoot = true)
                rootDeleteTarget = null
            },
        )
    }

    state.operationResult?.let { message ->
        WorkspaceResultDialog(message = message, onDismiss = vm::dismissOperationResult)
    }
}

/** 删除失败原因转成一句人话。 */
@Composable
private fun deleteFailureText(failure: WorkspaceDeleteFailure): String = when (failure) {
    WorkspaceDeleteFailure.INVALID_PATH -> stringResource(R.string.workspace_delete_failed_invalid_path)
    WorkspaceDeleteFailure.NOT_FOUND -> stringResource(R.string.workspace_delete_failed_not_found)
    WorkspaceDeleteFailure.NEED_RECURSIVE -> stringResource(R.string.workspace_delete_failed_need_recursive)
    WorkspaceDeleteFailure.PERMISSION_DENIED -> stringResource(R.string.workspace_delete_failed_permission)
    WorkspaceDeleteFailure.ROOT_UNSUPPORTED -> stringResource(R.string.workspace_delete_failed_root_unsupported)
    WorkspaceDeleteFailure.READ_ONLY -> stringResource(R.string.workspace_delete_failed_read_only)
    WorkspaceDeleteFailure.NOT_EMPTY -> stringResource(R.string.workspace_delete_failed_not_empty)
    WorkspaceDeleteFailure.BUSY -> stringResource(R.string.workspace_delete_failed_busy)
    WorkspaceDeleteFailure.NAME_TOO_LONG -> stringResource(R.string.workspace_delete_failed_name_too_long)
    WorkspaceDeleteFailure.IO -> stringResource(R.string.workspace_delete_failed_io)
    WorkspaceDeleteFailure.UNKNOWN -> stringResource(R.string.workspace_delete_failed_unknown)
}

@Composable
private fun WorkspaceBasicPage(
    workspace: WorkspaceEntity?,
    installProgress: RootfsInstallProgress?,
    onInstallRootfs: () -> Unit,
    onToolApprovalChange: (String, Boolean) -> Unit,
    onSubagentConfigChange: (SubagentConfig) -> Unit,
    onShellCompatibilityModeChange: (Boolean) -> Unit,
    onStorageMountsChange: (List<WorkspaceStorageMount>) -> Unit,
    onEditSsh: () -> Unit,
) {
    val shellStatus = workspace?.shellStatus
    // 加载完成前按本地工作区展示
    val hasRootfs = workspace?.capabilities()?.rootfs ?: true
    val installing = installProgress != null || shellStatus == WorkspaceShellStatus.INSTALLING.name
    val rootfsReady = shellStatus == WorkspaceShellStatus.READY.name
    val installButtonText = when {
        installing -> stringResource(R.string.workspace_detail_installing)
        rootfsReady -> stringResource(R.string.workspace_detail_reinstall_rootfs)
        else -> stringResource(R.string.workspace_detail_install_rootfs)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            CardGroup(
                title = { Text(stringResource(R.string.workspace_detail_workspace_info)) },
            ) {
                item(
                    headlineContent = { Text(stringResource(R.string.workspace_detail_name)) },
                    supportingContent = {
                        Text(workspace?.name ?: stringResource(R.string.workspace_detail_loading))
                    },
                    leadingContent = { CardGroupIcon(HugeIcons.Tag01) },
                )
                if (hasRootfs) {
                    item(
                        headlineContent = { Text(stringResource(R.string.workspace_detail_shell_status)) },
                        leadingContent = { CardGroupIcon(HugeIcons.ComputerTerminal01) },
                        trailingContent = { ShellStatusBadge(shellStatus) },
                    )
                }
            }
        }

        if (workspace?.isSsh() == true) {
            item {
                SshConnectionCard(workspace = workspace, onEdit = onEditSsh)
            }
        }
        if (hasRootfs) {
            item {
                CardGroup(
                    title = { Text(stringResource(R.string.workspace_detail_enable_shell)) },
                ) {
                    formItem(
                        headlineContent = { Text(stringResource(R.string.workspace_detail_area_rootfs)) },
                        supportingContent = { Text(stringResource(R.string.workspace_detail_enable_shell_desc)) },
                        leadingContent = { CardGroupIcon(HugeIcons.Bash) },
                    ) {
                        Button(
                            onClick = onInstallRootfs,
                            enabled = workspace != null && !installing,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(
                                imageVector = HugeIcons.Bash,
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(installButtonText)
                        }
                        installProgress?.let { RootfsProgress(it) }
                    }
                    switchItem(
                        checked = workspace?.shellCompatibilityMode ?: false,
                        onCheckedChange = onShellCompatibilityModeChange,
                        enabled = workspace != null,
                        supportingContent = {
                            Text(stringResource(R.string.workspace_detail_compatibility_mode_desc))
                        },
                        leadingContent = { CardGroupIcon(HugeIcons.Wrench01) },
                        headlineContent = { Text(stringResource(R.string.workspace_detail_compatibility_mode)) },
                    )
                }
            }
            item {
                WorkspaceStorageMountCard(
                    workspace = workspace,
                    onMountsChange = onStorageMountsChange,
                )
            }
        }

        item {
            WorkspaceToolApprovalCard(
                workspace = workspace,
                onToolApprovalChange = onToolApprovalChange,
            )
        }

        item {
            WorkspaceSubagentCard(
                workspace = workspace,
                onConfigChange = onSubagentConfigChange,
            )
        }
    }
}

@Composable
private fun SshConnectionCard(
    workspace: WorkspaceEntity,
    onEdit: () -> Unit,
) {
    val settings = workspace.sshSettings()
    CardGroup(title = { Text(stringResource(R.string.workspace_detail_ssh_connection)) }) {
        item(
            leadingContent = { CardGroupIcon(HugeIcons.CloudServer) },
            headlineContent = { Text(stringResource(R.string.workspace_detail_ssh_address)) },
            supportingContent = {
                Text(settings?.let { "${it.username}@${it.host}:${it.port}" } ?: stringResource(R.string.workspace_detail_ssh_config_missing))
            },
        )
        settings?.jumpHost?.let { jump ->
            item(
                leadingContent = { CardGroupIcon(HugeIcons.Route01) },
                headlineContent = { Text(stringResource(R.string.workspace_ssh_editor_jump_host)) },
                supportingContent = { Text("${jump.username}@${jump.host}:${jump.port}") },
            )
        }
        item(
            leadingContent = { CardGroupIcon(HugeIcons.Folder01) },
            headlineContent = { Text(stringResource(R.string.workspace_detail_ssh_remote_dir)) },
            supportingContent = { Text(settings?.remoteDir ?: "-") },
        )
        item(
            leadingContent = { CardGroupIcon(HugeIcons.FingerPrint) },
            headlineContent = { Text(stringResource(R.string.workspace_detail_ssh_host_key)) },
            supportingContent = {
                val hostKey = settings?.hostKey
                Text(
                    text = hostKey?.let { "${it.type}\n${it.fingerprint}" } ?: stringResource(R.string.workspace_detail_ssh_host_key_unconfirmed),
                    fontFamily = if (hostKey != null) FontFamily.Monospace else null,
                )
            },
        )
        item(
            onClick = onEdit,
            leadingContent = { CardGroupIcon(HugeIcons.PencilEdit01) },
            headlineContent = { Text(stringResource(R.string.workspace_detail_ssh_edit)) },
            supportingContent = { Text(stringResource(R.string.workspace_detail_ssh_edit_desc)) },
        )
    }
}

// Shell 状态标签，就绪和出错用不同的底色区分
@Composable
private fun ShellStatusBadge(status: String?) {
    val colorScheme = MaterialTheme.colorScheme
    val (containerColor, contentColor) = when (status) {
        WorkspaceShellStatus.READY.name -> colorScheme.primaryContainer to colorScheme.onPrimaryContainer
        WorkspaceShellStatus.BROKEN.name -> colorScheme.errorContainer to colorScheme.onErrorContainer
        else -> colorScheme.secondaryContainer to colorScheme.onSecondaryContainer
    }
    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Text(
            text = status?.toShellStatusLabel() ?: "-",
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}

@Composable
private fun WorkspaceToolApprovalCard(
    workspace: WorkspaceEntity?,
    onToolApprovalChange: (String, Boolean) -> Unit,
) {
    val overrides = workspace?.toolApprovalOverrides().orEmpty()
    val fileWriteTools = workspace?.capabilities()?.fileWriteTools ?: true
    val tools = workspaceToolApprovalItems().filter { (toolName) ->
        fileWriteTools || toolName !in WorkspaceFileWriteToolNames
    }

    CardGroup(
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.workspace_detail_tool_approval))
                Text(
                    text = stringResource(R.string.workspace_detail_tool_approval_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) {
        tools.forEach { (toolName, label, icon) ->
            switchItem(
                checked = resolveWorkspaceToolApproval(toolName, overrides),
                onCheckedChange = { onToolApprovalChange(toolName, it) },
                enabled = workspace != null,
                supportingContent = {
                    Text(
                        text = toolName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingContent = { CardGroupIcon(icon) },
                headlineContent = { Text(label) },
            )
        }
    }
}

/**
 * 子智能体设置。配置存在工作区上, 与主代理的审批开关分开。
 * 关闭时不出派发工具, 子代理不会跑起来。
 */
@Composable
private fun WorkspaceSubagentCard(
    workspace: WorkspaceEntity?,
    onConfigChange: (SubagentConfig) -> Unit,
) {
    val config = workspace?.subagentConfig()?.normalized() ?: SubagentConfig.DEFAULT
    val settings = LocalSettings.current
    var showModelPicker by remember { mutableStateOf(false) }
    val models = remember(settings.providers) {
        settings.providers.flatMap { provider -> provider.models }.filter { it.type == ModelType.CHAT }
    }
    val modelLabel = config.modelId
        ?.let { id -> models.firstOrNull { it.id == id }?.displayName }
        ?: stringResource(R.string.subagent_setting_model_follow)

    CardGroup(
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.subagent_setting_title))
                Text(
                    text = stringResource(R.string.subagent_setting_enabled_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    ) {
        switchItem(
            checked = config.enabled,
            onCheckedChange = { onConfigChange(config.copy(enabled = it)) },
            enabled = workspace != null,
            headlineContent = { Text(stringResource(R.string.subagent_setting_enabled)) },
        )

        if (config.enabled) {
            formItem(
                headlineContent = { Text(stringResource(R.string.subagent_setting_concurrency)) },
                supportingContent = { Text(stringResource(R.string.subagent_setting_concurrency_desc)) },
                trailingContent = { CardGroupValue(config.maxConcurrency.toString()) },
            ) {
                Slider(
                    value = config.maxConcurrency.toFloat(),
                    onValueChange = { onConfigChange(config.copy(maxConcurrency = it.roundToInt())) },
                    valueRange = SubagentConfig.MIN_CONCURRENCY.toFloat()..SubagentConfig.MAX_CONCURRENCY.toFloat(),
                    steps = SubagentConfig.MAX_CONCURRENCY - SubagentConfig.MIN_CONCURRENCY - 1,
                )
            }

            formItem(
                headlineContent = { Text(stringResource(R.string.subagent_setting_timeout)) },
                trailingContent = { CardGroupValue("${config.timeoutMs / 60_000} min") },
            ) {
                Slider(
                    value = (config.timeoutMs / 60_000L).toFloat(),
                    onValueChange = {
                        onConfigChange(
                            config.copy(timeoutMs = it.roundToInt().coerceAtLeast(1) * 60_000L)
                        )
                    },
                    valueRange = 1f..60f,
                    steps = 58,
                )
            }

            item(
                onClick = { showModelPicker = true },
                headlineContent = { Text(stringResource(R.string.subagent_setting_model)) },
                trailingContent = { CardGroupValue(modelLabel) },
            )

            switchItem(
                checked = config.allowRead,
                onCheckedChange = { onConfigChange(config.copy(allowRead = it)) },
                headlineContent = { Text(stringResource(R.string.subagent_setting_read)) },
            )
            switchItem(
                checked = config.allowWrite,
                onCheckedChange = { onConfigChange(config.copy(allowWrite = it)) },
                headlineContent = { Text(stringResource(R.string.subagent_setting_write)) },
            )
            switchItem(
                checked = config.allowEdit,
                onCheckedChange = { onConfigChange(config.copy(allowEdit = it)) },
                headlineContent = { Text(stringResource(R.string.subagent_setting_edit)) },
            )
            switchItem(
                checked = config.allowShell,
                onCheckedChange = { onConfigChange(config.copy(allowShell = it)) },
                headlineContent = { Text(stringResource(R.string.subagent_setting_shell)) },
            )
        }
    }

    if (showModelPicker) {
        ModalBottomSheet(onDismissRequest = { showModelPicker = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.subagent_setting_model),
                    style = MaterialTheme.typography.titleLarge,
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.subagent_setting_model_follow)) },
                    modifier = Modifier.clickable {
                        onConfigChange(config.copy(modelId = null))
                        showModelPicker = false
                    },
                )
                models.forEach { model ->
                    ListItem(
                        headlineContent = { Text(model.displayName) },
                        supportingContent = { Text(model.modelId) },
                        modifier = Modifier.clickable {
                            onConfigChange(config.copy(modelId = model.id))
                            showModelPicker = false
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun workspaceToolApprovalItems() = listOf(
    Triple("workspace_read_file", stringResource(R.string.workspace_detail_tool_read_file), HugeIcons.FileView),
    Triple("workspace_write_file", stringResource(R.string.workspace_detail_tool_write_file), HugeIcons.PencilEdit01),
    Triple("workspace_edit_file", stringResource(R.string.workspace_detail_tool_edit_file), HugeIcons.FileEdit),
    Triple("workspace_shell", stringResource(R.string.workspace_detail_tool_shell), HugeIcons.ComputerTerminal01),
)

@Composable
private fun RootfsProgress(progress: RootfsInstallProgress) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val fraction = progress.totalBytes?.takeIf { it > 0 }?.let {
            (progress.bytesRead.toFloat() / it).coerceIn(0f, 1f)
        }
        if (fraction != null && progress.stage == RootfsInstallStage.DOWNLOADING) {
            LinearWavyProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Text(
            text = when (progress.stage) {
                RootfsInstallStage.DOWNLOADING -> {
                    val total = progress.totalBytes?.let { " / ${it.fileSizeToString()}" }.orEmpty()
                    stringResource(R.string.workspace_detail_downloading, progress.bytesRead.fileSizeToString(), total)
                }

                RootfsInstallStage.EXTRACTING -> {
                    val entry = progress.currentEntry?.let { " · $it" }.orEmpty()
                    stringResource(R.string.workspace_detail_extracting, progress.entriesExtracted, entry)
                }

                RootfsInstallStage.INSTALLED -> stringResource(R.string.workspace_detail_install_complete)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun InstallRootfsDialog(
    workspace: WorkspaceEntity,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var url by rememberSaveable(workspace.id) { mutableStateOf(DEFAULT_ROOTFS_URL) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workspace_detail_install_rootfs)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.workspace_detail_install_rootfs_desc, workspace.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.workspace_detail_download_url)) },
                    maxLines = 5,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(url.trim()) },
                enabled = url.isNotBlank(),
            ) {
                Text(stringResource(R.string.common_install))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun WorkspaceFilesPage(
    state: WorkspaceDetailState,
    isActive: Boolean,
    clipboard: WorkspaceClipboard?,
    pasting: Boolean,
    pasteCompleted: Int,
    pasteTotal: Int,
    canRootDelete: Boolean,
    onSelectArea: (WorkspaceStorageArea) -> Unit,
    onGoUp: () -> Unit,
    onNavigate: (String) -> Unit,
    onResolveImage: suspend (WorkspaceFileEntry, WorkspaceStorageArea) -> File?,
    onOpen: (WorkspaceFileEntry) -> Unit,
    onDelete: (WorkspaceFileEntry) -> Unit,
    onDeleteMany: (List<WorkspaceFileEntry>) -> Unit,
    onRootDelete: (WorkspaceFileEntry) -> Unit,
    onRename: (WorkspaceFileEntry) -> Unit,
    onCopy: (List<WorkspaceFileEntry>) -> Unit,
    onCut: (List<WorkspaceFileEntry>) -> Unit,
    onPaste: () -> Unit,
    onClearClipboard: () -> Unit,
    onExport: (WorkspaceFileEntry) -> Unit,
    onBatchExport: (List<WorkspaceFileEntry>, onStarted: () -> Unit) -> Unit,
    onShare: (WorkspaceFileEntry) -> Unit,
) {
    var selecting by remember(state.area, state.path) { mutableStateOf(false) }
    var selectedPaths by remember(state.area, state.path) { mutableStateOf(emptySet<String>()) }
    var deleteManyTarget by remember(state.area, state.path) { mutableStateOf<List<WorkspaceFileEntry>?>(null) }
    val entries = state.entries
    val selectedEntries = entries.filter { it.path in selectedPaths }
    // 批量导出只认文件; 剪切、复制、删除对目录同样有效
    val selectedFiles = selectedEntries.filterNot { it.isDirectory }
    val allSelected = entries.isNotEmpty() && selectedEntries.size == entries.size
    fun toggleSelection(entry: WorkspaceFileEntry) {
        selectedPaths = if (entry.path in selectedPaths) selectedPaths - entry.path else selectedPaths + entry.path
    }
    fun exitSelection() {
        selecting = false
        selectedPaths = emptySet()
    }
    BackHandler(enabled = selecting && isActive) {
        exitSelection()
    }
    val showLoading = rememberDelayedVisibility(state.loading)
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = 16.dp,
                end = 16.dp,
                // 多选时底部留出悬浮工具栏的位置
                bottom = if (selecting) 128.dp else 16.dp,
            ),
        ) {
            item {
                Column(
                    modifier = Modifier.padding(bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    WorkspaceAreaSelector(
                        selected = state.area,
                        hasRootfs = state.workspace?.capabilities()?.rootfs ?: true,
                        onSelected = onSelectArea,
                    )
                    WorkspacePathBar(
                        path = state.path,
                        canGoUp = state.path.isNotBlank(),
                        onGoUp = onGoUp,
                        onNavigate = onNavigate,
                    )
                    clipboard?.takeIf { it.area == state.area }?.let { active ->
                        WorkspaceClipboardBar(
                            clipboard = active,
                            pasting = pasting,
                            onPaste = onPaste,
                            onClear = onClearClipboard,
                        )
                    }
                    // 刷新时保留现有列表, 只在顶部提示正在加载
                    if (showLoading && state.entries.isNotEmpty()) {
                        LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (state.exporting) {
                        WorkspaceOperationProgressCard(
                            text = stringResource(
                                R.string.workspace_detail_exporting,
                                state.exportCompleted,
                                state.exportTotal,
                            ),
                            completed = state.exportCompleted,
                            total = state.exportTotal,
                        )
                    }
                    if (pasting) {
                        WorkspaceOperationProgressCard(
                            text = stringResource(
                                R.string.workspace_detail_pasting,
                                pasteCompleted,
                                pasteTotal,
                            ),
                            completed = pasteCompleted,
                            total = pasteTotal,
                        )
                    }
                    state.error?.let { ErrorCard(it) }
                }
            }

            if (showLoading && state.entries.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        LoadingIndicator()
                    }
                }
            }

            if (!state.loading && state.entries.isEmpty() && state.error == null) {
                item {
                    ExtensionEmptyState(
                        message = stringResource(R.string.workspace_detail_empty_directory),
                        icon = HugeIcons.FolderOpen,
                    )
                }
            }

            // 文件列表排成一个分组：首尾大圆角，项与项之间留 2dp 的缝
            itemsIndexed(state.entries, key = { _, entry -> "${state.area.name}:${entry.path}" }) { index, entry ->
                WorkspaceFileItem(
                    entry = entry,
                    area = state.area,
                    copyPath = state.layout?.absolutePath(state.area, entry.path),
                    shape = cardGroupItemShape(index, state.entries.size),
                    modifier = Modifier.padding(bottom = if (index == state.entries.lastIndex) 0.dp else 2.dp),
                    onResolveImage = { onResolveImage(entry, state.area) },
                    selecting = selecting,
                    selected = entry.path in selectedPaths,
                    onLongClick = {
                        selecting = true
                        selectedPaths = selectedPaths + entry.path
                    },
                    onOpen = {
                        if (selecting) toggleSelection(entry) else onOpen(entry)
                    },
                    onDelete = { onDelete(entry) },
                    onRename = { onRename(entry) },
                    onCopy = { onCopy(listOf(entry)) },
                    onCut = { onCut(listOf(entry)) },
                    onRootDelete = { onRootDelete(entry) },
                    canRootDelete = canRootDelete,
                    onExport = { onExport(entry) },
                    onShare = { onShare(entry) },
                )
            }
        }

        AnimatedVisibility(
            visible = selecting,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = -ScreenOffset),
            enter = fadeIn() + scaleIn(initialScale = 0.8f),
            exit = fadeOut() + scaleOut(targetScale = 0.8f),
        ) {
            HorizontalFloatingToolbar(
                expanded = true,
                colors = CustomColors.floatingToolbarColors,
                leadingContent = {
                    IconButton(onClick = { exitSelection() }) {
                        Icon(
                            HugeIcons.Cancel01,
                            contentDescription = stringResource(R.string.media_creation_page_exit_selection),
                        )
                    }
                },
                trailingContent = {
                    IconButton(
                        onClick = {
                            selectedPaths = if (allSelected) emptySet() else entries.map { it.path }.toSet()
                        },
                    ) {
                        Icon(
                            HugeIcons.CheckList,
                            contentDescription = if (allSelected) {
                                stringResource(R.string.media_creation_page_deselect_all)
                            } else {
                                stringResource(R.string.media_creation_page_select_all)
                            },
                        )
                    }
                },
            ) {
                IconButton(
                    onClick = {
                        onCut(selectedEntries)
                        exitSelection()
                    },
                    enabled = selectedEntries.isNotEmpty(),
                ) {
                    Icon(HugeIcons.Scissor01, contentDescription = stringResource(R.string.workspace_detail_cut))
                }
                IconButton(
                    onClick = {
                        onCopy(selectedEntries)
                        exitSelection()
                    },
                    enabled = selectedEntries.isNotEmpty(),
                ) {
                    Icon(HugeIcons.Copy01, contentDescription = stringResource(R.string.workspace_detail_copy))
                }
                IconButton(
                    onClick = { deleteManyTarget = selectedEntries },
                    enabled = selectedEntries.isNotEmpty(),
                ) {
                    Icon(HugeIcons.Delete01, contentDescription = stringResource(R.string.common_delete))
                }
                IconButton(
                    onClick = { onBatchExport(selectedFiles) { exitSelection() } },
                    enabled = selectedFiles.isNotEmpty() && !state.exporting,
                ) {
                    Icon(
                        HugeIcons.FileExport,
                        contentDescription = stringResource(R.string.common_export),
                    )
                }
            }
        }
        deleteManyTarget?.let { entries ->
            WorkspaceDeleteManyDialog(
                count = entries.size,
                onDismiss = { deleteManyTarget = null },
                onConfirm = {
                    deleteManyTarget = null
                    onDeleteMany(entries)
                    exitSelection()
                },
            )
        }
    }
}

@Composable
private fun WorkspaceAreaSelector(
    selected: WorkspaceStorageArea,
    hasRootfs: Boolean,
    onSelected: (WorkspaceStorageArea) -> Unit,
) {
    ConnectedChoiceButtons(
        options = WorkspaceStorageArea.entries,
        selected = selected,
        onSelect = onSelected,
        // 直接放在页面背景上，用更深一档的底色才分得开
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) { area, isSelected ->
        ConnectedChoiceLabel(
            // 没有 Rootfs 的工作区 (如远程) 两个区域分别是工作目录和根目录
            text = when (area) {
                WorkspaceStorageArea.FILES -> stringResource(
                    if (hasRootfs) R.string.workspace_detail_area_files else R.string.workspace_detail_area_working_dir
                )

                WorkspaceStorageArea.LINUX -> stringResource(
                    if (hasRootfs) R.string.workspace_detail_area_rootfs else R.string.workspace_detail_area_root
                )
            },
            selected = isSelected,
            icon = HugeIcons.Tick01,
        )
    }
}

@Composable
private fun WorkspacePathBar(
    path: String,
    canGoUp: Boolean,
    onGoUp: () -> Unit,
    onNavigate: (String) -> Unit,
) {
    val segments = remember(path) { breadcrumbSegments(path) }
    val listState = rememberLazyListState()
    LaunchedEffect(path) {
        // 进入更深的目录时滚到末尾, 当前目录始终可见
        listState.scrollToItem(segments.lastIndex)
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = CircleShape,
        color = CustomColors.listItemColors.containerColor,
    ) {
        Row(
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FilledTonalIconButton(
                enabled = canGoUp,
                onClick = onGoUp,
            ) {
                Icon(HugeIcons.ArrowTurnBackward, contentDescription = null)
            }
            LazyRow(
                state = listState,
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(
                    items = segments,
                    key = { index, segment -> "$index:${segment.second}" },
                ) { index, segment ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // 根段本身就是斜杠, 不再给它后面的第一段加分隔符
                        if (index > 1) {
                            Text(
                                text = "/",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        val current = index == segments.lastIndex
                        Text(
                            text = segment.first,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !current) { onNavigate(segment.second) }
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .widthIn(max = 180.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = FontFamily.Monospace,
                            color = if (current) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 面包屑的每一段: 显示名 + 可跳转的完整路径, 最后一段是当前目录。 */
private fun breadcrumbSegments(path: String): List<Pair<String, String>> {
    val normalized = path.trim('/')
    if (normalized.isEmpty()) return listOf("/" to "")
    val segments = mutableListOf("/" to "")
    val builder = StringBuilder()
    normalized.split('/').forEach { part ->
        if (builder.isNotEmpty()) builder.append('/')
        builder.append(part)
        segments += part to builder.toString()
    }
    return segments
}

@Composable
private fun WorkspaceFileItem(
    entry: WorkspaceFileEntry,
    area: WorkspaceStorageArea,
    // 复制出去的路径要能直接给 AI 工具和终端用，所以按执行环境内的绝对路径给
    copyPath: String?,
    shape: Shape,
    onResolveImage: suspend () -> File?,
    selecting: Boolean,
    selected: Boolean,
    canRootDelete: Boolean,
    onLongClick: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onRootDelete: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isImage = !entry.isDirectory && entry.detectFileType() == WorkspaceFileType.IMAGE
    val imageFile by produceState<File?>(
        initialValue = null,
        key1 = if (isImage) area else null,
        key2 = if (isImage) entry.path else null,
        key3 = if (isImage) "${entry.updatedAt}:${entry.sizeBytes}" else null,
    ) {
        if (isImage) {
            value = try {
                onResolveImage()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
    }
    val containerColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.secondaryContainer
        } else {
            CustomColors.listItemColors.containerColor
        },
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onLongClick,
            ),
        shape = shape,
        color = containerColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                isImage -> {
                    val context = LocalContext.current
                    val imageRequest = remember(imageFile, entry.updatedAt, entry.sizeBytes) {
                        imageFile?.let {
                            ImageRequest.Builder(context)
                                .data(it)
                                .memoryCacheKey("workspace:${it.absolutePath}:${entry.updatedAt}:${entry.sizeBytes}")
                                .build()
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = HugeIcons.File02,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        imageRequest?.let {
                            AsyncImage(
                                model = it,
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        }
                    }
                }

                entry.isDirectory -> CardGroupIcon(
                    icon = HugeIcons.Folder01,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )

                // 选中时整行换成 secondaryContainer，图标底色跟着换一档，不然会融进背景
                else -> CardGroupIcon(
                    icon = HugeIcons.File02,
                    containerColor = if (selected) {
                        MaterialTheme.colorScheme.surfaceBright
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (entry.isDirectory) entry.path else "${entry.path} · ${entry.sizeBytes.fileSizeToString()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (selecting) {
                // 和菜单按钮占一样大的位置，进出多选时行高不跳；点整行切换，勾选框自己不接收点击
                Box(
                    modifier = Modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Checkbox(checked = selected, onCheckedChange = null)
                }
            } else {
                val context = LocalContext.current
                ItemActionMenu(
                    actions = buildList {
                        if (copyPath != null) {
                            add(
                                ItemAction(
                                    text = stringResource(R.string.workspace_detail_copy_path),
                                    icon = HugeIcons.Copy01,
                                    onClick = {
                                        context.writeClipboardText(copyPath)
                                        // Android 13 起系统会自己弹复制提示
                                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                            Toast.makeText(context, R.string.workspace_detail_path_copied, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                )
                            )
                        }
                        add(
                            ItemAction(
                                text = stringResource(R.string.workspace_detail_copy),
                                icon = HugeIcons.Copy01,
                                onClick = onCopy,
                            )
                        )
                        add(
                            ItemAction(
                                text = stringResource(R.string.workspace_detail_cut),
                                icon = HugeIcons.Scissor01,
                                onClick = onCut,
                            )
                        )
                        add(
                            ItemAction(
                                text = stringResource(R.string.workspace_detail_rename),
                                icon = HugeIcons.PencilEdit01,
                                onClick = onRename,
                            )
                        )
                        if (!entry.isDirectory) {
                            add(
                                ItemAction(
                                    text = stringResource(R.string.common_export),
                                    icon = HugeIcons.FileExport,
                                    onClick = onExport,
                                )
                            )
                            add(
                                ItemAction(
                                    text = stringResource(R.string.common_share),
                                    icon = HugeIcons.Share08,
                                    onClick = onShare,
                                )
                            )
                        }
                        if (canRootDelete) {
                            add(
                                ItemAction(
                                    text = stringResource(R.string.workspace_delete_use_root),
                                    icon = HugeIcons.Shield01,
                                    destructive = true,
                                    onClick = onRootDelete,
                                )
                            )
                        }
                        add(
                            ItemAction(
                                text = stringResource(R.string.common_delete),
                                icon = HugeIcons.Delete01,
                                destructive = true,
                                onClick = onDelete,
                            )
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = HugeIcons.Alert02,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** 加载超过 [delayMillis] 才显示指示器, 本地工作区瞬间完成的加载不会闪一下 */
@Composable
private fun rememberDelayedVisibility(loading: Boolean, delayMillis: Long = 300): Boolean {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        if (loading) {
            delay(delayMillis)
            visible = true
        } else {
            visible = false
        }
    }
    return visible
}

/** 列表里展示的状态: 远程工作区显示连接地址, 本地工作区显示 shell 状态 */
@Composable
internal fun WorkspaceEntity.statusLabel(): String =
    if (isSsh()) {
        sshSettings()?.let { "SSH · ${it.username}@${it.host}" } ?: "SSH"
    } else {
        shellStatus.toShellStatusLabel()
    }

@Composable
internal fun String.toShellStatusLabel(): String = when (this) {
    WorkspaceShellStatus.DISABLED.name -> stringResource(R.string.workspace_detail_shell_disabled)
    WorkspaceShellStatus.INSTALLING.name -> stringResource(R.string.workspace_detail_shell_installing)
    WorkspaceShellStatus.READY.name -> stringResource(R.string.workspace_detail_shell_ready)
    WorkspaceShellStatus.BROKEN.name -> stringResource(R.string.workspace_detail_shell_broken)
    else -> lowercase()
}

internal const val DEFAULT_ROOTFS_URL =
    "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.3-base-arm64.tar.gz"
