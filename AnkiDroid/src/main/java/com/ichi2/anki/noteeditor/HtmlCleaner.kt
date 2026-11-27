/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.noteeditor

data class HtmlCleanResult(
    val text: String,
    val changed: Boolean,
)

/**
 * One-step HTML cleanup for a note field.
 *
 * This is a small tokenizer, not a full HTML parser. It scans tags while
 * respecting quoted attribute values and matches same-name tags with a depth
 * counter, so nested `<div>` blocks are not paired incorrectly.
 */
object HtmlCleaner {
    private val divBoundary = Regex("</div\\s*>\\s*<div\\b[^>]*>", setOf(RegexOption.IGNORE_CASE))
    private val liBoundary = Regex("</li\\s*>\\s*<li\\b[^>]*>", setOf(RegexOption.IGNORE_CASE))
    private val pairTags =
        listOf(
            PairTag("div", block = true),
            PairTag("p", block = true),
            PairTag("li", block = true),
            PairTag("span", block = false),
            PairTag("font", block = false),
            PairTag("b", block = false),
            PairTag("i", block = false),
            PairTag("u", block = false),
            PairTag("strong", block = false),
            PairTag("em", block = false),
            PairTag("strike", block = false),
            PairTag("s", block = false),
            PairTag("sub", block = false),
            PairTag("sup", block = false),
            PairTag("code", block = false),
        )
    private val formattingTags = pairTags.filterNot { it.block }.map { it.name }.toSet()

    private val entities =
        listOf(
            "&nbsp;" to " ",
            "&ensp;" to " ",
            "&emsp;" to " ",
            "&thinsp;" to " ",
            "&amp;" to "&",
            "&lt;" to "<",
            "&gt;" to ">",
            "&quot;" to "\"",
            "&#39;" to "'",
            "&#x27;" to "'",
            "&apos;" to "'",
        )

    fun cleanOne(text: String): HtmlCleanResult {
        divBoundary.find(text)?.let { match ->
            return HtmlCleanResult(text.replaceRange(match.range, "\n"), true)
        }
        liBoundary.find(text)?.let { match ->
            return HtmlCleanResult(text.replaceRange(match.range, "\n"), true)
        }

        findFirstTag(text, "br")?.let { tag ->
            return HtmlCleanResult(text.replaceRange(tag.range, "\n"), true)
        }

        for (pairTag in pairTags) {
            removeFirstPair(text, pairTag.name, pairTag.block)?.let { return HtmlCleanResult(it, true) }
        }

        for ((entity, replacement) in entities) {
            val index = text.indexOf(entity, ignoreCase = true)
            if (index >= 0) {
                return HtmlCleanResult(text.replaceRange(index, index + entity.length, replacement), true)
            }
        }

        findFirstTag(text, formattingTags)?.let { tag ->
            return HtmlCleanResult(text.replaceRange(tag.range, ""), true)
        }
        return HtmlCleanResult(text, false)
    }

    private fun removeFirstPair(
        text: String,
        name: String,
        block: Boolean,
    ): String? {
        val tags = scanTags(text).filter { it.name.equals(name, ignoreCase = true) }
        val openIndex = tags.indexOfFirst { !it.closing && !it.selfClosing }
        if (openIndex < 0) return null
        val open = tags[openIndex]
        var depth = 1
        var close: Tag? = null
        for (index in openIndex + 1 until tags.size) {
            val tag = tags[index]
            if (tag.closing) {
                depth--
                if (depth == 0) {
                    close = tag
                    break
                }
            } else if (!tag.selfClosing) {
                depth++
            }
        }
        val closeTag = close ?: return null
        val withoutClose = text.replaceRange(closeTag.range, "")
        val needsNewline = block && open.range.first > 0 && text[open.range.first - 1] != '\n'
        return withoutClose.replaceRange(open.range, if (needsNewline) "\n" else "")
    }

    private fun findFirstTag(
        text: String,
        name: String,
    ): Tag? = scanTags(text).firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun findFirstTag(
        text: String,
        names: Set<String>,
    ): Tag? = scanTags(text).firstOrNull { it.name.lowercase() in names }

    private fun scanTags(text: String): List<Tag> {
        val tags = mutableListOf<Tag>()
        var index = 0
        while (index < text.length) {
            if (text[index] != '<') {
                index++
                continue
            }
            if (text.startsWith("<!--", index)) {
                val end = text.indexOf("-->", index + 4)
                index = if (end >= 0) end + 3 else text.length
                continue
            }
            val tag = parseTag(text, index)
            if (tag == null) {
                index++
            } else {
                tags.add(tag)
                index = tag.range.last + 1
            }
        }
        return tags
    }

    private fun parseTag(
        text: String,
        start: Int,
    ): Tag? {
        var index = start + 1
        var closing = false
        if (index < text.length && text[index] == '/') {
            closing = true
            index++
        }
        while (index < text.length && text[index].isWhitespace()) index++
        val nameStart = index
        while (index < text.length && (text[index].isLetterOrDigit() || text[index] == '-' || text[index] == ':')) index++
        if (index == nameStart) return null
        val name = text.substring(nameStart, index)
        var quote: Char? = null
        while (index < text.length) {
            val char = text[index]
            if (quote != null) {
                if (char == quote) quote = null
            } else if (char == '"' || char == '\'') {
                quote = char
            } else if (char == '>') {
                val body = text.substring(nameStart, index)
                val selfClosing = body.trimEnd().endsWith("/") || name.equals("br", ignoreCase = true)
                return Tag(start..index, name, closing, selfClosing)
            }
            index++
        }
        return null
    }

    private data class PairTag(
        val name: String,
        val block: Boolean,
    )

    private data class Tag(
        val range: IntRange,
        val name: String,
        val closing: Boolean,
        val selfClosing: Boolean,
    )
}
