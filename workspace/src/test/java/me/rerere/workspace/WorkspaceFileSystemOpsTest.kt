package me.rerere.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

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

    @Test
    fun `delete removes symlink itself without touching target`() {
        val root = tmp.newFolder("root")
        val real = File(root, "real").apply { mkdirs() }
        File(real, "keep.txt").writeText("keep")
        Files.createSymbolicLink(File(root, "link").toPath(), File("real").toPath())

        val result = fileSystem.delete(root, "link", recursive = true)

        assertTrue(result.deleted)
        assertFalse(File(root, "link").exists())
        assertTrue(File(real, "keep.txt").exists())
    }

    @Test
    fun `move renames symlink without moving target`() {
        val root = tmp.newFolder("root")
        File(root, "real.txt").writeText("keep")
        Files.createSymbolicLink(File(root, "link").toPath(), File("real.txt").toPath())

        val entry = fileSystem.move(root, "link", "moved")

        assertEquals("moved", entry.path)
        assertTrue(Files.isSymbolicLink(File(root, "moved").toPath()))
        assertTrue(File(root, "real.txt").exists())
        assertEquals("keep", File(root, "real.txt").readText())
    }

    @Test
    fun `copy duplicates symlink itself`() {
        val root = tmp.newFolder("root")
        File(root, "real.txt").writeText("keep")
        Files.createSymbolicLink(File(root, "link").toPath(), File("real.txt").toPath())

        fileSystem.copy(root, "link", "copy")

        assertTrue(Files.isSymbolicLink(File(root, "copy").toPath()))
        assertTrue(File(root, "link").exists())
        assertEquals("keep", File(root, "real.txt").readText())
    }

    @Test
    fun `delete refuses path that normalizes to workspace root`() {
        val root = tmp.newFolder("root")
        File(root, "keep.txt").writeText("keep")

        val result = fileSystem.delete(root, "sub/..", recursive = true)

        assertFalse(result.deleted)
        assertEquals(WorkspaceDeleteFailure.INVALID_PATH, result.failure)
        assertTrue(File(root, "keep.txt").exists())
    }

    @Test
    fun `copy keeps executable permission`() {
        val root = tmp.newFolder("root")
        val source = File(root, "run.sh").apply { writeText("#!/bin/sh\n") }
        Files.setPosixFilePermissions(
            source.toPath(),
            setOf(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.OWNER_EXECUTE,
            ),
        )

        val entry = fileSystem.copy(root, "run.sh", "copy.sh")

        assertTrue(File(root, entry.path).canExecute())
    }

    @Test
    fun `import conflict keeps dotfile name`() {
        val root = tmp.newFolder("root")
        fileSystem.importBytes(root, ".bashrc", ByteArrayInputStream("a".toByteArray()))
        val second = fileSystem.importBytes(root, ".bashrc", ByteArrayInputStream("b".toByteArray()))

        assertEquals(".bashrc (1)", second.name)
    }

    @Test
    fun `list is not truncated by maxListEntries`() {
        val root = tmp.newFolder("root")
        File(root, "a.txt").writeText("a")
        File(root, "b.txt").writeText("b")
        File(root, "c.txt").writeText("c")
        val small = WorkspaceFileSystem(WorkspaceConfig(maxListEntries = 2))

        assertEquals(3, small.list(root).size)
    }

    @Test
    fun `deleteTree does not follow symlink`() {
        val outside = tmp.newFolder("outside")
        File(outside, "keep.txt").writeText("keep")
        val root = tmp.newFolder("root")
        Files.createSymbolicLink(File(root, "link").toPath(), outside.toPath())
        val manager = WorkspaceManager(baseDir = tmp.newFolder("workspaces"))

        assertTrue(manager.deleteTree(root))

        assertTrue(File(outside, "keep.txt").exists())
        assertFalse(root.exists())
    }
}
