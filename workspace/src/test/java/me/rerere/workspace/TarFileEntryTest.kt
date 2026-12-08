package me.rerere.workspace

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** 整包导出用的大文件条目：不能整文件读进内存，解包后字节要一致。 */
class TarFileEntryTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `file 条目流式写入并原样解出`() {
        val payload = ByteArray(700_000) { index -> (index % 251).toByte() }
        val source = folder.newFile("clip.bin").apply { writeBytes(payload) }

        val archive = ByteArrayOutputStream()
        GZIPOutputStream(archive).use { gzip ->
            val writer = TarArchive.TarWriter(gzip)
            writer.bytes("manifest.json", "{}".toByteArray(Charsets.UTF_8))
            writer.file("files/clip.bin", source)
            writer.finish()
        }

        val target = folder.newFolder("extracted")
        val count = GZIPInputStream(archive.toByteArray().inputStream()).use { input ->
            TarArchive.extract(input, target)
        }

        assertEquals(2, count)
        assertArrayEquals(payload, File(target, "files/clip.bin").readBytes())
        assertEquals("{}", File(target, "manifest.json").readText(Charsets.UTF_8))
    }

    /** 回归：file 条目只补一次 padding，产出标准 tar。双 padding 会让标准读取器错位。 */
    @Test
    fun `file 条目只补一次 padding，条目偏移符合标准 tar`() {
        val a = folder.newFile("a.bin").apply { writeBytes(ByteArray(1000)) }
        val b = folder.newFile("b.txt").apply { writeBytes(ByteArray(500)) }

        val archive = ByteArrayOutputStream()
        GZIPOutputStream(archive).use { gzip ->
            val writer = TarArchive.TarWriter(gzip)
            writer.bytes("manifest.json", "{}".toByteArray(Charsets.UTF_8))
            writer.file("files/a.bin", a)
            writer.file("files/b.txt", b)
            writer.finish()
        }

        val tar = GZIPInputStream(archive.toByteArray().inputStream()).use { it.readBytes() }
        // manifest：头 0..512，数据 512..514，pad 514..1024
        // a.bin：头 1024..1536，数据 1536..2536，pad 2536..2560（1000%512=488，pad=24）
        // b.txt 头应在 2560；双 padding 会跑到 2584
        val name = tar.copyOfRange(2560, 2560 + 100).toString(Charsets.US_ASCII).trimEnd('\u0000')
        assertEquals("files/b.txt", name)
    }
}
