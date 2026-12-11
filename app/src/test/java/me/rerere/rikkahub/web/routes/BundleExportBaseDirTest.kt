package me.rerere.rikkahub.web.routes

import me.rerere.rikkahub.web.BadRequestException
import me.rerere.rikkahub.web.NotFoundException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 导出前判会话文件夹目录的规则：
 * 按 folderId 导出时目录可以不存在（只搬会话）；按 path 导出时目录必须存在。
 *
 * 临时目录放在模块的 build 下，不用系统临时目录：本机构建环境拒绝写 %TEMP%。
 */
class BundleExportBaseDirTest {

    private val created = mutableListOf<File>()

    private fun newRoot(): File {
        val root = File("build/tmp/bundle-export-base-dir-test/root-${System.nanoTime()}").canonicalFile
        assertTrue("无法创建测试目录：$root", root.mkdirs())
        created += root
        return root
    }

    @After
    fun cleanUp() {
        created.forEach { runCatching { it.deleteRecursively() } }
    }

    @Test
    fun `文件夹来源缺目录时按空文件集继续`() {
        val root = newRoot()

        val baseDir = resolveExportBaseDir(
            rootDir = root,
            relativePath = "assistant-222222/folder-111111",
            folderScoped = true,
        )

        assertEquals(File(root, "assistant-222222/folder-111111").canonicalFile, baseDir)
        assertFalse(baseDir.isDirectory)
    }

    @Test
    fun `path 来源缺目录时仍然报找不到`() {
        val root = newRoot()

        try {
            resolveExportBaseDir(root, "assistant-222222/folder-111111", folderScoped = false)
            throw AssertionError("缺目录却没有报错")
        } catch (expected: NotFoundException) {
            assertTrue(expected.message.contains("folder-111111"))
        }
    }

    @Test
    fun `目录存在时两种来源都正常返回`() {
        val root = newRoot()
        File(root, "assistant-222222/folder-111111").mkdirs()

        val fromFolder = resolveExportBaseDir(root, "assistant-222222/folder-111111", folderScoped = true)
        val fromPath = resolveExportBaseDir(root, "assistant-222222/folder-111111", folderScoped = false)

        assertTrue(fromFolder.isDirectory)
        assertTrue(fromPath.isDirectory)
    }

    @Test
    fun `越界路径一律拒绝`() {
        val root = newRoot()

        try {
            resolveExportBaseDir(root, "../outside", folderScoped = true)
            throw AssertionError("越界路径没有被拒绝")
        } catch (expected: BadRequestException) {
            assertTrue(expected.message.contains("escapes"))
        }
    }
}
