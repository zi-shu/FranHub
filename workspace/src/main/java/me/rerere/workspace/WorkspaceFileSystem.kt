package me.rerere.workspace

import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileSystemException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import kotlin.io.path.name

private const val TAG = "WorkspaceFileSystem"

class WorkspaceFileSystem(
    private val config: WorkspaceConfig = WorkspaceConfig(),
) {
    fun list(root: File, path: String = ""): List<WorkspaceFileEntry> {
        val dir = resolvePath(root, path)
        require(dir.exists()) { "Path does not exist: $path" }
        require(dir.isDirectory) { "Path is not a directory: $path" }
        val children = dir.listFiles()
            ?: throw IOException("Cannot list directory: $path")
        return children
            .filter { !it.name.startsWith(".l2s.") }
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .map { it.toEntry(root) }
    }

    /** 路径是否存在; 路径越界或无法解析时返回 false。 */
    fun exists(root: File, path: String): Boolean = runCatching {
        entryExists(resolveEntryPath(root, path))
    }.getOrDefault(false)

    /** 新建一级目录; 目标已存在时报错, 不静默复用。 */
    fun createDirectory(root: File, path: String): WorkspaceFileEntry {
        require(path.isNotBlank() && path != ".") { "Directory name is required" }
        val dir = resolveEntryPath(root, path)
        require(!entryExists(dir)) { "Path already exists: $path" }
        val parent = dir.parentFile
        require(parent != null && (parent.isDirectory || parent.mkdirs())) {
            "Failed to create parent directory: $path"
        }
        require(dir.mkdir()) { "Failed to create directory: $path" }
        return dir.toEntry(root)
    }

    fun readText(root: File, path: String, charset: Charset = StandardCharsets.UTF_8): String {
        val file = resolvePath(root, path)
        require(file.exists()) { "File does not exist: $path" }
        require(file.isFile) { "Path is not a file: $path" }
        require(file.length() <= config.maxReadBytes) {
            "File is too large to read: ${file.length()} bytes"
        }
        return file.readText(charset)
    }

    fun writeText(
        root: File,
        path: String,
        text: String,
        overwrite: Boolean = true,
        charset: Charset = StandardCharsets.UTF_8,
    ): WorkspaceFileEntry {
        val bytes = text.toByteArray(charset)
        require(bytes.size <= config.maxWriteBytes) {
            "Content is too large to write: ${bytes.size} bytes"
        }
        val file = resolvePath(root, path)
        require(!file.exists() || overwrite) { "File already exists: $path" }
        require(!file.exists() || file.isFile) { "Path is not a file: $path" }
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return file.toEntry(root)
    }

    fun importBytes(root: File, path: String, inputStream: InputStream): WorkspaceFileEntry {
        val file = resolvePath(root, path)
        file.parentFile?.mkdirs()
        val target = if (!file.exists()) file else resolveConflict(file)
        inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
        return target.toEntry(root)
    }

    private fun resolveConflict(file: File): File {
        val (stem, ext) = splitConflictName(file.name)
        var n = 1
        var candidate: File
        do { candidate = File(file.parentFile, "$stem ($n)$ext"); n++ } while (entryExists(candidate))
        return candidate
    }

    /**
     * 删除文件或目录。
     *
     * 自己递归，不用 `deleteRecursively()`。后者进入子目录按 `isDirectory` 判断，会跟随软链接，
     * 失败时又只给一个 false，说不出是哪一项、为什么。这里逐项删，失败立刻带出路径与原因。
     */
    fun delete(root: File, path: String, recursive: Boolean = false): WorkspaceDeleteResult {
        if (path.isBlank() || path == ".") {
            return WorkspaceDeleteResult.failure(
                WorkspaceDeleteFailure.INVALID_PATH,
                path,
                "拒绝删除工作区根目录",
            )
        }
        val file = try {
            resolveEntryPath(root, path)
        } catch (e: IllegalArgumentException) {
            return WorkspaceDeleteResult.failure(WorkspaceDeleteFailure.INVALID_PATH, path, e.message)
        }
        if (file == root.canonicalFile) {
            return WorkspaceDeleteResult.failure(
                WorkspaceDeleteFailure.INVALID_PATH,
                path,
                "拒绝删除工作区根目录",
            )
        }
        val link = Files.isSymbolicLink(file.toPath())
        if (!entryExists(file)) {
            return WorkspaceDeleteResult.failure(WorkspaceDeleteFailure.NOT_FOUND, path, "文件已不存在")
        }
        if (!link && file.isDirectory && !recursive) {
            return WorkspaceDeleteResult.failure(
                WorkspaceDeleteFailure.NEED_RECURSIVE,
                path,
                "目录删除需要 recursive = true",
            )
        }
        return deleteEntry(file, path)
    }

    /** 先删子项再删自己。软链接只删链接本身，不进入目标。 */
    private fun deleteEntry(file: File, relative: String): WorkspaceDeleteResult {
        if (Files.isSymbolicLink(file.toPath()) || !file.isDirectory) {
            return runDelete(file, relative)
        }
        val children = file.listFiles()
        if (children == null) {
            Log.w(TAG, "delete failed path=$relative cannot list directory")
            return WorkspaceDeleteResult.failure(
                WorkspaceDeleteFailure.IO,
                relative,
                "无法读取目录内容",
            )
        }
        children.forEach { child ->
            val result = deleteEntry(child, "$relative/${child.name}")
            if (!result.deleted) return result
        }
        return runDelete(file, relative)
    }

    private fun runDelete(file: File, relative: String): WorkspaceDeleteResult {
        return try {
            Files.delete(file.toPath())
            WorkspaceDeleteResult.success()
        } catch (e: NoSuchFileException) {
            WorkspaceDeleteResult.success()
        } catch (e: DirectoryNotEmptyException) {
            reportFailure(WorkspaceDeleteFailure.NOT_EMPTY, file, relative, e)
        } catch (e: AccessDeniedException) {
            reportFailure(WorkspaceDeleteFailure.PERMISSION_DENIED, file, relative, e)
        } catch (e: FileSystemException) {
            reportFailure(classify(e), file, relative, e)
        } catch (e: IOException) {
            reportFailure(classify(e), file, relative, e)
        }
    }

    /** 失败时把现场写进日志：目标状态、父目录权限、错误类型。 */
    private fun reportFailure(
        reason: WorkspaceDeleteFailure,
        file: File,
        relative: String,
        error: IOException,
    ): WorkspaceDeleteResult {
        val parent = file.parentFile
        Log.w(
            TAG,
            "delete failed path=$relative reason=$reason exists=${file.exists()} " +
                "isDir=${file.isDirectory} canWrite=${file.canWrite()} " +
                "perms=${permissionsOf(file)} parent=${parent?.absolutePath} " +
                "parentCanWrite=${parent?.canWrite()} parentPerms=${permissionsOf(parent)} " +
                "error=${error.javaClass.simpleName}: ${error.message}",
        )
        return WorkspaceDeleteResult.failure(reason, relative, error.message)
    }

    private fun classify(error: IOException): WorkspaceDeleteFailure {
        val text = buildString {
            append(error.message.orEmpty())
            if (error is FileSystemException) append(' ').append(error.reason.orEmpty())
        }
        return when {
            text.contains("Read-only", ignoreCase = true) -> WorkspaceDeleteFailure.READ_ONLY
            text.contains("No space", ignoreCase = true) -> WorkspaceDeleteFailure.IO
            text.contains("busy", ignoreCase = true) -> WorkspaceDeleteFailure.BUSY
            text.contains("File name too long", ignoreCase = true) -> WorkspaceDeleteFailure.NAME_TOO_LONG
            text.contains("Permission denied", ignoreCase = true) -> WorkspaceDeleteFailure.PERMISSION_DENIED
            text.contains("Directory not empty", ignoreCase = true) -> WorkspaceDeleteFailure.NOT_EMPTY
            else -> WorkspaceDeleteFailure.IO
        }
    }

    private fun permissionsOf(file: File?): String {
        if (file == null) return "-"
        return runCatching {
            val perms = Files.getPosixFilePermissions(file.toPath())
            buildString {
                append(if (perms.contains(PosixFilePermission.OWNER_READ)) 'r' else '-')
                append(if (perms.contains(PosixFilePermission.OWNER_WRITE)) 'w' else '-')
                append(if (perms.contains(PosixFilePermission.OWNER_EXECUTE)) 'x' else '-')
                append(if (perms.contains(PosixFilePermission.GROUP_READ)) 'r' else '-')
                append(if (perms.contains(PosixFilePermission.GROUP_WRITE)) 'w' else '-')
                append(if (perms.contains(PosixFilePermission.GROUP_EXECUTE)) 'x' else '-')
                append(if (perms.contains(PosixFilePermission.OTHERS_READ)) 'r' else '-')
                append(if (perms.contains(PosixFilePermission.OTHERS_WRITE)) 'w' else '-')
                append(if (perms.contains(PosixFilePermission.OTHERS_EXECUTE)) 'x' else '-')
            }
        }.getOrDefault("-")
    }

    fun move(root: File, source: String, target: String, overwrite: Boolean = false): WorkspaceFileEntry {
        require(source.isNotBlank() && source != ".") { "Refusing to move workspace root" }
        val sourceFile = resolveEntryPath(root, source)
        val targetFile = resolveEntryPath(root, target)
        val rootFile = root.canonicalFile
        require(sourceFile != rootFile) { "Refusing to move workspace root" }
        require(entryExists(sourceFile)) { "Source does not exist: $source" }
        require(sourceFile.path != targetFile.path) {
            "Source and target are the same: $source"
        }
        require(!(isRealDirectory(sourceFile) && isInsideDirectory(targetFile, sourceFile))) {
            "Cannot move a directory into itself"
        }
        if (entryExists(targetFile)) {
            require(overwrite) { "Target already exists: $target" }
            require(delete(root, target, recursive = true).deleted) {
                "Failed to replace target: $target"
            }
        }
        targetFile.parentFile?.mkdirs()
        if (!sourceFile.renameTo(targetFile)) {
            // 目标落在另一个挂载点(如共享存储)时 rename 会失败, 退化为复制后删除源
            copyTree(sourceFile, targetFile)
            require(delete(root, source, recursive = true).deleted) {
                "Failed to remove source after moving: $source"
            }
        }
        return targetFile.toEntry(root)
    }

    /** 复制文件或目录; 软链接按链接本身复制, 不展开目标。 */
    fun copy(root: File, source: String, target: String, overwrite: Boolean = false): WorkspaceFileEntry {
        require(source.isNotBlank() && source != ".") { "Refusing to copy workspace root" }
        val sourceFile = resolveEntryPath(root, source)
        val targetFile = resolveEntryPath(root, target)
        val rootFile = root.canonicalFile
        require(sourceFile != rootFile) { "Refusing to copy workspace root" }
        require(entryExists(sourceFile)) { "Source does not exist: $source" }
        require(sourceFile.path != targetFile.path) {
            "Source and target are the same: $source"
        }
        require(!(isRealDirectory(sourceFile) && isInsideDirectory(targetFile, sourceFile))) {
            "Cannot copy a directory into itself"
        }
        if (entryExists(targetFile)) {
            require(overwrite) { "Target already exists: $target" }
            require(delete(root, target, recursive = true).deleted) {
                "Failed to replace target: $target"
            }
        }
        targetFile.parentFile?.mkdirs()
        copyTree(sourceFile, targetFile)
        return targetFile.toEntry(root)
    }

    private fun isRealDirectory(file: File): Boolean =
        !Files.isSymbolicLink(file.toPath()) && file.isDirectory

    /** 目标父目录解析软链接后是否落在源目录内部，避免通过软链接把目录复制进自身。 */
    private fun isInsideDirectory(target: File, directory: File): Boolean {
        val directoryPath = directory.canonicalFile.path
        val parentPath = target.parentFile?.canonicalFile?.path ?: return false
        val resolvedPath = if (target.parentFile == null) target.path else "$parentPath${File.separator}${target.name}"
        return resolvedPath == directoryPath || resolvedPath.startsWith(directoryPath + File.separator)
    }

    private fun copyTree(source: File, target: File) {
        val sourcePath = source.toPath()
        val targetPath = target.toPath()
        if (Files.isSymbolicLink(sourcePath)) {
            Files.createSymbolicLink(targetPath, Files.readSymbolicLink(sourcePath))
            return
        }
        if (Files.isRegularFile(sourcePath)) {
            Files.copy(sourcePath, targetPath, StandardCopyOption.COPY_ATTRIBUTES)
            return
        }
        if (Files.isDirectory(sourcePath)) {
            require(target.mkdir() || target.isDirectory) {
                "Failed to create directory: ${target.name}"
            }
            val children = source.listFiles()
                ?: throw IOException("Cannot list directory: ${source.name}")
            children.forEach { child ->
                copyTree(child, File(target, child.name))
            }
            runCatching { Files.setPosixFilePermissions(targetPath, Files.getPosixFilePermissions(sourcePath)) }
            runCatching { Files.setLastModifiedTime(targetPath, Files.getLastModifiedTime(sourcePath)) }
            return
        }
        // 设备节点、FIFO、socket 不复制
    }

    fun glob(root: File, pattern: String, path: String = ""): List<WorkspaceFileEntry> {
        require(pattern.isNotBlank()) { "Glob pattern is required" }
        val start = resolvePath(root, path)
        require(start.exists()) { "Path does not exist: $path" }
        val matcher = FileSystems.getDefault().getPathMatcher("glob:$pattern")
        return walk(start) { paths ->
            paths
                .filter { Files.isRegularFile(it) || Files.isDirectory(it) }
                .filter { !it.toFile().name.startsWith(".l2s.") }
                .filter { matcher.matches(root.toPath().relativize(it).normalizeForMatch()) }
                .take(config.maxListEntries)
                .map { it.toFile().toEntry(root) }
                .toList()
        }
    }

    fun grep(
        root: File,
        query: String,
        path: String = "",
        regex: Boolean = false,
        ignoreCase: Boolean = true,
        includeGlob: String? = null,
    ): List<WorkspaceSearchMatch> {
        require(query.isNotBlank()) { "Search query is required" }
        val start = resolvePath(root, path)
        require(start.exists()) { "Path does not exist: $path" }
        val options = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        val matcher = if (regex) Regex(query, options) else Regex(Regex.escape(query), options)
        val includeMatcher = includeGlob
            ?.takeIf { it.isNotBlank() }
            ?.let { FileSystems.getDefault().getPathMatcher("glob:$it") }

        val results = mutableListOf<WorkspaceSearchMatch>()
        walk(start) { paths ->
            paths
                .filter { Files.isRegularFile(it) }
                .filter { !it.toFile().name.startsWith(".l2s.") }
                .forEach { path ->
                    if (results.size >= config.maxSearchResults) return@forEach
                    if (includeMatcher != null &&
                        !includeMatcher.matches(root.toPath().relativize(path).normalizeForMatch())
                    ) {
                        return@forEach
                    }
                    val file = path.toFile()
                    if (file.length() > config.maxReadBytes) return@forEach
                    file.useLines(StandardCharsets.UTF_8) { lines ->
                        lines.forEachIndexed { index, line ->
                            if (results.size >= config.maxSearchResults) return@useLines
                            if (matcher.containsMatchIn(line)) {
                                results += WorkspaceSearchMatch(
                                    path = file.relativePath(root),
                                    line = index + 1,
                                    text = line,
                                )
                            }
                        }
                    }
                }
        }
        return results
    }

    private fun <T> walk(start: File, block: (Sequence<Path>) -> T): T =
        Files.walk(start.toPath()).use { stream ->
            block(stream.iterator().asSequence())
        }

    private fun entryExists(file: File): Boolean =
        Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS) || file.exists()

    /**
     * 解析单个条目的路径，只做词法归一化，不展开最后一段软链接。
     * 父目录通过 canonical 解析做越界检查，因此中间软链接仍不能逃出工作区根。
     */
    private fun resolveEntryPath(root: File, path: String): File {
        root.mkdirs()
        val normalized = path
            .replace('\\', '/')
            .trim()
            .trimStart('/')
            .ifBlank { "." }
        require(!normalized.contains('\u0000')) { "Path contains invalid character" }
        val rootFile = root.canonicalFile
        val parts = ArrayDeque<String>()
        normalized.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> {
                    if (parts.isEmpty()) throw IllegalArgumentException("Path escapes workspace root: $path")
                    parts.removeLast()
                }
                else -> parts.addLast(part)
            }
        }
        if (parts.isEmpty()) return rootFile
        val target = File(rootFile, parts.joinToString(File.separator))
        val parentCanonical = target.parentFile?.canonicalFile
        if (parentCanonical != null) {
            val rootPath = rootFile.path
            require(parentCanonical.path == rootPath || parentCanonical.path.startsWith(rootPath + File.separator)) {
                "Path escapes workspace root: $path"
            }
        }
        return target
    }

    private fun resolvePath(root: File, path: String): File {
        root.mkdirs()
        val normalized = path
            .replace('\\', '/')
            .trim()
            .trimStart('/')
            .ifBlank { "." }
        require(!normalized.contains('\u0000')) { "Path contains invalid character" }

        val rootFile = root.canonicalFile
        val target = if (normalized == ".") rootFile else File(rootFile, normalized).canonicalFile
        val rootPath = rootFile.path
        val targetPath = target.path
        require(targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)) {
            "Path escapes workspace root: $path"
        }
        return target
    }

    fun resolve(root: File, path: String): File = resolvePath(root, path)

    private fun File.toEntry(root: File): WorkspaceFileEntry = WorkspaceFileEntry(
        path = relativePath(root),
        name = name,
        isDirectory = isDirectory,
        sizeBytes = if (isFile) length() else 0L,
        updatedAt = lastModified(),
    )

    private fun File.relativePath(root: File): String {
        val rootCanonical = root.canonicalFile
        val parentCanonical = (parentFile ?: rootCanonical).canonicalFile
        return File(parentCanonical, name).relativeTo(rootCanonical).path.replace(File.separatorChar, '/')
    }

    private fun Path.normalizeForMatch(): Path =
        FileSystems.getDefault().getPath(relativeToString())

    private fun Path.relativeToString(): String =
        joinToString("/") { it.name }
}


/** 重名追加后缀时拆分名称与扩展名；点文件如 `.bashrc` 整名作为主名。 */
fun splitConflictName(name: String): Pair<String, String> {
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(0, dot) to name.substring(dot) else name to ""
}
