/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.previewer

import android.view.Menu
import android.view.MenuItem
import androidx.fragment.app.FragmentActivity
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import com.ichi2.anki.browser.IdsFile
import com.ichi2.anki.common.utils.android.showThemedToast
import com.ichi2.anki.launchCatchingTask

/** Adds "preview all cards with this tag" entries to a reviewer/editor overflow menu. */
object TagPreviewMenu {
    private const val GROUP = 0x7f7f0001
    private const val ID_BASE = 0x7f7f1000

    fun addItems(
        activity: FragmentActivity,
        menu: Menu,
        tags: List<String>,
    ) {
        menu.removeGroup(GROUP)
        tags.forEachIndexed { index, tag ->
            menu.add(GROUP, ID_BASE + index, Menu.NONE, activity.getString(R.string.tag_preview_menu, tag)).apply {
                setIcon(R.drawable.ic_tag)
                setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
                setOnMenuItemClickListener {
                    preview(activity, tag)
                    true
                }
            }
        }
    }

    private fun preview(
        activity: FragmentActivity,
        tag: String,
    ) {
        activity.launchCatchingTask {
            val cardIds = withCol { findCards(tagSearch(tag)) }
            if (cardIds.isEmpty()) {
                showThemedToast(activity, activity.getString(R.string.tag_preview_empty), true)
                return@launchCatchingTask
            }
            val idsFile = IdsFile(IdsFile.getDirectory(activity), cardIds, IdsFile.Purpose.PREVIEW)
            activity.startActivity(PreviewerFragment.getIntent(activity, idsFile, 0))
        }
    }

    private fun tagSearch(tag: String): String = "tag:\"${tag.replace("\\", "\\\\").replace("\"", "\\\"")}\""
}
