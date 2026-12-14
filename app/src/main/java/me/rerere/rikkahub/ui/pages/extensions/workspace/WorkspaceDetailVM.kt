package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.content.ContentResolver
import android.util.Log
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.subagent.SubagentConfig
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.WorkspaceStorageMount
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.workspace.RootfsInstallProgress
import me.rerere.workspace.RootfsInstallStage
import me.rerere.workspace.WorkspaceCommandResult
import me.rerere.workspace.WorkspaceDeleteFailure
import me.rerere.workspace.WorkspaceFileEntry
import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.workspace.WorkspaceStorageArea
import me.rerere.workspace.splitConflictName
import java.io.File
import java.io.InputStream

private const val TAG = "WorkspaceDetailVM"

class WorkspaceDetailVM(
    private val id: String,
    private val repository: WorkspaceRepository,
    private val terminalSessionManager: WorkspaceTerminalSessionManager,
    private val backgroundShellManager: BackgroundShellManager,
) : ViewModel() {
    private val _state = MutableStateFlow(WorkspaceDetailState())
    val state = _state.asStateFlow()

    private var pendingExport: Pair<WorkspaceStorageArea, List<WorkspaceFileEntry>>? = null

    fun prepareBatchExport(entries: List<WorkspaceFileEntry>): Boolean {
        val files = entries.filterNot { it.isDirectory }
        if (pendingExport != null || state.value.exporting || files.isEmpty()) return false
        pendingExport = state.value.area to files
        return true
    }

    fun dismissExportResult() {
        _state.update { it.copy(exportResult = null) }
    }

    fun exportFilesToDirectory(treeUri: Uri?, resolver: ContentResolver) {
        val (area, entries) = pendingExport.also { pendingExport = null } ?: return
        if (treeUri == null) return
        _state.update {
            it.copy(
                exporting = true,
                exportCompleted = 0,
                exportTotal = entries.size,
                exportResult = null
            )
        }
        viewModelScope.launch {
            var succeeded = 0
            val failures = mutableListOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    val parent = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri,
                        DocumentsContract.getTreeDocumentId(treeUri)
                    )
                    entries.forEachIndexed { index, entry ->
                        ensureActive()
                        var destination: Uri? = null
                        try {
                            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                                entry.name.substringAfterLast('.', "").lowercase()
                            ) ?: "application/octet-stream"
                            val document = DocumentsContract.createDocument(resolver, parent, mime, entry.name)
                                ?: error("无法创建目标文件")
                            destination = document
                            val output = resolver.openOutputStream(document) ?: error("无法打开目标文件")
                            output.use { repository.exportFile(id, area, entry.path, it) }
                            succeeded++
                            destination = null
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            failures += "${entry.name}：${error.message ?: "导出失败"}"
                        } finally {
                            // 只清理本次创建但未完整写入的文件。
                            destination?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                        }
                        _state.update { it.copy(exportCompleted = index + 1) }
                    }
                }
                _state.update {
                    it.copy(exportResult = buildString {
                        append("已导出 $succeeded/${entries.size} 个文件")
                        if (failures.isNotEmpty()) append("\n\n" + failures.joinToString("\n"))
                    })
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update { it.copy(exportResult = "导出失败：${error.message}") }
            } finally {
                _state.update { it.copy(exporting = false) }
            }
        }
    }

    private val _terminalState = MutableStateFlow(WorkspaceTerminalState())
    val terminalState = _terminalState.asStateFlow()

    private val _installProgress = MutableStateFlow<RootfsInstallProgress?>(null)
    val installProgress = _installProgress.asStateFlow()

    private val _installError = MutableStateFlow<String?>(null)
    val installError = _installError.asStateFlow()

    private val _settingsError = MutableStateFlow<String?>(null)
    val settingsError = _settingsError.asStateFlow()

    fun dismissSettingsError() {
        _settingsError.value = null
    }

    init {
        loadWorkspace()
        refresh()
    }

    fun selectArea(area: WorkspaceStorageArea) {
        _state.update {
            it.copy(
                area = area,
                path = "",
                entries = emptyList(),
                error = null,
            )
        }
        refresh()
    }

    /** 跳到指定目录; 面包屑和进入子目录都走这里。 */
    fun navigateTo(path: String) {
        val target = path.trim('/')
        if (target == state.value.path) return
        _state.update {
            it.copy(
                path = target,
                entries = emptyList(),
                error = null,
            )
        }
        refresh()
    }

    fun open(entry: WorkspaceFileEntry) {
        if (!entry.isDirectory) return
        navigateTo(entry.path)
    }

    fun goUp() {
        val path = state.value.path
        if (path.isBlank()) return
        navigateTo(path.substringBeforeLast('/', missingDelimiterValue = ""))
    }

    private var refreshJob: Job? = null

    fun refresh() {
        // 远程工作区列目录要走网络, 快速切换目录时旧请求可能晚到, 只保留最新一次
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val entries = repository.listFiles(
                    id = id,
                    area = state.value.area,
                    path = state.value.path,
                )
                _state.update { it.copy(entries = entries, loading = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        entries = emptyList(),
                        loading = false,
                        error = error.message ?: "加载工作区文件失败",
                    )
                }
            }
        }
    }

    fun delete(entry: WorkspaceFileEntry, forceRoot: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                repository.deleteFile(
                    id = id,
                    area = state.value.area,
                    path = entry.path,
                    recursive = entry.isDirectory,
                    forceRoot = forceRoot,
                )
            }.onSuccess { result ->
                if (result.deleted) {
                    _state.update {
                        it.copy(
                            deleteFailure = null,
                            deleteFailurePath = null,
                            deleteFailureDetail = null,
                            deleteFailureEntry = null,
                            deleteFailureCanUseRoot = false,
                            clipboard = it.clipboard?.withoutPaths(entry.path),
                        )
                    }
                    refresh()
                } else {
                    Log.w(
                        TAG,
                        "delete rejected: area=${state.value.area} path=${entry.path} forceRoot=$forceRoot " +
                            "reason=${result.failure} failedAt=${result.failedPath} detail=${result.detail}",
                    )
                    _state.update {
                        it.copy(
                            deleteFailure = result.failure,
                            deleteFailurePath = result.failedPath ?: entry.path,
                            deleteFailureDetail = result.detail,
                            deleteFailureEntry = entry,
                            // 只有普通删除因权限失败才给 root 选项; root 也失败时不再循环提示。
                            deleteFailureCanUseRoot = !forceRoot &&
                                result.failure == WorkspaceDeleteFailure.PERMISSION_DENIED &&
                                state.value.workspace?.capabilities()?.rootfs == true &&
                                state.value.workspace?.shellStatus == WorkspaceShellStatus.READY.name,
                        )
                    }
                }
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "删除失败") }
            }
        }
    }

    /** 删除失败弹窗里确认用 root 重删: 关掉失败弹窗, 用同一目标再删一次。 */
    fun confirmRootDelete() {
        val entry = state.value.deleteFailureEntry ?: return
        dismissDeleteFailure()
        delete(entry, forceRoot = true)
    }

    fun dismissDeleteFailure() {
        _state.update {
            it.copy(
                deleteFailure = null,
                deleteFailurePath = null,
                deleteFailureDetail = null,
                deleteFailureEntry = null,
                deleteFailureCanUseRoot = false,
            )
        }
    }

    fun createDirectory(name: String) {
        val entryName = name.trim()
        validateEntryName(entryName)?.let { message ->
            _state.update { it.copy(error = message) }
            return
        }
        val area = state.value.area
        val parent = state.value.path
        val target = if (parent.isEmpty()) entryName else "$parent/$entryName"
        viewModelScope.launch {
            runCatching { repository.createDirectory(id, area, target) }
                .onSuccess { refresh() }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: "新建文件夹失败") }
                }
        }
    }

    fun renameEntry(entry: WorkspaceFileEntry, name: String) {
        val entryName = name.trim()
        validateEntryName(entryName)?.let { message ->
            _state.update { it.copy(error = message) }
            return
        }
        val parent = entry.path.substringBeforeLast('/', "")
        val target = if (parent.isEmpty()) entryName else "$parent/$entryName"
        if (target == entry.path) return
        val area = state.value.area
        viewModelScope.launch {
            runCatching { repository.renameFile(id, area, entry.path, target) }
                .onSuccess {
                    _state.update { current ->
                        current.copy(clipboard = current.clipboard?.replacePrefix(entry.path, target))
                    }
                    refresh()
                }
                .onFailure { error ->
                    _state.update { it.copy(error = error.message ?: "重命名失败") }
                }
        }
    }

    fun copyToClipboard(entries: List<WorkspaceFileEntry>) = putOnClipboard(entries, isMove = false)

    fun cutToClipboard(entries: List<WorkspaceFileEntry>) = putOnClipboard(entries, isMove = true)

    private fun putOnClipboard(entries: List<WorkspaceFileEntry>, isMove: Boolean) {
        if (entries.isEmpty()) return
        _state.update {
            it.copy(
                clipboard = WorkspaceClipboard(
                    workspaceId = id,
                    area = it.area,
                    paths = entries.map { entry -> entry.path },
                    isMove = isMove,
                ),
            )
        }
    }

    fun clearClipboard() {
        _state.update { it.copy(clipboard = null) }
    }

    /** 把剪贴板里的项目复制或移动到当前目录; 重名时自动改成「名称 (1)」。 */
    fun pasteClipboard() {
        val snapshot = state.value
        val clipboard = snapshot.clipboard ?: return
        if (snapshot.pasting) return
        if (clipboard.workspaceId != id || clipboard.area != snapshot.area) {
            _state.update { it.copy(error = "剪贴板与当前目录不在同一个存储区") }
            return
        }
        val destination = snapshot.path
        val area = snapshot.area
        _state.update {
            it.copy(pasting = true, pasteCompleted = 0, pasteTotal = clipboard.paths.size)
        }
        viewModelScope.launch {
            var moved = 0
            var copied = 0
            var renamed = 0
            var skipped = 0
            val failures = mutableListOf<String>()
            val remaining = mutableListOf<String>()
            clipboard.paths.forEachIndexed { index, source ->
                ensureActive()
                val name = source.substringAfterLast('/')
                try {
                    if (clipboard.isMove && source.substringBeforeLast('/', "") == destination) {
                        skipped++
                    } else {
                        var target = if (destination.isEmpty()) name else "$destination/$name"
                        val conflict = repository.exists(id, area, target)
                        if (conflict) {
                            target = uniqueTarget(destination, name, area)
                        }
                        if (clipboard.isMove) {
                            repository.renameFile(id, area, source, target)
                            moved++
                        } else {
                            repository.copyFile(id, area, source, target)
                            copied++
                        }
                        if (conflict) renamed++
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    failures += "$name：${error.message ?: "失败"}"
                    remaining += source
                } finally {
                    _state.update { it.copy(pasteCompleted = index + 1) }
                }
            }
            refresh()
            _state.update {
                it.copy(
                    pasting = false,
                    operationResult = buildOperationResult(
                        copied = copied,
                        moved = moved,
                        renamed = renamed,
                        skipped = skipped,
                        failures = failures,
                    ),
                    // 剪切成功的项已不在原处, 只留失败项供重试; 复制保留整份以便重复粘贴
                    clipboard = when {
                        !clipboard.isMove -> clipboard
                        remaining.isEmpty() -> null
                        else -> clipboard.copy(paths = remaining)
                    },
                )
            }
        }
    }

    fun deleteEntries(entries: List<WorkspaceFileEntry>) {
        if (entries.isEmpty()) return
        val area = state.value.area
        viewModelScope.launch {
            var deleted = 0
            val deletedPaths = mutableListOf<String>()
            val failures = mutableListOf<String>()
            entries.forEach { entry ->
                ensureActive()
                val result = runCatching {
                    repository.deleteFile(id, area, entry.path, recursive = entry.isDirectory)
                }
                val outcome = result.getOrNull()
                when {
                    outcome == null -> failures += entry.name + "：" + (result.exceptionOrNull()?.message ?: "删除失败")
                    outcome.deleted -> {
                        deleted++
                        deletedPaths += entry.path
                    }
                    else -> failures += entry.name + "：" + (outcome.detail ?: "删除失败")
                }
            }
            _state.update { current ->
                var clipboard = current.clipboard
                deletedPaths.forEach { path -> clipboard = clipboard?.withoutPaths(path) }
                current.copy(clipboard = clipboard)
            }
            refresh()
            _state.update {
                it.copy(
                    operationResult = buildString {
                        append("已删除 $deleted 项")
                        if (failures.isNotEmpty()) {
                            append("\n\n失败 ${failures.size} 项：\n")
                            failures.forEach { line -> append(line).append('\n') }
                        }
                    },
                )
            }
        }
    }

    fun dismissOperationResult() {
        _state.update { it.copy(operationResult = null) }
    }

    private fun validateEntryName(name: String): String? = when {
        name.isEmpty() -> "名称不能为空"
        name.contains('/') || name.contains('\\') -> "名称不能包含 /"
        name == "." || name == ".." -> "名称无效"
        else -> null
    }

    private suspend fun uniqueTarget(
        destination: String,
        name: String,
        area: WorkspaceStorageArea,
    ): String {
        val (stem, extension) = splitConflictName(name)
        for (index in 1..999) {
            val candidateName = "$stem ($index)$extension"
            val candidate = if (destination.isEmpty()) candidateName else "$destination/$candidateName"
            if (!repository.exists(id, area, candidate)) return candidate
        }
        val fallbackName = "$stem-${System.currentTimeMillis()}$extension"
        return if (destination.isEmpty()) fallbackName else "$destination/$fallbackName"
    }

    private fun buildOperationResult(
        copied: Int,
        moved: Int,
        renamed: Int,
        skipped: Int,
        failures: List<String>,
    ): String = buildString {
        if (moved > 0) append("已移动 $moved 项")
        if (copied > 0) {
            if (isNotEmpty()) append("，")
            append("已复制 $copied 项")
        }
        if (renamed > 0) {
            if (isNotEmpty()) append("，")
            append("重名改新名称 $renamed 项")
        }
        if (skipped > 0) {
            if (isNotEmpty()) append("，")
            append("已在当前目录跳过 $skipped 项")
        }
        if (isEmpty()) append("没有执行任何操作")
        if (failures.isNotEmpty()) {
            append("\n\n失败 ${failures.size} 项：\n")
            failures.forEach { line -> append(line).append('\n') }
        }
    }

    fun importFile(inputStream: InputStream, fileName: String) {
        viewModelScope.launch {
            runCatching {
                repository.importFile(
                    id = id,
                    area = state.value.area,
                    destinationPath = state.value.path,
                    fileName = fileName,
                    inputStream = inputStream,
                )
            }.onSuccess {
                refresh()
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "导入文件失败") }
            }
        }
    }

    fun exportFile(entry: WorkspaceFileEntry, uri: Uri, resolver: ContentResolver) {
        viewModelScope.launch {
            runCatching {
                // 部分 ROM 的 SAF 返回的 Uri 并没有真正创建文件, 打开时会抛 FileNotFoundException
                val outputStream = withContext(Dispatchers.IO) { resolver.openOutputStream(uri) }
                    ?: error("无法打开目标文件")
                repository.exportFile(
                    id = id,
                    area = state.value.area,
                    path = entry.path,
                    outputStream = outputStream,
                )
            }.onFailure { error ->
                _state.update { it.copy(error = error.message ?: "导出文件失败") }
            }
        }
    }

    suspend fun resolveImageFile(
        entry: WorkspaceFileEntry,
        area: WorkspaceStorageArea,
    ): File? = repository.resolveFile(id, area, entry.path)

    /**
     * 把当前区域下的文件导出到 cacheDir 的临时文件, 完成后回调 [onReady].
     * 供分享 / 图片预览 / 交给系统应用打开等复用 (它们都需要一个 FileProvider 可访问的真实 File).
     */
    fun exportToCacheFile(entry: WorkspaceFileEntry, cacheDir: File, onReady: (File) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val dir = File(cacheDir, "workspace_share").apply { mkdirs() }
                val file = File(dir, entry.name)
                file.outputStream().use { output ->
                    repository.exportFile(
                        id = id,
                        area = state.value.area,
                        path = entry.path,
                        outputStream = output,
                    )
                }
                file
            }.onSuccess(onReady).onFailure { error ->
                _state.update { it.copy(error = error.message ?: "导出文件失败") }
            }
        }
    }

    fun setShellCompatibilityMode(enabled: Boolean) {
        viewModelScope.launch {
            try {
                repository.setShellCompatibilityMode(id, enabled)
                val workspace = repository.getById(id)
                _state.update { it.copy(workspace = workspace) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _settingsError.value = error.message.orEmpty()
            }
        }
    }

    fun setStorageMounts(mounts: List<WorkspaceStorageMount>) {
        viewModelScope.launch {
            try {
                repository.setStorageMounts(id, mounts)
                val workspace = repository.getById(id)
                _state.update { it.copy(workspace = workspace) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _settingsError.value = error.message.orEmpty()
            }
        }
    }

    fun setToolApproval(toolName: String, needsApproval: Boolean) {
        viewModelScope.launch {
            val workspace = state.value.workspace ?: return@launch
            repository.setToolApproval(workspace.id, toolName, needsApproval)
            loadWorkspace()
        }
    }

    fun setSubagentConfig(config: SubagentConfig) {
        viewModelScope.launch {
            val workspace = state.value.workspace ?: return@launch
            repository.setSubagentConfig(workspace.id, config)
            loadWorkspace()
        }
    }

    fun installRootfs(url: String) {
        viewModelScope.launch {
            _installError.value = null
            val workspace = state.value.workspace ?: return@launch
            _installProgress.value = RootfsInstallProgress(stage = RootfsInstallStage.DOWNLOADING)
            try {
                terminalSessionManager.closeWorkspace(workspace.root)
                backgroundShellManager.killWorkspace(workspace.id)
                repository.installRootfs(workspace.id, url) { progress ->
                    _installProgress.value = progress
                }
                loadWorkspace()
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (error: Throwable) {
                _installError.value = error.message ?: "Rootfs 安装失败"
            } finally {
                _installProgress.value = null
            }
        }
    }

    fun dismissInstallError() {
        _installError.value = null
    }

    fun executeTerminalCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isBlank()) return
        // 原子地完成「检查 running」与「置 running=true」, 避免两次快速提交并发启动两条命令
        val previous = _terminalState.getAndUpdate { state ->
            if (state.running) {
                state
            } else {
                state.copy(
                    running = true,
                    input = "",
                    history = state.history + WorkspaceTerminalEntry.Command(trimmed),
                )
            }
        }
        if (previous.running) return
        viewModelScope.launch {
            runCatching {
                repository.executeCommand(id, trimmed)
            }.onSuccess { result ->
                _terminalState.update {
                    it.copy(
                        running = false,
                        history = it.history + WorkspaceTerminalEntry.Result(result),
                    )
                }
            }.onFailure { error ->
                _terminalState.update {
                    it.copy(
                        running = false,
                        history = it.history + WorkspaceTerminalEntry.Error(error.message ?: "命令执行失败"),
                    )
                }
            }
        }
    }

    fun updateTerminalInput(input: String) {
        _terminalState.update { it.copy(input = input) }
    }

    fun clearTerminal() {
        _terminalState.update { it.copy(history = emptyList()) }
    }

    private fun loadWorkspace() {
        viewModelScope.launch {
            val workspace = repository.getById(id)
            val layout = repository.layout(id)
            _state.update { it.copy(workspace = workspace, layout = layout) }
        }
    }
}

data class WorkspaceDetailState(
    val workspace: WorkspaceEntity? = null,
    val layout: WorkspaceLayout? = null,
    val area: WorkspaceStorageArea = WorkspaceStorageArea.FILES,
    val path: String = "",
    val entries: List<WorkspaceFileEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val exporting: Boolean = false,
    val exportCompleted: Int = 0,
    val exportTotal: Int = 0,
    val exportResult: String? = null,
    /** 删除失败的原因，界面据此显示一句人话。 */
    val deleteFailure: WorkspaceDeleteFailure? = null,
    val deleteFailurePath: String? = null,
    val deleteFailureDetail: String? = null,
    /** 失败弹窗里保留的目标，确认用 root 重删时继续用它。 */
    val deleteFailureEntry: WorkspaceFileEntry? = null,
    /** 失败弹窗是否显示「用 root 删除」按钮。 */
    val deleteFailureCanUseRoot: Boolean = false,
    /** 应用内文件剪贴板; 为空表示没有待粘贴的项目。 */
    val clipboard: WorkspaceClipboard? = null,
    val pasting: Boolean = false,
    val pasteCompleted: Int = 0,
    val pasteTotal: Int = 0,
    /** 批量操作的结果, 非空时弹结果对话框。 */
    val operationResult: String? = null,
)

/**
 * 应用内文件剪贴板: 只记录路径和移动/复制意图, 不碰系统剪贴板。
 * 剪切后切换到目标目录再粘贴, 即完成批量移动。
 */
data class WorkspaceClipboard(
    val workspaceId: String,
    val area: WorkspaceStorageArea,
    val paths: List<String>,
    val isMove: Boolean,
)

/** 删除条目后清掉剪贴板里已不存在的路径及它下面的子路径。 */
private fun WorkspaceClipboard.withoutPaths(removed: String): WorkspaceClipboard? {
    val kept = paths.filterNot { path ->
        path == removed || path.startsWith("$removed/")
    }
    if (kept.isEmpty()) return null
    if (kept.size == paths.size) return this
    return copy(paths = kept)
}

/** 重命名目录后同步更新剪贴板里该目录及其子路径。 */
private fun WorkspaceClipboard.replacePrefix(old: String, new: String): WorkspaceClipboard {
    val updated = paths.map { path ->
        when {
            path == old -> new
            path.startsWith("$old/") -> new + path.removePrefix(old)
            else -> path
        }
    }
    return if (updated == paths) this else copy(paths = updated)
}

data class WorkspaceTerminalState(
    val input: String = "",
    val running: Boolean = false,
    val history: List<WorkspaceTerminalEntry> = emptyList(),
)

sealed interface WorkspaceTerminalEntry {
    data class Command(val command: String) : WorkspaceTerminalEntry
    data class Result(val result: WorkspaceCommandResult) : WorkspaceTerminalEntry
    data class Error(val message: String) : WorkspaceTerminalEntry
}
