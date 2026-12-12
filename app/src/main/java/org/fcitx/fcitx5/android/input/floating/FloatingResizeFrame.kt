/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import org.fcitx.fcitx5.android.R
import splitties.dimensions.dp
import kotlin.math.abs

/**
 * Draws the resize brackets around the floating keyboard card.
 *
 * The brackets are white, semi-transparent, and are invisible while the keyboard is idle: they
 * fade in as soon as a drag or resize gesture starts and fade out again when it ends. Each
 * bracket is a rounded elbow that follows the rounded corner of the card, with short arms
 * ending in round caps.
 *
 * Touching near one of the corners starts a corner resize; touches anywhere else are ignored
 * (and therefore keep passing through to the host app, since this view returns `false` from
 * [onTouchEvent]).
 */
@SuppressLint("ViewConstructor")
internal class FloatingResizeFrame(
    context: Context,
    private val cardRadius: Int,
    private val onGestureStart: (Corner, Float, Float) -> Unit,
    private val onGestureMove: (Corner, Float, Float) -> Unit,
    private val onGestureEnd: () -> Unit
) : View(context) {

    companion object {
        private const val SHOW_DURATION_MS = 120L
        private const val HIDE_DURATION_MS = 220L

        /** Time the brackets stay visible after a gesture ends, so the result is visible. */
        private const val HIDE_DELAY_MS = 260L
    }

    private val gap = dp(4)
    private val arm = dp(16)
    private val strokeWidth = dp(3)
    private val touchRadius = dp(28)

    /** How far the corner hotspot may reach into the card, next to the corner. */
    private val innerGrab = dp(10)

    private val path = Path()
    private val arcRect = RectF()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@FloatingResizeFrame.strokeWidth.toFloat()
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /**
     * Two very light strokes under the white line, so it stays visible on light content
     * without looking outlined.
     */
    private val shadowWidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeWidth = (this@FloatingResizeFrame.strokeWidth + dp(3)).toFloat()
        color = SHADOW_WIDE_COLOR
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeWidth = (this@FloatingResizeFrame.strokeWidth + dp(2)).toFloat()
        color = SHADOW_COLOR
    }

    /** The floating keyboard rect, in this view's coordinates. */
    var target: Rect? = null
        set(value) {
            if (field == value) return
            field = value?.let { Rect(it) }
            invalidate()
        }

    private var activeCorner: Corner? = null

    init {
        isFocusable = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        contentDescription = context.getString(R.string.resize_floating_keyboard)
        // Hidden by default; shown while the user drags or resizes.
        alpha = 0f
    }

    /** Fade the brackets in; called when a drag or resize gesture starts. */
    fun show() {
        animate().cancel()
        animate()
            .alpha(1f)
            .setStartDelay(0L)
            .setDuration(SHOW_DURATION_MS)
            .start()
    }

    /** Fade the brackets out, optionally after [delayMs] so the new position can be seen. */
    fun hide(delayMs: Long = HIDE_DELAY_MS) {
        animate().cancel()
        animate()
            .alpha(0f)
            .setDuration(HIDE_DURATION_MS)
            .setStartDelay(delayMs)
            .start()
    }

    private fun corners(rect: Rect): Array<Pair<Corner, IntArray>> = arrayOf(
        Corner.TopLeft to intArrayOf(rect.left, rect.top),
        Corner.TopRight to intArrayOf(rect.right, rect.top),
        Corner.BottomLeft to intArrayOf(rect.left, rect.bottom),
        Corner.BottomRight to intArrayOf(rect.right, rect.bottom)
    )

    override fun onDraw(canvas: Canvas) {
        val rect = target ?: return
        val radius = cardRadius.toFloat() + gap
        for ((corner, point) in corners(rect)) {
            val x = point[0].toFloat()
            val y = point[1].toFloat()
            buildBracket(corner, x, y, radius)
            // A two-level soft halo; kept very light so the white line does not look outlined.
            canvas.drawPath(path, shadowWidePaint)
            canvas.drawPath(path, shadowPaint)
            paint.color = if (corner == activeCorner) ACTIVE_COLOR else IDLE_COLOR
            canvas.drawPath(path, paint)
        }
    }

    /**
     * Builds a rounded elbow that follows the corner of the card, with two short arms.
     * Both ends use round caps, so the tips are semicircular.
     */
    private fun buildBracket(corner: Corner, x: Float, y: Float, radius: Float) {
        path.reset()
        when (corner) {
            Corner.TopLeft -> {
                val cx = x + cardRadius
                val cy = y + cardRadius
                arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
                path.moveTo(x - gap, y + cardRadius + arm)
                path.lineTo(x - gap, y + cardRadius)
                path.arcTo(arcRect, 180f, 90f)
                path.lineTo(x + cardRadius + arm, y - gap)
            }
            Corner.TopRight -> {
                val cx = x - cardRadius
                val cy = y + cardRadius
                arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
                path.moveTo(x - cardRadius - arm, y - gap)
                path.lineTo(x - cardRadius, y - gap)
                path.arcTo(arcRect, 270f, 90f)
                path.lineTo(x + gap, y + cardRadius + arm)
            }
            Corner.BottomLeft -> {
                val cx = x + cardRadius
                val cy = y - cardRadius
                arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
                path.moveTo(x - gap, y - cardRadius - arm)
                path.lineTo(x - gap, y - cardRadius)
                path.arcTo(arcRect, 180f, -90f)
                path.lineTo(x + cardRadius + arm, y + gap)
            }
            Corner.BottomRight -> {
                val cx = x - cardRadius
                val cy = y - cardRadius
                arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
                path.moveTo(x + gap, y - cardRadius - arm)
                path.lineTo(x + gap, y - cardRadius)
                path.arcTo(arcRect, 0f, 90f)
                path.lineTo(x - cardRadius - arm, y + gap)
            }
        }
    }

    /**
     * The corner hotspots cover the bracket area outside of the card plus a small strip inside
     * it, so that the footer widgets and the keys further inside keep receiving their touches.
     */
    private fun hit(corner: Corner, rect: Rect, px: Float, py: Float): Boolean {
        val (cx, cy) = when (corner) {
            Corner.TopLeft -> rect.left.toFloat() to rect.top.toFloat()
            Corner.TopRight -> rect.right.toFloat() to rect.top.toFloat()
            Corner.BottomLeft -> rect.left.toFloat() to rect.bottom.toFloat()
            Corner.BottomRight -> rect.right.toFloat() to rect.bottom.toFloat()
        }
        // Accept the bracket area itself, plus a small strip inside the card next to the
        // corner, but not the card interior further away, so that footer widgets and the
        // topmost keys keep receiving their own touches.
        val near = when (corner) {
            Corner.TopLeft -> px <= cx + innerGrab && py <= cy + innerGrab
            Corner.TopRight -> px >= cx - innerGrab && py <= cy + innerGrab
            Corner.BottomLeft -> px <= cx + innerGrab && py >= cy - innerGrab
            Corner.BottomRight -> px >= cx - innerGrab && py >= cy - innerGrab
        }
        return near && abs(px - cx) <= touchRadius && abs(py - cy) <= touchRadius
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val rect = target ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val corner = Corner.entries.firstOrNull { hit(it, rect, event.x, event.y) }
                    ?: return false
                activeCorner = corner
                invalidate()
                show()
                onGestureStart(corner, event.rawX, event.rawY)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val corner = activeCorner ?: return false
                onGestureMove(corner, event.rawX, event.rawY)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (activeCorner == null) return false
                activeCorner = null
                invalidate()
                onGestureEnd()
                hide()
                return true
            }
        }
        return false
    }

    private val windowOffset = IntArray(2)

    /** Add corner hotspots in window coordinates to the IME touchable region. */
    fun collectTouchBounds(out: Region) {
        getLocationInWindow(windowOffset)
        val rect = target ?: return
        for ((corner, point) in corners(rect)) {
            val x = point[0]
            val y = point[1]
            val hotspot = when (corner) {
                Corner.TopLeft ->
                    Rect(x - touchRadius, y - touchRadius, x + innerGrab, y + innerGrab)
                Corner.TopRight ->
                    Rect(x - innerGrab, y - touchRadius, x + touchRadius, y + innerGrab)
                Corner.BottomLeft ->
                    Rect(x - touchRadius, y - innerGrab, x + innerGrab, y + touchRadius)
                Corner.BottomRight ->
                    Rect(x - innerGrab, y - innerGrab, x + touchRadius, y + touchRadius)
            }
            hotspot.offset(windowOffset[0], windowOffset[1])
            out.op(hotspot, Region.Op.UNION)
        }
    }
}

private const val IDLE_COLOR = 0xCCFFFFFF.toInt()
private const val ACTIVE_COLOR = 0xFFFFFFFF.toInt()
private const val SHADOW_WIDE_COLOR = 0x14000000
private const val SHADOW_COLOR = 0x55000000
