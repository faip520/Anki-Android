/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * SPDX-FileCopyrightText: Copyright (c) 2026 AnkiDroid contributors
 */

package com.ichi2.anki.quickaccess

import android.animation.LayoutTransition
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import kotlin.math.abs

/** Wrapping shortcut layout with long-press drag reordering. */
class QuickAccessFlowLayout
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : ViewGroup(context, attrs) {
        private val horizontalSpacing = (4 * resources.displayMetrics.density).toInt()
        private val verticalSpacing = (4 * resources.displayMetrics.density).toInt()
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var dragging: View? = null
        private var dragMoved = false
        private var downRawX = 0f
        private var downRawY = 0f
        private var wiggle: ObjectAnimator? = null

        var onShowActions: ((View) -> Unit)? = null
        var onOrderChanged: ((List<View>) -> Unit)? = null
        var onDragStateChanged: ((Boolean) -> Unit)? = null

        init {
            layoutTransition =
                LayoutTransition().apply {
                    setDuration(90)
                    enableTransitionType(LayoutTransition.CHANGING)
                }
        }

        fun clear() {
            removeAllViews()
        }

        fun addShortcut(view: View) {
            view.setOnTouchListener { touched, event -> handleTouch(touched, event) }
            view.setOnLongClickListener {
                startDrag(view)
                true
            }
            addView(view)
        }

        private fun handleTouch(
            view: View,
            event: MotionEvent,
        ): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                downRawX = event.rawX
                downRawY = event.rawY
            }
            if (dragging !== view) return false
            return when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (!dragMoved &&
                        (abs(event.rawX - downRawX) > touchSlop || abs(event.rawY - downRawY) > touchSlop)
                    ) {
                        dragMoved = true
                    }
                    if (dragMoved) {
                        view.translationX = event.rawX - downRawX
                        view.translationY = event.rawY - downRawY
                        moveOverTarget(event.rawX, event.rawY)
                    }
                    true
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL,
                -> {
                    finishDrag()
                    true
                }
                else -> true
            }
        }

        private fun startDrag(view: View) {
            if (dragging != null) return
            dragging = view
            dragMoved = false
            view.elevation = 8 * resources.displayMetrics.density
            view.scaleX = 1.04f
            view.scaleY = 1.04f
            wiggle =
                ObjectAnimator.ofFloat(view, "rotation", -2f, 2f).apply {
                    duration = 90
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    start()
                }
            view.bringToFront()
            var parentView: android.view.ViewParent? = parent
            while (parentView != null) {
                parentView.requestDisallowInterceptTouchEvent(true)
                parentView = parentView.parent
            }
            onDragStateChanged?.invoke(true)
        }

        private fun moveOverTarget(
            rawX: Float,
            rawY: Float,
        ) {
            val view = dragging ?: return
            val target =
                (0 until childCount)
                    .map { getChildAt(it) }
                    .firstOrNull { child ->
                        child !== view && child.visibility == VISIBLE && child.containsScreenPoint(rawX, rawY)
                    } ?: return
            val targetIndex = indexOfChild(target)
            removeView(view)
            addView(view, targetIndex)
            requestLayout()
        }

        private fun View.containsScreenPoint(
            rawX: Float,
            rawY: Float,
        ): Boolean {
            val location = IntArray(2)
            getLocationOnScreen(location)
            return rawX >= location[0] &&
                rawX <= location[0] + width &&
                rawY >= location[1] &&
                rawY <= location[1] + height
        }

        private fun finishDrag() {
            val view = dragging ?: return
            wiggle?.cancel()
            wiggle = null
            view.rotation = 0f
            view.scaleX = 1f
            view.scaleY = 1f
            view.translationX = 0f
            view.translationY = 0f
            view.elevation = 0f
            var parentView: android.view.ViewParent? = parent
            while (parentView != null) {
                parentView.requestDisallowInterceptTouchEvent(false)
                parentView = parentView.parent
            }
            dragging = null
            onDragStateChanged?.invoke(false)
            if (dragMoved) {
                onOrderChanged?.invoke((0 until childCount).map { getChildAt(it) })
            } else {
                onShowActions?.invoke(view)
            }
        }

        override fun onMeasure(
            widthMeasureSpec: Int,
            heightMeasureSpec: Int,
        ) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
            var lineWidth = 0
            var lineHeight = 0
            var totalHeight = paddingTop

            for (index in 0 until childCount) {
                val child = getChildAt(index)
                if (child.visibility == GONE) continue
                child.measure(
                    MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                )
                val childWidth = child.measuredWidth.coerceAtMost(available)
                if (lineWidth > 0 && lineWidth + horizontalSpacing + childWidth > available) {
                    totalHeight += lineHeight + verticalSpacing
                    lineWidth = 0
                    lineHeight = 0
                }
                if (lineWidth > 0) lineWidth += horizontalSpacing
                lineWidth += childWidth
                lineHeight = maxOf(lineHeight, child.measuredHeight)
            }
            totalHeight += lineHeight + paddingBottom
            setMeasuredDimension(
                resolveSize(width, widthMeasureSpec),
                resolveSize(totalHeight, heightMeasureSpec),
            )
        }

        override fun onLayout(
            changed: Boolean,
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
        ) {
            val available = (right - left - paddingLeft - paddingRight).coerceAtLeast(0)
            var x = paddingLeft
            var y = paddingTop
            var lineHeight = 0

            for (index in 0 until childCount) {
                val child = getChildAt(index)
                if (child.visibility == GONE) continue
                val childWidth = child.measuredWidth.coerceAtMost(available)
                if (x > paddingLeft && x + childWidth > paddingLeft + available) {
                    x = paddingLeft
                    y += lineHeight + verticalSpacing
                    lineHeight = 0
                }
                child.layout(x, y, x + childWidth, y + child.measuredHeight)
                x += childWidth + horizontalSpacing
                lineHeight = maxOf(lineHeight, child.measuredHeight)
            }
        }
    }
