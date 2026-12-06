package me.rerere.rikkahub.data.workspace

import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkspaceManifestTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Before
    fun clearCache() {
        // 哈希缓存按路径 + size + mtime 命中，用例之间必须清掉，否则读到上一个用例的结果
        WorkspaceManifest.clearHashCache()
    }

    private fun write(path: String, content: String = "x"): File {
        val file = File(folder.root, path)
        file.parentFile?.mkdirs()
        file.writeText(content)
        return file
    }

    @Test
    fun `walk lists files and directories sorted by path`() {
        write("b.txt")
        write("a/inner.txt")
        val entries = WorkspaceManifest.walk(folder.root, emptySet(), hash = false)
        assertEquals(listOf("a", "a/inner.txt", "b.txt"), entries.map { it.path })
        assertTrue(entries.first { it.path == "a" }.isDir)
        assertFalse(entries.first { it.path == "b.txt" }.isDir)
    }

    @Test
    fun `walk skips excluded directories`() {
        write(".git/config")
        write("node_modules/pkg/index.js")
        write("keep.txt")
        val excludes = WorkspaceManifest.DEFAULT_EXCLUDES.toSet()
        val entries = WorkspaceManifest.walk(folder.root, excludes, hash = false)
        assertEquals(listOf("keep.txt"), entries.map { it.path })
    }

    @Test
    fun `walk skips internal l2s cache files`() {
        write(".l2s.cache")
        write("real.txt")
        val entries = WorkspaceManifest.walk(folder.root, emptySet(), hash = false)
        assertEquals(listOf("real.txt"), entries.map { it.path })
    }

    @Test
    fun `walk hashes file content`() {
        write("hello.txt", "hello")
        val entry = WorkspaceManifest.walk(folder.root, emptySet(), hash = true).single { it.path == "hello.txt" }
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", entry.sha256)
    }

    @Test
    fun `walk leaves sha256 null when hashing is off`() {
        write("hello.txt", "hello")
        val entry = WorkspaceManifest.walk(folder.root, emptySet(), hash = false).single()
        assertNull(entry.sha256)
    }

    @Test
    fun `parseExcludes falls back to defaults only when parameter is absent`() {
        assertEquals(WorkspaceManifest.DEFAULT_EXCLUDES.toSet(), WorkspaceManifest.parseExcludes(null))
        assertEquals(emptySet<String>(), WorkspaceManifest.parseExcludes(""))
        assertEquals(setOf("a", "b"), WorkspaceManifest.parseExcludes("a, b ,"))
    }

    @Test
    fun `page reports more pages when entries remain`() {
        val entries = (1..5).map { WorkspaceManifestEntry("f$it", isDir = false, sizeBytes = 1, mtime = 0) }
        val page = WorkspaceManifest.page(entries, offset = 0, limit = 2)
        assertEquals(listOf("f1", "f2"), page.entries.map { it.path })
        assertTrue(page.hasMore)
        assertEquals(2, page.nextOffset)
    }

    @Test
    fun `last page has no next offset`() {
        val entries = (1..5).map { WorkspaceManifestEntry("f$it", isDir = false, sizeBytes = 1, mtime = 0) }
        val page = WorkspaceManifest.page(entries, offset = 4, limit = 2)
        assertEquals(listOf("f5"), page.entries.map { it.path })
        assertFalse(page.hasMore)
        assertNull(page.nextOffset)
    }

    @Test
    fun `offset past the end yields an empty page`() {
        val entries = (1..3).map { WorkspaceManifestEntry("f$it", isDir = false, sizeBytes = 1, mtime = 0) }
        val page = WorkspaceManifest.page(entries, offset = 99, limit = 2)
        assertTrue(page.entries.isEmpty())
        assertFalse(page.hasMore)
    }

    @Test
    fun `page size is clamped to the allowed range`() {
        val entries = (1..3).map { WorkspaceManifestEntry("f$it", isDir = false, sizeBytes = 1, mtime = 0) }
        assertEquals(1, WorkspaceManifest.page(entries, offset = 0, limit = 0).entries.size)
        assertEquals(3, WorkspaceManifest.page(entries, offset = 0, limit = 99_999).entries.size)
    }

    @Test
    fun `hash cache is refreshed when size or mtime changes`() {
        val file = write("a.txt", "one")
        val first = WorkspaceManifest.walk(folder.root, emptySet(), hash = true)
            .single { it.path == "a.txt" }
        file.writeText("two")
        file.setLastModified(first.mtime + 5_000)
        val second = WorkspaceManifest.walk(folder.root, emptySet(), hash = true)
            .single { it.path == "a.txt" }
        assertNotEquals(first.sha256, second.sha256)
        assertEquals(WorkspaceManifest.sha256("two".toByteArray()), second.sha256)
    }
}
