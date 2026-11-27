/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.noteeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlCleanerTest {
    @Test
    fun `div boundary becomes one newline`() {
        val result = HtmlCleaner.cleanOne("one</div><div>two")
        assertTrue(result.changed)
        assertEquals("one\ntwo", result.text)
    }

    @Test
    fun `br becomes one newline`() {
        val result = HtmlCleaner.cleanOne("one<br>two")
        assertTrue(result.changed)
        assertEquals("one\ntwo", result.text)
    }

    @Test
    fun `one div pair is removed per call`() {
        val result = HtmlCleaner.cleanOne("<div>one</div> tail")
        assertTrue(result.changed)
        assertEquals("one tail", result.text)
    }

    @Test
    fun `div pair inserts newline at the opening tag`() {
        val result = HtmlCleaner.cleanOne("before<div>inside</div> after")
        assertTrue(result.changed)
        assertEquals("before\ninside after", result.text)
    }

    @Test
    fun `nested div pairs match the outer pair`() {
        val result = HtmlCleaner.cleanOne("<div>outer<div>inner</div>tail</div>")
        assertTrue(result.changed)
        assertEquals("outer<div>inner</div>tail", result.text)
    }

    @Test
    fun `one entity is replaced per call`() {
        val first = HtmlCleaner.cleanOne("a&nbsp;b&nbsp;c")
        assertTrue(first.changed)
        assertEquals("a b&nbsp;c", first.text)

        val second = HtmlCleaner.cleanOne(first.text)
        assertTrue(second.changed)
        assertEquals("a b c", second.text)
    }

    @Test
    fun `media tags are not removed by generic cleanup`() {
        val result = HtmlCleaner.cleanOne("<img src=\"x\">")
        assertFalse(result.changed)
        assertEquals("<img src=\"x\">", result.text)
    }

    @Test
    fun `code and list item tags are removed`() {
        val code = HtmlCleaner.cleanOne("before<code>x = 1</code>after")
        assertTrue(code.changed)
        assertEquals("beforex = 1after", code.text)

        val item = HtmlCleaner.cleanOne("before<li>item</li>after")
        assertTrue(item.changed)
        assertEquals("before\nitemafter", item.text)
    }

    @Test
    fun `plain text reports no match`() {
        val result = HtmlCleaner.cleanOne("plain text")
        assertFalse(result.changed)
        assertEquals("plain text", result.text)
    }
}
