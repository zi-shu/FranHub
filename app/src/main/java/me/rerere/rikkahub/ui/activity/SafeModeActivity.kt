package me.rerere.rikkahub.ui.activity

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.StatFs
import android.provider.DocumentsContract
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import me.rerere.rikkahub.R
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.backup.BackupProgress
import me.rerere.rikkahub.data.backup.WorkspaceBackup
import me.rerere.rikkahub.data.backup.WorkspaceSelection
import me.rerere.rikkahub.data.backup.WorkspaceSize
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.sync.BackupManager
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import me.rerere.rikkahub.ui.pages.backup.components.BackupDialog
import me.rerere.rikkahub.ui.theme.RikkahubTheme
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.utils.CrashHandler
import me.rerere.rikkahub.utils.fileSizeToString
import org.koin.android.ext.android.inject
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.uuid.Uuid

private const val TAG = "SafeModeActivity"

// 盘上单个字段超过这么多字符才算「超大」：正常使用到不了这个量级，到了就可能在读写设置时撑爆内存
private const val LARGE_FIELD_MIN_CHARS = 5_000_000

class SafeModeActivity : ComponentActivity() {
    private val settingsStore by inject<SettingsStore>()
    private val backupManager by inject<BackupManager>()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val stackTrace = CrashHandler.getStackTrace(this)
        CrashHandler.clearCrashed(this)
        enableEdgeToEdge()
        setContent {
            RikkahubTheme {
                val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
                var showAssistantPicker by remember { mutableStateOf(false) }
                val largeFields by remember { settingsStore.largeStoredFieldsFlow(LARGE_FIELD_MIN_CHARS) }
                    .collectAsStateWithLifecycle(emptyList())
                var pendingClearKey by remember { mutableStateOf<String?>(null) }
                var clearing by remember { mutableStateOf(false) }
                var exporting by remember { mutableStateOf(false) }
                var importing by remember { mutableStateOf(false) }
                var showImportConfirm by remember { mutableStateOf(false) }
                var restoreStaged by remember { mutableStateOf(false) }
                var showAdvanced by remember { mutableStateOf(false) }
                var exportingWorkspace by remember { mutableStateOf(false) }
                var workspaceProgress by remember { mutableStateOf<BackupProgress?>(null) }
                var workspaceRoots by remember { mutableStateOf<List<String>>(emptyList()) }
                var workspaceSizes by remember { mutableStateOf<Map<String, WorkspaceSize>>(emptyMap()) }
                var selectedWorkspaceRoots by remember { mutableStateOf<Set<String>>(emptySet()) }
                var showWorkspacePicker by remember { mutableStateOf(false) }
                var showWorkspaceExportConfirm by remember { mutableStateOf(false) }
                var loadingWorkspaces by remember { mutableStateOf(false) }
                val busy = exporting || importing || exportingWorkspace
                val scope = rememberCoroutineScope()
                val context = LocalContext.current

                // 从磁盘读工作区列表：filesDir/workspaces/* 的目录名就是 root，不查 workspaces 表（Room 可能打不开）。
                // 体积扫描在 IO 线程上做，避免大工作区卡住安全模式首屏。
                fun loadWorkspaceRoots() {
                    scope.launch {
                        loadingWorkspaces = true
                        try {
                            val (roots, sizes) = withContext(Dispatchers.IO) {
                                val dir = File(context.filesDir, WorkspaceBackup.WORKSPACES_DIR)
                                val r = dir.listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted() ?: emptyList()
                                val sz = r.associateWith { root ->
                                    WorkspaceBackup.sizeOf(WorkspaceBackup.workspaceDir(context.filesDir, root))
                                }
                                r to sz
                            }
                            workspaceRoots = roots
                            workspaceSizes = sizes
                            if (selectedWorkspaceRoots.isEmpty()) {
                                selectedWorkspaceRoots = roots.toSet()
                            }
                            if (roots.isEmpty()) {
                                Toast.makeText(
                                    context,
                                    getString(R.string.backup_page_workspace_empty),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                showWorkspacePicker = true
                            }
                        } finally {
                            loadingWorkspaces = false
                        }
                    }
                }

                // 崩溃后进不去主界面时的兜底：导出和备份页一样的完整聊天备份包（设置 + 数据库 + 附件）
                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/zip")
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    exporting = true
                    scope.launch {
                        try {
                            val archive = backupManager.createBackup(includeDatabase = true, includeFiles = true)
                            try {
                                withContext(Dispatchers.IO) {
                                    val output = context.contentResolver.openOutputStream(uri)
                                        ?: error("Cannot open the selected file")
                                    output.use { archive.inputStream().use { input -> input.copyTo(it) } }
                                }
                            } finally {
                                archive.delete()
                            }
                            Toast.makeText(
                                context,
                                getString(R.string.backup_page_backup_success),
                                Toast.LENGTH_SHORT
                            ).show()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Log.e(TAG, "Failed to export backup", e)
                            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                            Toast.makeText(
                                context,
                                getString(R.string.backup_page_backup_failed, e.message ?: e.toString()),
                                Toast.LENGTH_LONG,
                            ).show()
                        } finally {
                            exporting = false
                        }
                    }
                }

                // 和备份页的本地导入一样：先校验并暂存，下次启动时在 Room 打开库之前替换，当前的库坏了也能恢复
                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    importing = true
                    scope.launch {
                        try {
                            val archive = withContext(Dispatchers.IO) {
                                File.createTempFile("safe_mode_restore_", ".zip", cacheDir).also { file ->
                                    try {
                                        val input = context.contentResolver.openInputStream(uri)
                                            ?: error("Cannot open the selected file")
                                        input.use { file.outputStream().use { output -> it.copyTo(output) } }
                                    } catch (e: Throwable) {
                                        file.delete()
                                        throw e
                                    }
                                }
                            }
                            try {
                                backupManager.stageRestore(archive, includeDatabase = true, includeFiles = true)
                            } finally {
                                archive.delete()
                            }
                            restoreStaged = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Log.e(TAG, "Failed to import backup", e)
                            Toast.makeText(
                                context,
                                getString(R.string.backup_page_restore_failed, e.message ?: e.toString()),
                                Toast.LENGTH_LONG,
                            ).show()
                        } finally {
                            importing = false
                        }
                    }
                }

                // 工作区导出：普通 tar，不 gzip、不 zip，流式写进用户选定的文件，失败时删掉半成品
                val createTarLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/x-tar")
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    exportingWorkspace = true
                    scope.launch {
                        try {
                            val selections = selectedWorkspaceRoots.map { root ->
                                WorkspaceSelection(root = root, name = root, includeFiles = true, includeLinux = true)
                            }
                            withContext(Dispatchers.IO) {
                                val output = context.contentResolver.openOutputStream(uri)
                                    ?: error("Cannot open the selected file")
                                try {
                                    backupManager.writeWorkspaceArchive(
                                        workspaces = selections,
                                        output = output,
                                        compress = false,
                                        onProgress = { workspaceProgress = it },
                                    )
                                } finally {
                                    runCatching { output.close() }
                                }
                            }
                            Toast.makeText(
                                context,
                                getString(R.string.safe_mode_workspace_exported),
                                Toast.LENGTH_LONG,
                            ).show()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Log.e(TAG, "Failed to export workspace", e)
                            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                            Toast.makeText(
                                context,
                                getString(R.string.backup_page_backup_failed, e.message ?: e.toString()),
                                Toast.LENGTH_LONG,
                            ).show()
                        } finally {
                            exportingWorkspace = false
                            workspaceProgress = null
                        }
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    topBar = {
                        TopAppBar(title = { Text(stringResource(R.string.safe_mode_title)) })
                    }
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(16.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.safe_mode_description),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Text(
                            text = stringResource(
                                R.string.safe_mode_current_assistant,
                                settings.getCurrentAssistant().name.ifEmpty { stringResource(R.string.safe_mode_default_assistant) }),
                            style = MaterialTheme.typography.bodyLarge,
                        )

                        Button(
                            onClick = {
                                startActivity(Intent(this@SafeModeActivity, RouteActivity::class.java))
                                finish()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.safe_mode_enter_app))
                        }

                        OutlinedButton(
                            onClick = { showAssistantPicker = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.safe_mode_switch_assistant))
                        }

                        OutlinedButton(
                            onClick = {
                                val timestamp = LocalDateTime.now()
                                    .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                                exportLauncher.launch("franhub_backup_$timestamp.zip")
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                stringResource(
                                    if (exporting) R.string.backup_page_exporting else R.string.safe_mode_export_chat
                                )
                            )
                        }
                        Text(
                            text = stringResource(R.string.safe_mode_export_chat_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        OutlinedButton(
                            onClick = { showImportConfirm = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                stringResource(
                                    if (importing) R.string.backup_page_importing else R.string.safe_mode_import_backup
                                )
                            )
                        }

                        TextButton(
                            onClick = { showAdvanced = !showAdvanced },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                stringResource(
                                    if (showAdvanced) R.string.safe_mode_advanced_hide else R.string.safe_mode_advanced
                                )
                            )
                        }

                        if (showAdvanced) {
                            OutlinedButton(
                                onClick = {
                                    loadWorkspaceRoots()
                                },
                                enabled = !busy && !loadingWorkspaces,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    stringResource(
                                        if (exportingWorkspace) R.string.backup_page_exporting else R.string.safe_mode_export_workspace
                                    )
                                )
                            }
                            Text(
                                text = workspaceProgressText(workspaceProgress, exportingWorkspace),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        if (largeFields.isNotEmpty()) {
                            CardGroup(
                                modifier = Modifier.fillMaxWidth(),
                                title = { Text("Oversized data") },
                            ) {
                                largeFields.forEach { (key, chars) ->
                                    item(
                                        headlineContent = { Text(storedFieldLabel(key)) },
                                        supportingContent = {
                                            Text("%.1f million characters".format(chars / 1_000_000f))
                                        },
                                        trailingContent = {
                                            FilledTonalButton(
                                                onClick = { pendingClearKey = key },
                                                enabled = !clearing,
                                            ) {
                                                Text("Clear")
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        if (stackTrace != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.safe_mode_crash_report),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                OutlinedButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("crash", stackTrace))
                                    }
                                ) {
                                    Text(stringResource(R.string.safe_mode_copy))
                                }
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                val vScroll = rememberScrollState()
                                val hScroll = rememberScrollState()
                                Text(
                                    text = stackTrace,
                                    modifier = Modifier
                                        .padding(12.dp)
                                        .verticalScroll(vScroll)
                                        .horizontalScroll(hScroll),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }

                if (showImportConfirm) {
                    AlertDialog(
                        onDismissRequest = { showImportConfirm = false },
                        title = { Text(stringResource(R.string.backup_page_local_backup_import)) },
                        text = { Text(stringResource(R.string.backup_page_import_overwrite_confirm)) },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showImportConfirm = false
                                    importLauncher.launch(arrayOf("application/zip"))
                                }
                            ) {
                                Text(stringResource(R.string.confirm))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showImportConfirm = false }) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                }

                if (restoreStaged) {
                    BackupDialog()
                }

                if (showWorkspacePicker) {
                    SafeModeWorkspacePicker(
                        roots = workspaceRoots,
                        sizes = workspaceSizes,
                        selected = selectedWorkspaceRoots,
                        onDismiss = { showWorkspacePicker = false },
                        onConfirm = { roots ->
                            selectedWorkspaceRoots = roots
                            showWorkspacePicker = false
                            showWorkspaceExportConfirm = true
                        },
                    )
                }

                if (showWorkspaceExportConfirm) {
                    val totalBytes = selectedWorkspaceRoots.sumOf { workspaceSizes[it]?.totalBytes ?: 0L }
                    // 预检可用空间：目标走 SAF，拿不到目标分区，这里用应用数据分区做近似判断
                    val freeBytes = StatFs(context.filesDir.path).availableBytes
                    AlertDialog(
                        onDismissRequest = { showWorkspaceExportConfirm = false },
                        title = { Text(stringResource(R.string.safe_mode_export_workspace)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    stringResource(
                                        R.string.safe_mode_workspace_total_size,
                                        totalBytes.fileSizeToString(),
                                    )
                                )
                                if (totalBytes > freeBytes) {
                                    Text(
                                        stringResource(R.string.safe_mode_workspace_low_space),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    showWorkspaceExportConfirm = false
                                    val timestamp = LocalDateTime.now()
                                        .format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                                    createTarLauncher.launch("franhub_workspaces_$timestamp.tar")
                                }
                            ) {
                                Text(stringResource(R.string.confirm))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showWorkspaceExportConfirm = false }) {
                                Text(stringResource(R.string.cancel))
                            }
                        },
                    )
                }

                pendingClearKey?.let { key ->
                    AlertDialog(
                        onDismissRequest = { pendingClearKey = null },
                        title = { Text("Clear ${storedFieldLabel(key)}?") },
                        text = {
                            Text(
                                "This data is large enough to make the app run out of memory. " +
                                    "Clearing resets it to the default and cannot be undone."
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    pendingClearKey = null
                                    clearing = true
                                    scope.launch {
                                        try {
                                            settingsStore.resetStoredField(key)
                                        } finally {
                                            clearing = false
                                        }
                                    }
                                }
                            ) {
                                Text("Clear", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingClearKey = null }) { Text("Cancel") }
                        },
                    )
                }

                if (showAssistantPicker) {
                    AssistantPickerSheet(
                        settings = settings,
                        onAssistantSelected = { assistantId ->
                            scope.launch { settingsStore.selectAssistant(assistantId) }
                            context.writeStringPreference("lastConversationId", null)
                            showAssistantPicker = false
                        },
                        onDismiss = { showAssistantPicker = false }
                    )
                }
            }
        }
    }
}

// 认得的 key 显示成界面上的名字，其余直接显示 key
@Composable
private fun storedFieldLabel(key: String): String = when (key) {
    SettingsStore.LOREBOOKS.name -> stringResource(R.string.prompt_page_lorebook_tab)
    SettingsStore.ASSISTANTS.name -> stringResource(R.string.safe_mode_assistants)
    else -> key
}

/** 工作区导出进度文案：还没开始给说明，开始后给字节数。 */
@Composable
private fun workspaceProgressText(progress: BackupProgress?, exporting: Boolean): String {
    if (!exporting || progress == null) return stringResource(R.string.safe_mode_export_workspace_desc)
    return when (progress.phase) {
        me.rerere.rikkahub.data.backup.BackupPhase.SCANNING ->
            stringResource(R.string.backup_notification_scanning)
        else -> progress.doneBytes.fileSizeToString()
    }
}

@Composable
private fun SafeModeWorkspacePicker(
    roots: List<String>,
    sizes: Map<String, WorkspaceSize>,
    selected: Set<String>,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    var current by remember { mutableStateOf(selected) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backup_page_select_workspaces)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                roots.forEach { root ->
                    val checked = root in current
                    val size = sizes[root]?.totalBytes ?: 0L
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = checked,
                                onValueChange = { value ->
                                    current = if (value) current + root else current - root
                                },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Column(modifier = Modifier.padding(start = 8.dp)) {
                            Text(root)
                            Text(size.fileSizeToString())
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = current.isNotEmpty(),
                onClick = { onConfirm(current) }
            ) {
                Text(stringResource(R.string.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssistantPickerSheet(
    settings: Settings,
    onAssistantSelected: (Uuid) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val scope = rememberCoroutineScope()
    var selectedTagIds by remember { mutableStateOf(emptySet<Uuid>()) }
    val filteredAssistants = remember(settings.assistants, selectedTagIds) {
        if (selectedTagIds.isEmpty()) settings.assistants
        else settings.assistants.filter { it.tags.any { id -> id in selectedTagIds } }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.8f)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.safe_mode_assistants),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp)
            )

            if (settings.assistantTags.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    items(settings.assistantTags, key = { it.id }) { tag ->
                        FilterChip(
                            onClick = {
                                selectedTagIds = if (tag.id in selectedTagIds) {
                                    selectedTagIds - tag.id
                                } else {
                                    selectedTagIds + tag.id
                                }
                            },
                            label = { Text(tag.name) },
                            selected = tag.id in selectedTagIds,
                            shape = RoundedCornerShape(50),
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(filteredAssistants, key = { it.id }) { assistant ->
                    val checked = assistant.id == settings.assistantId
                    Card(
                        onClick = {
                            scope.launch {
                                sheetState.hide()
                                onAssistantSelected(assistant.id)
                            }
                        },
                        modifier = Modifier.animateItem(),
                        shape = MaterialTheme.shapes.large,
                        colors = CardDefaults.cardColors(
                            containerColor = if (checked) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surface,
                            contentColor = if (checked) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurface,
                        ),
                    ) {
                        Text(
                            text = assistant.name.ifEmpty { stringResource(R.string.safe_mode_default_assistant) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
}
