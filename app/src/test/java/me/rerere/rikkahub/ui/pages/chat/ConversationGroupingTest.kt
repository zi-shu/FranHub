package me.rerere.rikkahub.ui.pages.chat

import java.time.Instant
import kotlin.uuid.Uuid
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.Folder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationGroupingTest {
    private val assistantId = Uuid.random()

    private fun folder(name: String, sortIndex: Int = 0): Folder = Folder(
        assistantId = assistantId,
        name = name,
        sortIndex = sortIndex,
        createAt = Instant.ofEpochSecond(sortIndex.toLong()),
    )

    private fun conversation(title: String, folderId: Uuid? = null): Conversation = Conversation(
        id = Uuid.random(),
        assistantId = assistantId,
        title = title,
        messageNodes = emptyList(),
        folderId = folderId,
    )

    private fun draft(text: String, folderId: Uuid? = null): DraftConversationItem =
        DraftConversationItem(
            conversationId = Uuid.random(),
            text = text,
            updatedAt = 0L,
            folderId = folderId,
        )

    @Test
    fun `folders keep their order and ungrouped sessions go last`() {
        val first = folder("LPR", sortIndex = 0)
        val second = folder("Study", sortIndex = 1)
        val inFirst = conversation("a", first.id)
        val inSecond = conversation("b", second.id)
        val loose = conversation("c")

        val groups = buildConversationGroups(
            folders = listOf(first, second),
            conversations = listOf(loose, inFirst, inSecond),
            ungroupedName = "未分组",
        )

        assertEquals(3, groups.size)
        assertEquals("LPR", groups[0].name)
        assertEquals(first.id, groups[0].folder?.id)
        assertEquals(listOf(inFirst), groups[0].conversations)
        assertEquals("Study", groups[1].name)
        assertEquals(listOf(inSecond), groups[1].conversations)
        assertEquals("未分组", groups[2].name)
        assertNull(groups[2].folder)
        assertEquals(UNGROUPED_GROUP_KEY, groups[2].key)
        assertEquals(listOf(loose), groups[2].conversations)
    }

    @Test
    fun `empty folder still produces a group`() {
        val empty = folder("Empty")

        val groups = buildConversationGroups(
            folders = listOf(empty),
            conversations = emptyList(),
            ungroupedName = "未分组",
        )

        assertEquals(1, groups.size)
        assertEquals("Empty", groups[0].name)
        assertEquals(emptyList<Conversation>(), groups[0].conversations)
        assertEquals(empty.id.toString(), groups[0].key)
    }

    @Test
    fun `no ungrouped group when every session belongs to a folder`() {
        val lpr = folder("LPR")
        val only = conversation("a", lpr.id)

        val groups = buildConversationGroups(
            folders = listOf(lpr),
            conversations = listOf(only),
            ungroupedName = "未分组",
        )

        assertEquals(1, groups.size)
    }

    @Test
    fun `session pointing at a deleted folder becomes ungrouped`() {
        val lpr = folder("LPR")
        val dangling = conversation("orphan", Uuid.random())

        val groups = buildConversationGroups(
            folders = listOf(lpr),
            conversations = listOf(dangling),
            ungroupedName = "未分组",
        )

        assertEquals(2, groups.size)
        assertEquals("LPR", groups[0].name)
        assertEquals(emptyList<Conversation>(), groups[0].conversations)
        assertEquals(listOf(dangling), groups[1].conversations)
        assertEquals(UNGROUPED_GROUP_KEY, groups[1].key)
    }

    @Test
    fun `order inside a group follows the incoming order`() {
        val lpr = folder("LPR")
        val pinned = conversation("pinned", lpr.id)
        val older = conversation("older", lpr.id)
        val newer = conversation("newer", lpr.id)

        val groups = buildConversationGroups(
            folders = listOf(lpr),
            conversations = listOf(pinned, newer, older),
            ungroupedName = "未分组",
        )

        assertEquals(listOf(pinned, newer, older), groups[0].conversations)
    }

    @Test
    fun `drafts go into their folder group`() {
        val lpr = folder("LPR")
        val inFolder = draft("hello", lpr.id)

        val groups = buildConversationGroups(
            folders = listOf(lpr),
            conversations = emptyList(),
            ungroupedName = "未分组",
            drafts = listOf(inFolder),
        )

        assertEquals(1, groups.size)
        assertEquals(listOf(inFolder), groups[0].drafts)
        assertEquals(emptyList<Conversation>(), groups[0].conversations)
    }

    @Test
    fun `ungrouped drafts create the ungrouped group`() {
        val lpr = folder("LPR")
        val loose = draft("hello")

        val groups = buildConversationGroups(
            folders = listOf(lpr),
            conversations = emptyList(),
            ungroupedName = "未分组",
            drafts = listOf(loose),
        )

        assertEquals(2, groups.size)
        assertEquals("未分组", groups[1].name)
        assertEquals(listOf(loose), groups[1].drafts)
    }

    @Test
    fun `draft pointing at a deleted folder becomes ungrouped`() {
        val lpr = folder("LPR")
        val orphan = draft("hello", Uuid.random())

        val groups = buildConversationGroups(
            folders = listOf(lpr),
            conversations = emptyList(),
            ungroupedName = "未分组",
            drafts = listOf(orphan),
        )

        assertEquals(2, groups.size)
        assertEquals("未分组", groups[1].name)
        assertEquals(listOf(orphan), groups[1].drafts)
    }
}
