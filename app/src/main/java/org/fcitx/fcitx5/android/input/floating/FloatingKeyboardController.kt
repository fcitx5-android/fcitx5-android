/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.floating

import android.content.Context
import android.graphics.Rect
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import splitties.dimensions.dp
import kotlin.math.roundToInt

/**
 * Owns the floating keyboard mode and geometry.
 *
 * This class intentionally knows nothing about the views that make up the keyboard: it only
 * calculates the keyboard rectangle, interprets drag/resize gestures and persists relative
 * coordinates. [org.fcitx.fcitx5.android.input.InputView] is responsible for applying the
 * geometry to the actual views and for updating the IME insets.
 *
 * All coordinates are relative to the IME window (which is fullscreen).
 */
internal class FloatingKeyboardController(
    context: Context,
    barHeightDp: Int,
    footerHeightDp: Int,
    private val prefs: AppPrefs.Internal,
    private val onModeChanged: (floating: Boolean) -> Unit,
    private val onGeometryChanged: (Rect) -> Unit
) {

    companion object {
        private const val DEFAULT_WIDTH_PERCENT = 50
        private const val MAX_HEIGHT_FRACTION = 0.82f
        // Ten keys across and four rows with space for secondary labels.
        private const val MIN_WIDTH_DP = 10 * 30
        private const val MIN_ROWS_HEIGHT_DP = 4 * 38
    }

    val minWidthPx = context.dp(MIN_WIDTH_DP)
    val minHeightPx = context.dp(barHeightDp) + context.dp(footerHeightDp) + context.dp(MIN_ROWS_HEIGHT_DP)
    val canFloat: Boolean
        get() = isLandscape && available.width() >= minWidthPx && available.height() >= minHeightPx

    private val available = Rect()
    private var portraitAspect = 1.5f

    /**
     * Whether the current orientation is landscape. Floating mode is landscape only for now.
     */
    var isLandscape = false
        private set

    var isFloating = false
        private set

    val geometry = Rect()

    private var initialized = false

    private var dragStartX = 0f
    private var dragStartY = 0f
    private val dragStartGeometry = Rect()

    private var resizeStartX = 0f
    private var resizeStartY = 0f
    private val resizeStartGeometry = Rect()

    val isEnabledByUser: Boolean
        get() = prefs.floatingKeyboardEnabled.getValue()

    /**
     * Update the area in which the keyboard can be placed.
     *
     * @param area The rectangle that the floating keyboard (including its handles) must fit in.
     * @param aspect Width / height ratio of the portrait keyboard.
     * @param restore Whether to restore the size/position from preferences. This should be `true`
     * when the host view size or orientation changed, and `false` when only the insets changed.
     */
    fun updateEnvironment(area: Rect, aspect: Float, restore: Boolean) {
        val changed = available != area
        available.set(area)
        portraitAspect = aspect.takeIf { it.isFinite() && it > 0f } ?: 1.5f
        // Temporary docking must not erase the user's landscape preference.
        if (!canFloat) {
            setFloating(false, persist = false)
            return
        }
        if (!isFloating) {
            if (isEnabledByUser) setFloating(true, persist = false)
            return
        }
        if (restore || !initialized) {
            restoreGeometry()
        } else if (changed) {
            // keep the current keyboard on screen when the available area shrinks/grows
            clampCurrentGeometry()
        }
    }

    /**
     * Call this when the configuration (orientation) changes.
     */
    fun onOrientationChanged(landscape: Boolean) {
        if (isLandscape == landscape) return
        isLandscape = landscape
        if (!landscape) {
            // Portrait always uses the normal docked layout, but the user's landscape
            // preference is preserved so that rotating back restores floating mode.
            if (isFloating) setFloating(false, persist = false)
        }
    }

    /**
     * Toggle floating mode. Has no effect in portrait.
     */
    fun toggle() {
        if (!isLandscape) return
        setFloating(!isFloating, persist = true)
    }

    fun setFloating(floating: Boolean, persist: Boolean) {
        if (isFloating == floating) return
        if (floating && !canFloat) return
        isFloating = floating
        initialized = false
        if (persist && isLandscape) {
            prefs.floatingKeyboardEnabled.setValue(floating)
        }
        onModeChanged(floating)
        if (floating) {
            if (!available.isEmpty) restoreGeometry()
        }
    }

    private fun restoreGeometry() {
        if (available.isEmpty) return
        val widthPercent = prefs.floatingKeyboardWidthPercent.getValue()
            .coerceIn(1, 100)
        val heightPercent = prefs.floatingKeyboardHeightPercent.getValue()
            .coerceIn(0, 100)
        val size = FloatingKeyboardGeometry.sizeFor(
            available.toBounds(),
            widthPercent,
            heightPercent,
            portraitAspect,
            minWidthPx,
            minHeightPx,
            MAX_HEIGHT_FRACTION
        )
        if (size.width <= 0 || size.height <= 0) return
        val pos = FloatingKeyboardGeometry.positionFor(
            available.toBounds(),
            size,
            prefs.floatingKeyboardXRatio.getValue(),
            prefs.floatingKeyboardYRatio.getValue()
        )
        geometry.set(pos.x, pos.y, pos.x + size.width, pos.y + size.height)
        initialized = true
        notifyGeometryChanged()
    }

    private fun clampCurrentGeometry() {
        val bounds = available.toBounds()
        val size = FloatingKeyboardGeometry.sizeFor(
            bounds,
            FloatingKeyboardGeometry.widthPercent(bounds, geometry.width())
                .coerceIn(1, 100),
            FloatingKeyboardGeometry.heightPercent(bounds, geometry.height())
                .coerceIn(1, 100),
            portraitAspect,
            minWidthPx,
            minHeightPx,
            MAX_HEIGHT_FRACTION
        )
        val pos = FloatingKeyboardGeometry.clampPosition(
            available.toBounds(),
            size,
            geometry.left,
            geometry.top
        )
        geometry.set(pos.x, pos.y, pos.x + size.width, pos.y + size.height)
        notifyGeometryChanged()
    }

    /**
     * Recalculate the geometry using the current preferences. Called when keyboard size
     * preferences change.
     */
    fun refreshFromPreferences() {
        if (!isFloating || available.isEmpty) return
        restoreGeometry()
    }

    private fun notifyGeometryChanged() {
        onGeometryChanged(geometry)
    }

    fun beginDrag(rawX: Float, rawY: Float) {
        if (!isFloating) return
        dragStartX = rawX
        dragStartY = rawY
        dragStartGeometry.set(geometry)
    }

    fun drag(rawX: Float, rawY: Float) {
        if (!isFloating) return
        val dx = (rawX - dragStartX).roundToInt()
        val dy = (rawY - dragStartY).roundToInt()
        val pos = FloatingKeyboardGeometry.clampPosition(
            available.toBounds(),
            SizeI(geometry.width(), geometry.height()),
            dragStartGeometry.left + dx,
            dragStartGeometry.top + dy
        )
        moveToRaw(pos.x, pos.y)
    }

    fun endDrag() {
        if (!isFloating || available.isEmpty || geometry.isEmpty) return
        val pos = FloatingKeyboardGeometry.clampPosition(
            available.toBounds(), SizeI(geometry.width(), geometry.height()), geometry.left, geometry.top
        )
        moveToRaw(pos.x, pos.y)
        persistPosition()
    }

    /**
     * Snapshot of the area the keyboard is allowed to occupy, used by the fling animation.
     */
    fun availableBounds(): Rect = if (available.isEmpty) Rect() else Rect(available)

    /**
     * Move the keyboard to an absolute position without clamping, for animations that handle
     * their own bounds (fling overscroll and spring-back).
     */
    fun moveToRaw(x: Int, y: Int) {
        if (!isFloating) return
        if (geometry.left == x && geometry.top == y) return
        geometry.offsetTo(x, y)
        notifyGeometryChanged()
    }

    fun beginResize(corner: Corner, rawX: Float, rawY: Float) {
        if (!isFloating) return
        resizeStartX = rawX
        resizeStartY = rawY
        resizeStartGeometry.set(geometry)
    }

    fun resize(corner: Corner, rawX: Float, rawY: Float) {
        if (!isFloating) return
        val bounds = FloatingKeyboardGeometry.resizedBounds(
            available.toBounds(),
            Bounds(
                resizeStartGeometry.left, resizeStartGeometry.top,
                resizeStartGeometry.right, resizeStartGeometry.bottom
            ),
            corner,
            (rawX - resizeStartX).roundToInt(),
            (rawY - resizeStartY).roundToInt(),
            minWidthPx,
            minHeightPx
        )
        geometry.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
        notifyGeometryChanged()
    }

    fun endResize() {
        if (!isFloating || geometry == resizeStartGeometry) return
        val bounds = available.toBounds()
        prefs.floatingKeyboardWidthPercent.setValue(
            FloatingKeyboardGeometry.widthPercent(bounds, geometry.width())
                .coerceIn(1, 100)
        )
        prefs.floatingKeyboardHeightPercent.setValue(
            FloatingKeyboardGeometry.heightPercent(bounds, geometry.height())
                .coerceIn(1, 100)
        )
        persistPosition()
    }

    /** Reset the floating keyboard to its default size and position. */
    fun reset() {
        if (!isFloating || available.isEmpty) return
        val bounds = available.toBounds()
        val size = FloatingKeyboardGeometry.sizeFor(
            bounds,
            DEFAULT_WIDTH_PERCENT,
            0,
            portraitAspect,
            minWidthPx,
            minHeightPx,
            MAX_HEIGHT_FRACTION
        )
        val pos = FloatingKeyboardGeometry.positionFor(bounds, size, 0.5f, 1f)
        prefs.floatingKeyboardWidthPercent.setValue(DEFAULT_WIDTH_PERCENT)
        prefs.floatingKeyboardHeightPercent.setValue(0)
        prefs.floatingKeyboardXRatio.setValue(0.5f)
        prefs.floatingKeyboardYRatio.setValue(1f)
        geometry.set(pos.x, pos.y, pos.x + size.width, pos.y + size.height)
        notifyGeometryChanged()
    }

    private fun persistPosition() {
        val bounds = available.toBounds()
        val size = SizeI(geometry.width(), geometry.height())
        prefs.floatingKeyboardXRatio.setValue(
            FloatingKeyboardGeometry.xRatio(bounds, size, geometry.left)
        )
        prefs.floatingKeyboardYRatio.setValue(
            FloatingKeyboardGeometry.yRatio(bounds, size, geometry.top)
        )
    }

    private fun Rect.toBounds() = Bounds(left, top, right, bottom)
}
