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
 * Безопасный стековый парсер BBCode Shikimori:
 * - Корректно извлекает вложенные `[spoiler]` / `[spoiler=Заголовок]` и `[quote]` (включая незакрытые спойлеры).
 * - Очищает inline-теги форматирования (`[b]`, `[i]`, `[u]`, `[s]`, `[url]`, `[character]`, `[anime]`).
 * - Раскодирует `&amp;` в самом конце, предотвращая двойное разэкранирование сущностей.
 */
object BbCodeParser {

    private val BLOCK_TOKEN_REGEX = Regex(
        pattern = "\\[(/?)(spoiler|quote)(?:=([^\\]]*))?\\]",
        option = RegexOption.IGNORE_CASE,
    )
    private val INLINE_TAG_WITH_TEXT = Regex(
        pattern = "\\[(?:b|i|u|s|url|anime|character|person|manga|ranobe|comment|user)(?:=[^\\]]*)?\\]([\\s\\S]*?)\\[/[a-z]+\\]",
        option = RegexOption.IGNORE_CASE,
    )
    private val STRAY_TAGS = Regex("\\[/?[a-z]+(?:=[^\\]]*)?\\]", RegexOption.IGNORE_CASE)
    private val HTML_TAGS = Regex("<[^>]+>")

    private data class OpenBlock(
        val tag: String,
        val arg: String?,
        val contentStart: Int,
    )

    fun parse(raw: String): List<BbCodeNode> {
        if (raw.isBlank()) return emptyList()
        val nodes = mutableListOf<BbCodeNode>()
        val stack = ArrayDeque<OpenBlock>()
        var cursor = 0

        for (match in BLOCK_TOKEN_REGEX.findAll(raw)) {
            val isClosing = match.groupValues[1] == "/"
            val tag = match.groupValues[2].lowercase()
            val arg = match.groupValues[3].trim().trim('"', '\'').takeIf { it.isNotBlank() }

            if (!isClosing) {
                if (stack.isEmpty() && match.range.first > cursor) {
                    val before = cleanInline(raw.substring(cursor, match.range.first))
                    if (before.isNotBlank()) nodes += BbCodeNode.PlainText(before)
                }
                stack.addLast(OpenBlock(tag = tag, arg = arg, contentStart = match.range.last + 1))
            } else {
                // Ищем ближайший открытый блок того же типа сверху стека.
                val matchIdx = stack.indexOfLast { it.tag == tag }
                if (matchIdx >= 0) {
                    var closed: OpenBlock? = null
                    while (stack.size > matchIdx) {
                        closed = stack.removeLast()
                    }
                    if (stack.isEmpty() && closed != null) {
                        val inner = cleanInline(raw.substring(closed.contentStart, match.range.first))
                        if (inner.isNotBlank()) {
                            nodes += buildBlockNode(closed.tag, closed.arg, inner)
                        }
                        cursor = match.range.last + 1
                    }
                }
            }
        }

        if (stack.isNotEmpty()) {
            // Незакрытый [spoiler] или [quote] в конце текста не должен утекать в PlainText.
            val outermost = stack.first()
            val inner = cleanInline(raw.substring(outermost.contentStart))
            if (inner.isNotBlank()) {
                nodes += buildBlockNode(outermost.tag, outermost.arg, inner)
            }
        } else if (cursor < raw.length) {
            val tail = cleanInline(raw.substring(cursor))
            if (tail.isNotBlank()) nodes += BbCodeNode.PlainText(tail)
        }
        return nodes
    }

    private fun buildBlockNode(tag: String, arg: String?, content: String): BbCodeNode = when (tag) {
        "spoiler" -> BbCodeNode.Spoiler(label = arg ?: "Спойлер", content = content)
        else -> BbCodeNode.Quote(author = arg, content = content)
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
        // `&amp;` раскодируем СТРОГО ПОСЛЕДНИМ, чтобы `&amp;lt;` превращалось в `&lt;`, а не в `<`.
        return text
            .replace("&quot;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .trim()
    }
}

