package com.aninya.data.tracker

import com.aninya.core.common.R as TextRes
import com.aninya.core.common.appText
/**
 * Узлы разобранного BBCode комментариев Shikimori.
 * Спойлеры выделяются в отдельные интерактивные блоки для скрытия по умолчанию.
 */
sealed interface BbCodeNode {
    data class PlainText(val text: String) : BbCodeNode
    data class Quote(val author: String?, val content: String) : BbCodeNode
    data class Spoiler(val label: String, val content: String) : BbCodeNode
}

/**
 * Безопасный парсер BBCode Shikimori: извлекает `[spoiler]` / `[spoiler=Заголовок]` и `[quote]`,
 * очищает inline-теги форматирования (`[b]`, `[i]`, `[u]`, `[s]`, `[url]`, `[character]`, `[anime]`).
 */
object BbCodeParser {

    private val BLOCK_REGEX = Regex(
        pattern = "\\[(spoiler|quote)(?:=([^\\]]+))?\\]([\\s\\S]*?)\\[/\\1\\]",
        option = RegexOption.IGNORE_CASE,
    )
    private val INLINE_TAG_WITH_TEXT = Regex(
        pattern = "\\[(?:b|i|u|s|url|anime|character|person|manga|ranobe|comment|user)(?:=[^\\]]*)?\\]([\\s\\S]*?)\\[/[a-z]+\\]",
        option = RegexOption.IGNORE_CASE,
    )
    private val STRAY_TAGS = Regex("\\[/?[a-z]+(?:=[^\\]]*)?\\]", RegexOption.IGNORE_CASE)
    private val HTML_TAGS = Regex("<[^>]+>")

    fun parse(raw: String): List<BbCodeNode> {
        if (raw.isBlank()) return emptyList()
        val nodes = mutableListOf<BbCodeNode>()
        var cursor = 0

        for (match in BLOCK_REGEX.findAll(raw)) {
            if (match.range.first > cursor) {
                val before = cleanInline(raw.substring(cursor, match.range.first))
                if (before.isNotBlank()) nodes += BbCodeNode.PlainText(before)
            }
            val tag = match.groupValues[1].lowercase()
            val arg = match.groupValues[2].trim().trim('"', '\'').takeIf { it.isNotBlank() }
            val inner = cleanInline(match.groupValues[3])
            if (inner.isNotBlank()) {
                when (tag) {
                    "spoiler" -> nodes += BbCodeNode.Spoiler(label = arg ?: appText(TextRes.string.aninya_spoiler), content = inner)
                    "quote" -> nodes += BbCodeNode.Quote(author = arg, content = inner)
                }
            }
            cursor = match.range.last + 1
        }

        if (cursor < raw.length) {
            val tail = cleanInline(raw.substring(cursor))
            if (tail.isNotBlank()) nodes += BbCodeNode.PlainText(tail)
        }
        return nodes
    }

    internal fun cleanInline(input: String): String {
        var text = input
            .replace("<br>", "\n", ignoreCase = true)
            .replace("<br/>", "\n", ignoreCase = true)
            .replace("<br />", "\n", ignoreCase = true)
        repeat(3) {
            text = INLINE_TAG_WITH_TEXT.replace(text) { it.groupValues[1] }
        }
        text = STRAY_TAGS.replace(text, "")
        text = HTML_TAGS.replace(text, "")
        return text
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#39;", "'")
            .trim()
    }
}
