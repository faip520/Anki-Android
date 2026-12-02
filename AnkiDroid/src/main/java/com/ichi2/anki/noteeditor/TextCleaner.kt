/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.noteeditor

/** Text-level cleanup performed one item at a time. */
object TextCleaner {
    // A letter-hash-letter run (e.g. G#B, C#m7) is one token. Keep this
    // alternative before the shorter letter-hash form so G#B is not split.
    private val specialToken =
        Regex("(?:(?:[A-Za-z]+#+)+[A-Za-z0-9]*|[A-Za-z]+#+[A-Za-z0-9]+|[A-Za-z]+#+|#+[A-Za-z]+#*|#+|!{2,})")
    private val numberToken = Regex("\\d+(?:[.,/\\-]\\d+)*[A-Za-z%]*")
    private val englishToken = Regex("[A-Za-z]+")

    private val protectedPatterns =
        listOf(
            Regex("<[^>]*>"),
            Regex("\\{\\{.*?\\}\\}"),
            Regex("\\[sound:[^\\]]+\\]"),
            Regex("&(?:[A-Za-z]+|#\\d+|#x[0-9A-Fa-f]+);"),
            Regex("(?:https?://|www\\.)\\S+"),
        )

    private val terminalPunctuation = Regex("[.。?？](?=[ \\t]*(?:\\n|$))", setOf(RegexOption.MULTILINE))

    /**
     * Adds spaces around the first number, English word/character, or
     * letter/hash token that touches text or another token.
     *
     * Examples: `17年` -> `17 年`, `是OK` -> `是 OK`, `GN##情绪` -> `GN## 情绪`.
     */
    fun spaceOne(text: String): String? {
        val protectedRanges = protectedRanges(text)
        val tokens = mutableListOf<Token>()
        tokens.addTokens(text, specialToken, 3)
        tokens.addTokens(text, numberToken, 2)
        tokens.addTokens(text, englishToken, 1)
        tokens.sortWith(compareBy({ it.start }, { -it.priority }, { -(it.end - it.start) }))

        var previousEnd = -1
        for (token in tokens) {
            if (token.start < previousEnd) continue
            previousEnd = token.end
            if (protectedRanges.any { token.start < it.last + 1 && token.end > it.first }) continue
            val before = token.start > 0 && needsSpace(text[token.start - 1])
            val after = token.end < text.length && needsSpace(text[token.end])
            if (!before && !after) continue
            return buildString {
                append(text, 0, token.start)
                if (before) append(' ')
                append(text, token.start, token.end)
                if (after) append(' ')
                append(text, token.end, text.length)
            }
        }
        return null
    }

    /** Removes the last sentence-ending full stop or question mark, one at a time. */
    fun removeOneTrailingPunctuation(text: String): String? {
        val match = terminalPunctuation.findAll(text).lastOrNull() ?: return null
        return text.removeRange(match.range)
    }

    private fun MutableList<Token>.addTokens(
        text: String,
        regex: Regex,
        priority: Int,
    ) {
        regex.findAll(text).forEach { add(Token(it.range.first, it.range.last + 1, priority)) }
    }

    private fun protectedRanges(text: String): List<IntRange> =
        protectedPatterns.flatMap { pattern -> pattern.findAll(text).map { it.range }.toList() }

    private fun needsSpace(char: Char): Boolean = !char.isWhitespace() && (char.isLetterOrDigit() || char == '#' || char == '_')

    private data class Token(
        val start: Int,
        val end: Int,
        val priority: Int,
    )
}
