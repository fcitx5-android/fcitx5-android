/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.floating

/**
 * Pure geometry helpers for the floating keyboard.
 *
 * Kept free of Android framework classes so that the boundary calculations can be unit tested
 * without an Android device/emulator.
 */
internal data class Bounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)

    val isEmpty: Boolean get() = width <= 0 || height <= 0
}

internal data class SizeI(val width: Int, val height: Int)

internal data class PointI(val x: Int, val y: Int)

/** The corner of the floating keyboard that is being dragged. */
internal enum class Corner { TopLeft, TopRight, BottomLeft, BottomRight }

internal object FloatingKeyboardGeometry {

    /**
     * Compute the floating keyboard size (including the toolbar) for the given available area.
     *
     * When [heightPercent] is `0`, the height is derived from the portrait keyboard aspect ratio
     * so that the floating keyboard keeps a shape similar to the one users are used to in
     * portrait orientation. A positive [heightPercent] restores a size previously chosen by the
     * user with the resize handle.
     */
    fun sizeFor(
        available: Bounds,
        widthPercent: Int,
        heightPercent: Int,
        portraitAspect: Float,
        minWidthPx: Int,
        minHeightPx: Int,
        maxHeightFraction: Float
    ): SizeI {
        val maxWidth = available.width.coerceAtLeast(0)
        val maxHeight = available.height.coerceAtLeast(0)
        if (maxWidth <= 0 || maxHeight <= 0) return SizeI(0, 0)
        val safeAspect = portraitAspect.takeIf { it.isFinite() && it > 0f } ?: 1.5f
        val minW = minWidthPx.coerceAtMost(maxWidth)
        val minH = minHeightPx.coerceAtMost(maxHeight)
        var width = (maxWidth * widthPercent / 100f).toInt().coerceIn(minW, maxWidth)
        var height: Int
        if (heightPercent > 0) {
            height = (maxHeight * heightPercent / 100f).toInt().coerceIn(minH, maxHeight)
        } else {
            height = (width / safeAspect).toInt().coerceAtLeast(1)
            val maxH = (maxHeight * maxHeightFraction).toInt().coerceIn(minH, maxHeight)
            if (height > maxH) {
                height = maxH
                // keep the aspect ratio when the height is clamped
                width = (height * safeAspect).toInt().coerceIn(minW, maxWidth)
            }
            if (height < minH) {
                height = minH
                width = width.coerceAtMost(maxWidth)
            }
        }
        return SizeI(width, height)
    }

    /**
     * Restore a position from relative coordinates. [xRatio]/[yRatio] are in `[0, 1]`, where
     * `0` aligns the keyboard with the left/top edge and `1` with the right/bottom edge of the
     * movable area.
     */
    fun positionFor(
        available: Bounds,
        size: SizeI,
        xRatio: Float,
        yRatio: Float
    ): PointI = PointI(
        x = available.left + ((available.width - size.width).coerceAtLeast(0) * xRatio.coerceIn(0f, 1f)).toInt(),
        y = available.top + ((available.height - size.height).coerceAtLeast(0) * yRatio.coerceIn(0f, 1f)).toInt()
    )

    /**
     * Resize [start] by dragging [corner] by ([dx], [dy]), keeping the opposite corner fixed.
     * The result is clamped to [available] and to the minimum size.
     */
    fun resizedBounds(
        available: Bounds,
        start: Bounds,
        corner: Corner,
        dx: Int,
        dy: Int,
        minWidth: Int,
        minHeight: Int
    ): Bounds {
        if (available.width <= 0 || available.height <= 0) return start
        // The window can shrink or move while a corner is held. Keep the fixed
        // edge inside the new bounds with enough room for the minimum size.
        val minW = minWidth.coerceIn(1, available.width)
        val minH = minHeight.coerceIn(1, available.height)
        var left = start.left.coerceIn(available.left, available.right - minW)
        var top = start.top.coerceIn(available.top, available.bottom - minH)
        var right = start.right.coerceIn(available.left + minW, available.right)
        var bottom = start.bottom.coerceIn(available.top + minH, available.bottom)
        when (corner) {
            Corner.TopLeft -> {
                left += dx
                top += dy
            }
            Corner.TopRight -> {
                right += dx
                top += dy
            }
            Corner.BottomLeft -> {
                left += dx
                bottom += dy
            }
            Corner.BottomRight -> {
                right += dx
                bottom += dy
            }
        }
        when (corner) {
            Corner.TopLeft, Corner.BottomLeft ->
                left = left.coerceIn(available.left, right - minW)
            Corner.TopRight, Corner.BottomRight ->
                right = right.coerceIn(left + minW, available.right)
        }
        when (corner) {
            Corner.TopLeft, Corner.TopRight ->
                top = top.coerceIn(available.top, bottom - minH)
            Corner.BottomLeft, Corner.BottomRight ->
                bottom = bottom.coerceIn(top + minH, available.bottom)
        }
        return Bounds(left, top, right, bottom)
    }

    /**
     * Clamp a position so that the keyboard entirely fits in the available area.
     */
    fun clampPosition(
        available: Bounds,
        size: SizeI,
        x: Int,
        y: Int
    ): PointI {
        val maxX = (available.right - size.width).coerceAtLeast(available.left)
        val maxY = (available.bottom - size.height).coerceAtLeast(available.top)
        return PointI(
            x = x.coerceIn(available.left, maxX),
            y = y.coerceIn(available.top, maxY)
        )
    }

    fun xRatio(available: Bounds, size: SizeI, x: Int): Float {
        val movable = available.width - size.width
        if (movable <= 0) return 0f
        return ((x - available.left).toFloat() / movable).coerceIn(0f, 1f)
    }

    fun yRatio(available: Bounds, size: SizeI, y: Int): Float {
        val movable = available.height - size.height
        if (movable <= 0) return 1f
        return ((y - available.top).toFloat() / movable).coerceIn(0f, 1f)
    }

    fun widthPercent(available: Bounds, width: Int): Int {
        if (available.width <= 0) return 0
        return (width * 100f / available.width).toInt()
    }

    fun heightPercent(available: Bounds, height: Int): Int {
        if (available.height <= 0) return 0
        return (height * 100f / available.height).toInt()
    }
}
