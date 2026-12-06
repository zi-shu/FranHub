package me.rerere.rikkahub.data.workspace

import java.io.File
import java.io.InputStream
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 工作区清单的一条记录。
 *
 * [path] 一律用 `/` 分隔，相对工作区文件区根目录，与执行环境内的绝对路径只差一个挂载前缀。
 */
data class WorkspaceManifestEntry(
    val path: String,
    val isDir: Boolean,
    val sizeBytes: Long,
    val mtime: Long,
    val sha256: String? = null,
)

/** 一页清单。分页基于按路径排序后的完整列表，`nextOffset` 为下一页起点。 */
data class WorkspaceManifestPage(
    val entries: List<WorkspaceManifestEntry>,
    val nextOffset: Int?,
    val hasMore: Boolean,
    val truncated: Boolean,
)

/**
 * 工作区清单的生成与分页。
 *
 * 清单不走 [me.rerere.workspace.WorkspaceBackend.listFiles]：那个接口每个目录最多返回
 * `WorkspaceConfig.maxListEntries` 条且静默截断，大目录会漏文件而调用方收不到任何信号。
 * 本地工作区直接遍历宿主机目录，只有远端工作区才退回逐目录列举，并把截断显式报出来。
 */
object WorkspaceManifest {
    /** 默认跳过的目录名。这些目录里没有需要交接的内容，遍历它们只会拖慢速度。 */
    val DEFAULT_EXCLUDES = listOf(
        ".git",
        "node_modules",
        "build",
        ".gradle",
        "__pycache__",
        ".idea",
        ".dsh-build",
    )

    const val MAX_PAGE_SIZE = 5000

    /** 单个文件算过的哈希，size 与 mtime 都对得上才复用。大工作区第一轮之后就不再读内容。 */
    private data class CachedHash(val sizeBytes: Long, val mtime: Long, val sha256: String)

    private val hashCache = ConcurrentHashMap<String, CachedHash>()
    private const val MAX_HASH_CACHE_ENTRIES = 200_000

    /** `exclude` 参数为 null 时用默认表，传空串表示不排除任何目录。 */
    fun parseExcludes(raw: String?): Set<String> {
        if (raw == null) return DEFAULT_EXCLUDES.toSet()
        return raw.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /**
     * 递归列出 [root] 下的全部文件与目录，按相对路径排序。
     *
     * 用 `walkFileTree`：每个条目只做一次 stat，属性和符号链接判定都在这一次里拿到。
     * 之前逐条调 `canonicalFile` 校验是否越界，每条路径都要解析整串目录，几千个文件要二十多秒。
     * 不跟随符号链接，因此也不存在指回上层导致的死循环。
     */
    fun walk(root: File, excludes: Set<String>, hash: Boolean): List<WorkspaceManifestEntry> {
        if (!root.isDirectory) return emptyList()
        val rootPath = root.toPath()
        val entries = ArrayList<WorkspaceManifestEntry>(1024)
        Files.walkFileTree(
            rootPath,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (dir != rootPath && dir.fileName?.toString() in excludes) {
                        return FileVisitResult.SKIP_SUBTREE
                    }
                    if (dir != rootPath) {
                        entries.add(
                            WorkspaceManifestEntry(
                                path = relativePath(rootPath, dir),
                                isDir = true,
                                sizeBytes = 0L,
                                mtime = attrs.lastModifiedTime().toMillis(),
                                sha256 = null,
                            )
                        )
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isSymbolicLink || !attrs.isRegularFile) return FileVisitResult.CONTINUE
                    if (file.fileName?.toString().orEmpty().startsWith(".l2s.")) return FileVisitResult.CONTINUE
                    val size = attrs.size()
                    val mtime = attrs.lastModifiedTime().toMillis()
                    entries.add(
                        WorkspaceManifestEntry(
                            path = relativePath(rootPath, file),
                            isDir = false,
                            sizeBytes = size,
                            mtime = mtime,
                            sha256 = null,
                        )
                    )
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                    FileVisitResult.CONTINUE
            },
        )
        entries.sortBy { it.path }
        if (hash) fillHashes(rootPath, entries)
        return entries
    }

    /**
     * 并行算哈希。
     *
     * 大工作区是「很多小文件」的形态，瓶颈在逐个 open/read/close，不在算力。
     * 单线程每文件约 5 ms，四个线程能压到四分之一左右。线程数封顶 4，再多会和手机其它任务抢 I/O。
     */
    private fun fillHashes(rootPath: Path, entries: MutableList<WorkspaceManifestEntry>) {
        val targets = entries.indices.filter { !entries[it].isDir }
        if (targets.isEmpty()) return
        if (targets.size < 64) {
            for (index in targets) {
                val entry = entries[index]
                entries[index] = entry.copy(sha256 = hashOf(rootPath.resolve(entry.path), entry.sizeBytes, entry.mtime))
            }
            return
        }

        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val pool = Executors.newFixedThreadPool(threads)
        try {
            val futures = targets.map { index ->
                val entry = entries[index]
                index to pool.submit<String?> {
                    hashOf(rootPath.resolve(entry.path), entry.sizeBytes, entry.mtime)
                }
            }
            for ((index, future) in futures) {
                entries[index] = entries[index].copy(sha256 = runCatching { future.get() }.getOrNull())
            }
        } finally {
            pool.shutdown()
        }
    }

    /** 相对 [root] 的路径，分隔符统一成 `/`。 */
    fun relativePath(root: Path, file: Path): String =
        root.relativize(file).toString().replace(File.separatorChar, '/')

    /**
     * 单文件哈希，带 size + mtime 缓存。文件没变就不重复读内容。
     * 读失败时返回 null，不抛异常：一个读不了的文件不该让整份清单失败。
     */
    private fun hashOf(path: Path, size: Long, mtime: Long): String? {
        val key = path.toString()
        val cached = hashCache[key]
        if (cached != null && cached.sizeBytes == size && cached.mtime == mtime) return cached.sha256
        val digest = runCatching { sha256(path) }.getOrNull() ?: return null
        if (hashCache.size < MAX_HASH_CACHE_ENTRIES) {
            hashCache[key] = CachedHash(size, mtime, digest)
        }
        return digest
    }

    /** 测试用：清掉缓存，确保读到的是磁盘当前内容。 */
    fun clearHashCache() = hashCache.clear()

    fun page(all: List<WorkspaceManifestEntry>, offset: Int, limit: Int): WorkspaceManifestPage {
        val size = limit.coerceIn(1, MAX_PAGE_SIZE)
        val start = offset.coerceIn(0, all.size)
        val end = (start + size).coerceAtMost(all.size)
        val hasMore = end < all.size
        return WorkspaceManifestPage(
            entries = all.subList(start, end).toList(),
            nextOffset = if (hasMore) end else null,
            hasMore = hasMore,
            truncated = false,
        )
    }

    fun sha256(file: File): String = file.inputStream().use { sha256(it) }

    fun sha256(path: Path): String = Files.newInputStream(path).use { sha256(it) }

    fun sha256(bytes: ByteArray): String = digest().digest(bytes).toHex()

    private fun sha256(input: InputStream): String {
        val digest = digest()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().toHex()
    }

    private fun digest(): MessageDigest = MessageDigest.getInstance("SHA-256")

    private fun ByteArray.toHex(): String = joinToString(separator = "") { byte -> "%02x".format(byte) }

}
