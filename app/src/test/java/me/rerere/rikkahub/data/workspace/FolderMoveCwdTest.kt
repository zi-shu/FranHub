package me.rerere.rikkahub.data.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 换文件夹时工作目录的判定：只有「仍是旧文件夹算出来的默认目录」才换。
 */
class FolderMoveCwdTest {

    private val assistantName = "测试助手"
    private val assistantId = "22222222-2222-4222-8222-222222222222"
    private val title = "数据集721划分"
    private val sessionId = "bffe28e3-3fef-4179-9ace-2db37114ecf8"

    private val lprName = "LPR"
    private val lprId = "69b97e81-5d31-4d9d-b6cc-d8c930683673"
    private val dshName = "DSH维护"
    private val dshId = "e940ca87-1eb6-4d47-8c63-602015ed4225"

    private val oldCwd = "/workspace/assistant-222222/LPR/721-bffe28"

    private fun decide(
        stored: String?,
        oldName: String? = lprName,
        oldId: String? = lprId,
        newName: String? = dshName,
        newId: String? = dshId,
    ) = FolderMoveCwd.decide(
        storedCwd = stored,
        assistantName = assistantName,
        assistantId = assistantId,
        oldFolderName = oldName,
        oldFolderId = oldId,
        newFolderName = newName,
        newFolderId = newId,
        sessionTitle = title,
        sessionId = sessionId,
    )

    @Test
    fun `默认目录跟着文件夹换到新文件夹`() {
        assertEquals("/workspace/assistant-222222/DSH-e940ca/721-bffe28", decide(oldCwd))
    }

    @Test
    fun `移出到未归类时落到助手目录下`() {
        assertEquals(
            "/workspace/assistant-222222/721-bffe28",
            decide(oldCwd, newName = null, newId = null),
        )
    }

    @Test
    fun `用户自设的目录不跟着换`() {
        assertNull(decide("/workspace/我的目录"))
        assertNull(decide("/sdcard/Download/笔记"))
    }

    @Test
    fun `旧版本留下的漂移目录仍然纠正到新文件夹`() {
        // 旧版本换文件夹不改 cwd：归档在 DSH维护，目录还停在 LPR 下
        val drifted = "/workspace/assistant-222222/LPR/721-bffe28"
        assertEquals("/workspace/assistant-222222/DSH-e940ca/721-bffe28", decide(drifted))
    }

    @Test
    fun `末段不是会话目录名的路径不认成生成目录`() {
        assertNull(decide("/workspace/assistant-222222/LPR/我的旧目录"))
        assertNull(decide("/workspace/assistant-222222/LPR/721-bffe2"))
    }

    @Test
    fun `没有工作目录时不处理`() {
        assertNull(decide(null))
        assertNull(decide(""))
        assertNull(decide("   "))
    }

    @Test
    fun `目标文件夹与原来相同不动`() {
        assertNull(decide(oldCwd, newName = lprName, newId = lprId))
    }

    @Test
    fun `两个纯 ASCII 同名文件夹算出来同一条路径，不动`() {
        // 目录段只在名字含非 ASCII 时才带 id 后缀；两个都叫 LPR 的文件夹会撞在同一处，
        // 这时新旧路径相同，判定为「不用改」。四字符后缀的迁移还没做，见 CHANGES。
        val otherId = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
        assertNull(decide(oldCwd, lprName, lprId, lprName, otherId))
    }
}
