/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.noteeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldCleanerTest {
    private fun clean(text: String) = FieldCleaner.cleanOne(text)

    @Test
    fun `spaces around a number next to chinese text`() {
        val result = clean("17年追五个")
        assertTrue(result.changed)
        assertEquals(CleanKind.SPACING, result.kind)
        assertEquals("17 年追五个", result.text)
    }

    @Test
    fun `number and unit stay together when adding boundary spaces`() {
        assertEquals("是 2.17K", clean("是2.17K").text)
        assertEquals("2.17K 测试", clean("2.17K测试").text)
        assertEquals("2.17K", clean("2.17K").text)
        assertEquals("2.17 K", clean("2.17 K").text)
    }

    @Test
    fun `spaces around english and special tokens`() {
        assertEquals("是 OK", clean("是OK").text)
        assertEquals("GN## 情绪", clean("GN##情绪").text)
        assertEquals("#F# 标记", clean("#F#标记").text)
        assertEquals("是 ###，", clean("是###，").text)
    }

    @Test
    fun `letter hash letter token stays together`() {
        assertEquals("是 G#B", clean("是G#B").text)
        assertEquals("G#B 好", clean("G#B好").text)
        assertEquals("G#B", clean("G#B").text)
        assertEquals("G#B 测试", clean("G#B测试").text)
        assertEquals("是 C#D# 好", clean("是C#D#好").text)
        assertEquals("C#D#", clean("C#D#").text)
        assertEquals("C#D# 测试", clean("C#D#测试").text)
    }

    @Test
    fun `spaces are added around only one token per call`() {
        val first = clean("17年OK")
        assertEquals("17 年OK", first.text)
        val second = clean(first.text)
        assertEquals("17 年 OK", second.text)
    }

    @Test
    fun `multiple english exclamation marks get spaces but one does not`() {
        assertEquals("是 !!! 吗", clean("是!!!吗").text)
        assertEquals("!!! 是", clean("!!!是").text)
        assertEquals("是 !!!", clean("是!!!").text)

        val single = clean("是!吗")
        assertFalse(single.changed)
        assertEquals("是!吗", single.text)
    }

    @Test
    fun `chinese exclamation marks are not treated as english exclamation marks`() {
        val result = clean("是！！！吗")
        assertFalse(result.changed)
        assertEquals("是！！！吗", result.text)
    }

    @Test
    fun `html tags are protected from spacing`() {
        val text = "<img src=\"Screenshot_20260920.jpg\">"
        val result = clean(text)
        assertFalse(result.changed)
        assertEquals(text, result.text)
    }

    @Test
    fun `trailing period and question mark are removed one at a time`() {
        val first = clean("测试。？")
        assertEquals("测试。", first.text)
        assertEquals(CleanKind.PUNCTUATION, first.kind)
        val second = clean(first.text)
        assertEquals("测试", second.text)
        assertEquals(CleanKind.PUNCTUATION, second.kind)

        assertEquals("hello", clean("hello.").text)
        assertEquals("hello", clean("hello?").text)
    }

    @Test
    fun `already spaced text reports no match`() {
        val result = clean("17 年 OK")
        assertFalse(result.changed)
        assertEquals(null, result.kind)
    }
}
