/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.wm

/** All dimensions are pixels in the host, before converting to IME window coordinates. */
internal data class WindowPlacement(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val barHeight: Int,
    val sidePadding: Int,
    val contentHeight: Int,
    val reservedTop: Int
)

internal fun interface LayoutPolicy {
    fun place(width: Int, height: Int, navigationInset: Int): WindowPlacement
}

internal class DockedLayout(
    private val barHeight: Int,
    private val contentHeight: Int,
    private val sidePadding: Int,
    private val bottomPadding: Int
) : LayoutPolicy {
    override fun place(width: Int, height: Int, navigationInset: Int): WindowPlacement {
        val available = (height - navigationInset).coerceAtLeast(0)
        val bar = barHeight.coerceAtMost(available)
        val body = contentHeight.coerceAtMost(available - bar)
        // In a short multi-window viewport, sacrifice padding before shrinking the keys.
        val top = (available - bar - body - bottomPadding).coerceAtLeast(0)
        return WindowPlacement(
            left = 0,
            top = top,
            width = width,
            height = height - top,
            barHeight = bar,
            sidePadding = if (sidePadding * 2 < width) sidePadding else 0,
            contentHeight = body,
            reservedTop = top
        )
    }
}
