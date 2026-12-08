package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplaySettingSerializationTest {
    @Test
    fun `missing key reads as grouped list off`() {
        val setting = JsonInstant.decodeFromString<DisplaySetting>("{}")

        assertFalse(setting.groupedConversationList)
    }

    @Test
    fun `stored key survives a round trip`() {
        val encoded = JsonInstant.encodeToString(DisplaySetting(groupedConversationList = true))
        val decoded = JsonInstant.decodeFromString<DisplaySetting>(encoded)

        assertTrue(decoded.groupedConversationList)
    }

    @Test
    fun `unknown keys from a newer build are ignored instead of failing`() {
        val decoded = JsonInstant.decodeFromString<DisplaySetting>(
            """{"groupedConversationList":true,"someFutureField":7}"""
        )

        assertTrue(decoded.groupedConversationList)
    }
}
