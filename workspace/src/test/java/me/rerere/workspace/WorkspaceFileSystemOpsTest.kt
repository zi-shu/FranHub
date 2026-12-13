package me.rerere.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 新建目录、改名、复制这三类文件操作。 */
class WorkspaceFileSystemOpsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val fileSystem = WorkspaceFileSystem()

    @Test
    fun `create directory creates one level and refuses duplicates`() {
        val root = tmp.newFolder("root")

        val entry = fileSystem.createDirectory(root, "notes")

        assertTrue(entry.isDirectory)
        assertEquals("notes", entry.path)
        assertTrue(fileSystem.exists(root, "notes"))
        assertFalse(fileSystem.exists(root, "missing"))
        assertThrows(IllegalArgumentException::class.java) {
            fileSystem.createDirectory(root, "notes")
        }
    }

    @Test
    fun `move renames a file and keeps its content`() {
        val root = tmp.newFolder("root")
        File(root, "a.txt").writeText("hello")

        val entry = fileSystem.move(root, "a.txt", "b.txt")

        assertEquals("b.txt", entry.path)
        assertFalse(File(root, "a.txt").exists())
        assertEquals("hello", File(root, "b.txt").readText())
    }

    @Test
    fun `move creates the target parent directory`() {
        val root = tmp.newFolder("root")
        File(root, "a.txt").writeText("hello")

        fileSystem.move(root, "a.txt", "nested/dir/a.txt")

        assertEquals("hello", File(root, "nested/dir/a.txt").readText())
    }

    @Test
    fun `move refuses to put a directory inside itself`() {
        val root = tmp.newFolder("root")
        File(root, "train/notes.md").apply { parentFile?.mkdirs() }.writeText("x")

        assertThrows(IllegalArgumentException::class.java) {
            fileSystem.move(root, "train", "train/inner")
        }
        assertTrue(File(root, "train/notes.md").exists())
    }

    @Test
    fun `copy keeps the source and duplicates the content`() {
        val root = tmp.newFolder("root")
        File(root, "a.txt").writeText("hello")

        val entry = fileSystem.copy(root, "a.txt", "b.txt")

        assertEquals("b.txt", entry.path)
        assertEquals("hello", File(root, "a.txt").readText())
        assertEquals("hello", File(root, "b.txt").readText())
    }

    @Test
    fun `copy duplicates a directory tree`() {
        val root = tmp.newFolder("root")
        File(root, "src/one.txt").apply { parentFile?.mkdirs() }.writeText("1")
        File(root, "src/nested/two.txt").apply { parentFile?.mkdirs() }.writeText("2")

        fileSystem.copy(root, "src", "dst")

        assertEquals("1", File(root, "dst/one.txt").readText())
        assertEquals("2", File(root, "dst/nested/two.txt").readText())
        assertEquals("1", File(root, "src/one.txt").readText())
        assertFalse(File(root, "dst/src").exists())
    }

    @Test
    fun `copy refuses to duplicate a directory into itself`() {
        val root = tmp.newFolder("root")
        File(root, "src/a.txt").apply { parentFile?.mkdirs() }.writeText("a")

        assertThrows(IllegalArgumentException::class.java) {
            fileSystem.copy(root, "src", "src/inner")
        }
        assertFalse(File(root, "src/inner").exists())
    }

    @Test
    fun `copy overwrites the target only when asked`() {
        val root = tmp.newFolder("root")
        File(root, "a.txt").writeText("new")
        File(root, "b.txt").writeText("old")

        assertThrows(IllegalArgumentException::class.java) {
            fileSystem.copy(root, "a.txt", "b.txt")
        }
        assertEquals("old", File(root, "b.txt").readText())

        fileSystem.copy(root, "a.txt", "b.txt", overwrite = true)
        assertEquals("new", File(root, "b.txt").readText())
    }

    @Test
    fun `backend exposes create copy rename and exists`() {
        val manager = WorkspaceManager(baseDir = tmp.newFolder("workspaces"))
        val backend = manager.backend("test-workspace")

        backend.createDirectory(WorkspaceStorageArea.FILES, "docs")
        backend.writeText("docs/a.txt", "hello", overwrite = true)

        assertTrue(backend.exists(WorkspaceStorageArea.FILES, "docs/a.txt"))
        assertFalse(backend.exists(WorkspaceStorageArea.FILES, "docs/missing.txt"))

        backend.copyFile(WorkspaceStorageArea.FILES, "docs/a.txt", "docs/b.txt")
        backend.renameFile(WorkspaceStorageArea.FILES, "docs/b.txt", "docs/c.txt")

        assertEquals("hello", backend.readText("docs/a.txt"))
        assertEquals("hello", backend.readText("docs/c.txt"))
        assertFalse(backend.exists(WorkspaceStorageArea.FILES, "docs/b.txt"))
    }
}
