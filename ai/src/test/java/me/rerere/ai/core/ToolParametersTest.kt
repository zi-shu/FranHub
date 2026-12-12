package me.rerere.ai.core

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ToolParametersTest {
    private fun noArgTool() = Tool(
        name = "list_agents",
        description = "List subagents dispatched in this conversation.",
        execute = { emptyList<UIMessagePart>() },
    )

    @Test
    fun `tool without parameters gets an empty object schema`() {
        val tool = noArgTool()
        assertEquals(null, tool.parameters())

        val schema = json.encodeToJsonElement(tool.effectiveParameters())
        assertNotEquals(JsonNull, schema)
        assertEquals(
            JsonObject(
                mapOf(
                    "type" to JsonPrimitive("object"),
                    "properties" to JsonObject(emptyMap()),
                )
            ),
            schema,
        )
    }

    @Test
    fun `tool with parameters keeps its own schema`() {
        val schema = InputSchema.Obj(
            properties = JsonObject(mapOf("query" to JsonObject(mapOf("type" to JsonPrimitive("string"))))),
            required = listOf("query"),
        )
        val tool = Tool(
            name = "search",
            description = "search",
            parameters = { schema },
            execute = { emptyList<UIMessagePart>() },
        )
        assertEquals(schema, tool.effectiveParameters())
    }
}
