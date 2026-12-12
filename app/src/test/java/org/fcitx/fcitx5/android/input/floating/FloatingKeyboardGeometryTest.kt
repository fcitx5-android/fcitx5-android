/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.floating

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingKeyboardGeometryTest {

    private val landscape = Bounds(left = 24, top = 72, right = 2376, bottom = 1056)

    @Test
    fun sizeKeepsPortraitAspectRatio() {
        val size = FloatingKeyboardGeometry.sizeFor(
            landscape,
            widthPercent = 50,
            heightPercent = 0,
            portraitAspect = 1.5f,
            minWidthPx = 240,
            minHeightPx = 168,
            maxHeightFraction = 0.82f
        )
        assertEquals(1176, size.width)
        assertEquals(784, size.height)
        assertTrue(size.height <= (landscape.height * 0.82f).toInt())
    }

    @Test
    fun sizeIsClampedToAvailableArea() {
        val tiny = Bounds(0, 0, 300, 200)
        val size = FloatingKeyboardGeometry.sizeFor(
            tiny,
            widthPercent = 95,
            heightPercent = 0,
            portraitAspect = 1.5f,
            minWidthPx = 240,
            minHeightPx = 168,
            maxHeightFraction = 0.82f
        )
        assertTrue(size.width <= tiny.width)
        assertTrue(size.height <= tiny.height)
    }

    @Test
    fun explicitHeightPercentIsRestored() {
        val size = FloatingKeyboardGeometry.sizeFor(
            landscape,
            widthPercent = 40,
            heightPercent = 30,
            portraitAspect = 1.5f,
            minWidthPx = 240,
            minHeightPx = 168,
            maxHeightFraction = 0.82f
        )
        assertEquals(940, size.width)
        assertEquals((landscape.height * 30 / 100f).toInt(), size.height)
    }

    @Test
    fun positionRestoredFromRatios() {
        val size = SizeI(1000, 500)
        val topLeft = FloatingKeyboardGeometry.positionFor(landscape, size, 0f, 0f)
        assertEquals(landscape.left, topLeft.x)
        assertEquals(landscape.top, topLeft.y)

        val bottomRight = FloatingKeyboardGeometry.positionFor(landscape, size, 1f, 1f)
        assertEquals(landscape.right - size.width, bottomRight.x)
        assertEquals(landscape.bottom - size.height, bottomRight.y)

        val center = FloatingKeyboardGeometry.positionFor(landscape, size, 0.5f, 0.5f)
        assertEquals(landscape.left + (landscape.width - size.width) / 2, center.x)
        assertEquals(landscape.top + (landscape.height - size.height) / 2, center.y)
    }

    @Test
    fun positionIsClampedInsideAvailableArea() {
        val size = SizeI(800, 400)
        val inside = FloatingKeyboardGeometry.clampPosition(landscape, size, 10_000, 10_000)
        assertEquals(landscape.right - size.width, inside.x)
        assertEquals(landscape.bottom - size.height, inside.y)

        val outside = FloatingKeyboardGeometry.clampPosition(landscape, size, -10_000, -10_000)
        assertEquals(landscape.left, outside.x)
        assertEquals(landscape.top, outside.y)
    }

    @Test
    fun ratiosRoundTrip() {
        val size = SizeI(800, 400)
        val point = FloatingKeyboardGeometry.positionFor(landscape, size, 0.37f, 0.81f)
        val xRatio = FloatingKeyboardGeometry.xRatio(landscape, size, point.x)
        val yRatio = FloatingKeyboardGeometry.yRatio(landscape, size, point.y)
        // integer based positioning introduces a small rounding error
        assertTrue(kotlin.math.abs(xRatio - 0.37f) < 0.01f)
        assertTrue(kotlin.math.abs(yRatio - 0.81f) < 0.01f)
    }

    @Test
    fun widthPercentConversion() {
        assertEquals(50, FloatingKeyboardGeometry.widthPercent(landscape, landscape.width / 2))
        assertEquals(0, FloatingKeyboardGeometry.widthPercent(Bounds(0, 0, 0, 0), 100))
    }

    @Test
    fun heightPercentConversion() {
        assertEquals(50, FloatingKeyboardGeometry.heightPercent(landscape, landscape.height / 2))
        assertEquals(0, FloatingKeyboardGeometry.heightPercent(Bounds(0, 0, 0, 0), 100))
    }

    @Test
    fun cornerResizeKeepsOppositeCornerFixed() {
        val start = Bounds(500, 300, 1100, 700)
        val moved = FloatingKeyboardGeometry.resizedBounds(
            landscape, start, Corner.BottomRight, dx = 120, dy = 60,
            minWidth = 240, minHeight = 168
        )
        assertEquals(start.left, moved.left)
        assertEquals(start.top, moved.top)
        assertEquals(start.right + 120, moved.right)
        assertEquals(start.bottom + 60, moved.bottom)

        val topLeft = FloatingKeyboardGeometry.resizedBounds(
            landscape, start, Corner.TopLeft, dx = -100, dy = -50,
            minWidth = 240, minHeight = 168
        )
        assertEquals(start.left - 100, topLeft.left)
        assertEquals(start.top - 50, topLeft.top)
        assertEquals(start.right, topLeft.right)
        assertEquals(start.bottom, topLeft.bottom)
    }

    @Test
    fun cornerResizeIsClampedToAreaAndMinSize() {
        val start = Bounds(500, 300, 1100, 700)
        // dragging the bottom-right corner far outside grows up to the available bounds
        val out = FloatingKeyboardGeometry.resizedBounds(
            landscape, start, Corner.BottomRight, dx = 10_000, dy = 10_000,
            minWidth = 240, minHeight = 168
        )
        assertEquals(landscape.right, out.right)
        assertEquals(landscape.bottom, out.bottom)

        // dragging the top-left corner past the bottom-right corner keeps the minimum size
        val tiny = FloatingKeyboardGeometry.resizedBounds(
            landscape, start, Corner.TopLeft, dx = 10_000, dy = 10_000,
            minWidth = 240, minHeight = 168
        )
        assertEquals(240, tiny.width)
        assertEquals(168, tiny.height)
        assertEquals(start.right, tiny.right)
        assertEquals(start.bottom, tiny.bottom)
    }

    @Test
    fun resizeSurvivesWindowShrinkingDuringGesture() {
        val area = Bounds(50, 25, 250, 160)
        val previous = Bounds(500, 300, 1100, 700)
        for (corner in Corner.entries) {
            assertEquals(area, FloatingKeyboardGeometry.resizedBounds(
                area, previous, corner, 30, -40, 240, 168
            ))
        }
    }

    @Test
    fun oldSmallSizeAndAllCornerDragsRespectMinimum() {
        val area = Bounds(10, 20, 810, 320)
        val minimum = SizeI(300, 228)
        assertEquals(minimum, FloatingKeyboardGeometry.sizeFor(
            area, 30, 56, 1.5f, minimum.width, minimum.height, 0.82f
        ))
        val start = Bounds(100, 30, 600, 300)
        for (corner in Corner.entries) {
            val left = corner == Corner.TopLeft || corner == Corner.BottomLeft
            val top = corner == Corner.TopLeft || corner == Corner.TopRight
            val result = FloatingKeyboardGeometry.resizedBounds(
                area, start, corner, if (left) 900 else -900, if (top) 900 else -900,
                minimum.width, minimum.height
            )
            assertEquals(minimum, SizeI(result.width, result.height))
            assertEquals(if (left) start.right else start.left, if (left) result.right else result.left)
            assertEquals(if (top) start.bottom else start.top, if (top) result.bottom else result.top)
        }
    }

    @Test
    fun resetSizeKeepsOriginUnlessNewDimensionsOverflow() {
        val area = Bounds(10, 20, 810, 420)
        val size = FloatingKeyboardGeometry.sizeFor(area, 50, 0, 1.6f, 300, 228, 0.82f)
        assertEquals(SizeI(400, 250), size)
        assertEquals(PointI(76, 80), FloatingKeyboardGeometry.clampPosition(area, size, 76, 80))
        assertEquals(PointI(410, 80), FloatingKeyboardGeometry.clampPosition(area, size, 480, 80))
        assertEquals(PointI(76, 170), FloatingKeyboardGeometry.clampPosition(area, size, 76, 190))
    }
}
