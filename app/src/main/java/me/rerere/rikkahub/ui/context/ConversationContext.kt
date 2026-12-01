package me.rerere.rikkahub.ui.context

import androidx.compose.runtime.compositionLocalOf
import kotlin.uuid.Uuid

/**
 * 当前会话 id。消息列表里的交互组件（如 ask_user 卡片）用它把临时输入按会话归档，
 * 删除会话时才能一并清理。
 */
val LocalConversationId = compositionLocalOf<Uuid?> { null }
