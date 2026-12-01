package me.rerere.rikkahub.data.chat

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.uuid.Uuid

class ChatDraftStoreTest {

    private val rootDir = Files.createTempDirectory("chat-draft-test").toFile()

    @After
    fun tearDown() {
        rootDir.deleteRecursively()
    }

    private fun newStore() = ChatDraftStore(rootDir)

    @Test
    fun `save then load returns the draft text`() = runBlocking {
        val store = newStore()
        val id = Uuid.random()
        val assistant = Uuid.random()

        store.save(id, assistant, "写了一半的消息")

        assertEquals("写了一半的消息", store.load(id))
    }

    @Test
    fun `blank text removes the draft`() = runBlocking {
        val store = newStore()
        val id = Uuid.random()
        val assistant = Uuid.random()

        store.save(id, assistant, "有内容")
        store.save(id, assistant, "   \n  ")

        assertNull(store.load(id))
        assertTrue(store.drafts.value.isEmpty())
    }

    @Test
    fun `text is capped at max length`() = runBlocking {
        val store = newStore()
        val id = Uuid.random()
        val longText = "a".repeat(ChatDraftStore.MAX_TEXT_LENGTH + 500)

        store.save(id, Uuid.random(), longText)

        assertEquals(ChatDraftStore.MAX_TEXT_LENGTH, store.load(id)!!.length)
    }

    @Test
    fun `oldest drafts are evicted beyond the conversation cap`() = runBlocking {
        val store = newStore()
        val assistant = Uuid.random()

        repeat(ChatDraftStore.MAX_CONVERSATIONS + 10) { index ->
            store.save(Uuid.random(), assistant, "draft-$index")
        }

        assertEquals(ChatDraftStore.MAX_CONVERSATIONS, store.drafts.value.size)
    }

    @Test
    fun `clear removes a single draft`() = runBlocking {
        val store = newStore()
        val keep = Uuid.random()
        val drop = Uuid.random()
        val assistant = Uuid.random()

        store.save(keep, assistant, "保留")
        store.save(drop, assistant, "删除")

        store.clear(drop)

        assertNull(store.load(drop))
        assertEquals("保留", store.load(keep))
    }

    @Test
    fun `new store instance reloads drafts from disk`() = runBlocking {
        val id = Uuid.random()
        val assistant = Uuid.random()

        newStore().save(id, assistant, "重启后还在")
        val reloaded = newStore()

        assertEquals("重启后还在", reloaded.load(id))
    }

    @Test
    fun `corrupted file is quarantined and returns empty`() = runBlocking {
        File(rootDir, ChatDraftStore.FILE_NAME).writeText("not json at all")

        val store = newStore()

        assertNull(store.load(Uuid.random()))
        val quarantined = rootDir.listFiles()!!.filter { it.name.startsWith(ChatDraftStore.FILE_NAME + ".corrupt-") }
        assertEquals(1, quarantined.size)
    }

    @Test
    fun `draft file is valid json after save`() = runBlocking {
        val store = newStore()
        store.save(Uuid.random(), Uuid.random(), "序列化检查")

        val file = File(rootDir, ChatDraftStore.FILE_NAME)
        assertTrue(file.isFile)
        assertTrue(file.readText().contains("序列化检查"))
    }

    @Test
    fun `draft keeps folder id and follows folder change`() = runBlocking {
        val store = newStore()
        val id = Uuid.random()
        val assistant = Uuid.random()
        val folder = Uuid.random()

        store.save(id, assistant, "文件夹里的草稿", folder)
        assertEquals(folder.toString(), store.entryOf(id)?.folderId)

        store.save(id, assistant, "文件夹里的草稿", null)
        assertNull(store.entryOf(id)?.folderId)
    }

    @Test
    fun `unchanged draft does not rewrite the file`() = runBlocking {
        val store = newStore()
        val id = Uuid.random()
        val assistant = Uuid.random()

        store.save(id, assistant, "同样的内容")
        val first = store.entryOf(id)!!.updatedAt
        Thread.sleep(5)
        store.save(id, assistant, "同样的内容")

        assertEquals(first, store.entryOf(id)!!.updatedAt)
    }

    @Test
    fun `ask answers are saved and cleared per tool call`() = runBlocking {
        val store = newStore()

        store.saveAskAnswer("conv-1", "tool-1", "q1", "答案一")
        store.saveAskAnswer("conv-1", "tool-1", "q2", "答案二")
        store.saveAskAnswer("conv-2", "tool-2", "q1", "别的工具")

        assertEquals("答案一", store.loadAskAnswer("conv-1", "tool-1", "q1"))
        assertEquals("答案二", store.loadAskAnswer("conv-1", "tool-1", "q2"))

        store.clearAskAnswers("conv-1", "tool-1")

        assertNull(store.loadAskAnswer("conv-1", "tool-1", "q1"))
        assertNull(store.loadAskAnswer("conv-1", "tool-1", "q2"))
        assertEquals("别的工具", store.loadAskAnswer("conv-2", "tool-2", "q1"))
    }

    @Test
    fun `ask answers survive store reload`() = runBlocking {
        newStore().saveAskAnswer("conv", "tool", "q", "重启后还在")

        assertEquals("重启后还在", newStore().loadAskAnswer("conv", "tool", "q"))
    }

    @Test
    fun `blank ask answer removes the entry`() = runBlocking {
        val store = newStore()
        store.saveAskAnswer("conv", "tool", "q", "先写")
        store.saveAskAnswer("conv", "tool", "q", "   ")

        assertNull(store.askAnswerOf("conv", "tool", "q"))
    }

    @Test
    fun `version 1 file without folder and ask answers still loads`() = runBlocking {
        val id = Uuid.random()
        val assistant = Uuid.random()
        File(rootDir, ChatDraftStore.FILE_NAME).writeText(
            """{"version":1,"drafts":{"$id":{"assistantId":"$assistant","text":"旧格式","updatedAt":1}}}"""
        )

        val store = newStore()

        assertEquals("旧格式", store.load(id))
        assertNull(store.entryOf(id)?.folderId)
    }

    @Test
    fun `deleting a folder moves its drafts back to unfiled`() = runBlocking {
        val store = newStore()
        val id = Uuid.random()
        val assistant = Uuid.random()
        val folder = Uuid.random()

        store.save(id, assistant, "文件夹里的草稿", folder)
        store.clearFolder(folder)

        assertEquals("文件夹里的草稿", store.load(id))
        assertNull(store.entryOf(id)?.folderId)
    }

    @Test
    fun `draft keeps attachment paths`() = runBlocking {
        val store = newStore()
        val id = Uuid.random()
        val assistant = Uuid.random()
        val attachments = listOf(
            ChatDraftAttachment(type = "image", url = "file:///data/upload/a.png"),
            ChatDraftAttachment(
                type = "document",
                url = "file:///data/upload/b.pdf",
                fileName = "b.pdf",
                mime = "application/pdf",
            ),
        )

        store.save(id, assistant, "带附件", attachments = attachments)

        assertEquals(attachments, store.entryOf(id)?.attachments)
        assertEquals(attachments, newStore().entryOf(id)?.attachments)
    }

    @Test
    fun `attachments alone keep the draft alive`() = runBlocking {
        val store = newStore()
        val id = Uuid.random()

        store.save(
            id,
            Uuid.random(),
            "",
            attachments = listOf(ChatDraftAttachment(type = "image", url = "file:///data/upload/a.png")),
        )

        assertNotNull(store.entryOf(id))
    }

    @Test
    fun `deleting a conversation clears only its ask answers`() = runBlocking {
        val store = newStore()
        store.saveAskAnswer("conv-1", "tool-1", "q1", "会话一")
        store.saveAskAnswer("conv-2", "tool-2", "q1", "会话二")

        store.clearAskAnswersOfConversation("conv-1")

        assertNull(store.loadAskAnswer("conv-1", "tool-1", "q1"))
        assertEquals("会话二", store.loadAskAnswer("conv-2", "tool-2", "q1"))
    }

    @Test
    fun `expired ask answers are dropped on load`() = runBlocking {
        val old = System.currentTimeMillis() - ChatDraftStore.ASK_ANSWER_TTL_MS - 1000
        File(rootDir, ChatDraftStore.FILE_NAME).writeText(
            """{"version":2,"drafts":{},"askAnswers":{"conv/tool/q":{"value":"旧答案","updatedAt":$old}}}"""
        )

        val store = newStore()

        assertNull(store.askAnswerOf("conv", "tool", "q"))
    }
}
