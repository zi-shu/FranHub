package me.rerere.ai.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

@Serializable
data class Tool(
    val name: String,
    val description: String,
    val parameters: () -> InputSchema? = { null },
    val systemPrompt: (model: Model, messages: List<UIMessage>) -> String = { _, _ -> "" },
    val needsApproval: (JsonElement) -> Boolean = { false },
    val execute: suspend (JsonElement) -> List<UIMessagePart>
)

@Serializable
sealed class InputSchema {
    @Serializable
    @SerialName("object")
    data class Obj(
        val properties: JsonObject,
        val required: List<String>? = null,
    ) : InputSchema()
}

/**
 * 工具参数 schema。部分工具没有参数（[Tool.parameters] 返回 null），直接序列化会得到
 * `"input_schema": null`；MiniMax 等严格校验的厂商会因此拒掉整个请求（400 2013）。
 * 统一退化成空对象 schema：允许额外字段，但不声明任何参数。
 */
fun Tool.effectiveParameters(): InputSchema =
    parameters() ?: InputSchema.Obj(properties = JsonObject(emptyMap()))
