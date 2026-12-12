/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.floating

import android.view.View
import android.widget.OverScroller
import splitties.dimensions.dp
import kotlin.math.roundToInt

/** OverScroller handles both inertia and the spring back from overscroll. */
internal class FloatingKeyboardFling(
    private val host: View,
    private val controller: FloatingKeyboardController,
    private val onFinished: () -> Unit
) : Runnable {
    private val scroller = OverScroller(host.context)
    private var running = false

    fun start(vx: Float, vy: Float) {
        val area = controller.availableBounds()
        val rect = controller.geometry
        if (!controller.isFloating || rect.isEmpty || !area.contains(rect)) {
            onFinished()
            return
        }
        val overscroll = host.dp(24)
        scroller.fling(
            rect.left, rect.top, vx.roundToInt(), vy.roundToInt(),
            area.left, area.right - rect.width(), area.top, area.bottom - rect.height(),
            overscroll, overscroll
        )
        running = true
        host.postOnAnimation(this)
    }

    override fun run() {
        if (controller.isFloating && scroller.computeScrollOffset()) {
            controller.moveToRaw(scroller.currX, scroller.currY)
            host.postOnAnimation(this)
        } else {
            stop()
        }
    }

    fun stop() {
        if (!running) return
        running = false
        host.removeCallbacks(this)
        scroller.forceFinished(true)
        controller.endDrag()
        onFinished()
    }
}
