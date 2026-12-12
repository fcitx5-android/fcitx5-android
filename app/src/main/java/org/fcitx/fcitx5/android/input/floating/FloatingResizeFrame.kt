/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.floating

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.view.MotionEvent
import android.view.View
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.dimensions.dp
import kotlin.math.abs

/**
 * Draws the resize brackets around the floating keyboard card.
 *
 * The brackets are drawn just outside the four corners of the card. Touching near one of the
 * corners starts a corner resize; touches anywhere else are ignored (and therefore keep passing
 * through to the host app, since this view returns `false` from [onTouchEvent]).
 */
@SuppressLint("ViewConstructor")
internal class FloatingResizeFrame(
    context: Context,
    theme: Theme,
    private val cardRadius: Int,
    private val onGestureStart: (Corner, Float, Float) -> Unit,
    private val onGestureMove: (Corner, Float, Float) -> Unit,
    private val onGestureEnd: () -> Unit
) : View(context) {

    private val gap = dp(4)
    private val arm = dp(14)
    private val strokeWidth = dp(2.5f)
    private val touchRadius = dp(30)

    private val path = Path()
    private val arcRect = RectF()

    private val bracketColor = theme.accentKeyBackgroundColor
    private val activeColor = theme.altKeyTextColor

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@FloatingResizeFrame.strokeWidth
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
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
    }

    private fun corners(rect: Rect): Array<Pair<Corner, IntArray>> = arrayOf(
        Corner.TopLeft to intArrayOf(rect.left, rect.top),
        Corner.TopRight to intArrayOf(rect.right, rect.top),
        Corner.BottomLeft to intArrayOf(rect.left, rect.bottom),
        Corner.BottomRight to intArrayOf(rect.right, rect.bottom)
    )

    override fun onDraw(canvas: Canvas) {
        val rect = target ?: return
        for ((corner, point) in corners(rect)) {
            val x = point[0].toFloat()
            val y = point[1].toFloat()
            paint.color = if (corner == activeCorner) {
                activeColor
            } else {
                ColorUtils.withAlpha(bracketColor, 0x8A)
            }
            // Rounded brackets that follow the rounded corners of the card, drawn just
            // outside it: an arc around the card corner with two arms along its edges.
            val r = cardRadius
            path.reset()
            when (corner) {
                Corner.TopLeft -> {
                    val cx = x + r
                    val cy = y + r
                    arcRect.set(cx - r - gap, cy - r - gap, cx + r + gap, cy + r + gap)
                    path.moveTo(x - gap, y + r + arm)
                    path.lineTo(x - gap, y + r)
                    path.arcTo(arcRect, 180f, 90f, false)
                    path.lineTo(x + r + arm, y - gap)
                }
                Corner.TopRight -> {
                    val cx = x - r
                    val cy = y + r
                    arcRect.set(cx - r - gap, cy - r - gap, cx + r + gap, cy + r + gap)
                    path.moveTo(x - r - arm, y - gap)
                    path.lineTo(x - r, y - gap)
                    path.arcTo(arcRect, 270f, 90f, false)
                    path.lineTo(x + gap, y + r + arm)
                }
                Corner.BottomLeft -> {
                    val cx = x + r
                    val cy = y - r
                    arcRect.set(cx - r - gap, cy - r - gap, cx + r + gap, cy + r + gap)
                    path.moveTo(x - gap, y - r - arm)
                    path.lineTo(x - gap, y - r)
                    path.arcTo(arcRect, 180f, -90f, false)
                    path.lineTo(x + r + arm, y + gap)
                }
                Corner.BottomRight -> {
                    val cx = x - r
                    val cy = y - r
                    arcRect.set(cx - r - gap, cy - r - gap, cx + r + gap, cy + r + gap)
                    path.moveTo(x + gap, y - r - arm)
                    path.lineTo(x + gap, y - r)
                    path.arcTo(arcRect, 0f, 90f, false)
                    path.lineTo(x - r - arm, y + gap)
                }
            }
            canvas.drawPath(path, paint)
        }
    }

    /**
     * The brackets are touchable only outside of the card, so that the views inside the footer
     * (drag handle, reset button) keep receiving their own touches.
     */
    private fun hit(corner: Corner, rect: Rect, px: Float, py: Float): Boolean {
        val (cx, cy) = when (corner) {
            Corner.TopLeft -> rect.left.toFloat() to rect.top.toFloat()
            Corner.TopRight -> rect.right.toFloat() to rect.top.toFloat()
            Corner.BottomLeft -> rect.left.toFloat() to rect.bottom.toFloat()
            Corner.BottomRight -> rect.right.toFloat() to rect.bottom.toFloat()
        }
        // Accept the bracket area itself (the arms reach slightly into the card), but not
        // the card interior further away from the corner, so that footer widgets and the
        // topmost keys keep receiving their own touches.
        val near = when (corner) {
            Corner.TopLeft -> px <= cx + arm && py <= cy + arm
            Corner.TopRight -> px >= cx - arm && py <= cy + arm
            Corner.BottomLeft -> px <= cx + arm && py >= cy - arm
            Corner.BottomRight -> px >= cx - arm && py >= cy - arm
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
                return true
            }
        }
        return false
    }

    /** Add the touchable corner hotspots to [out], for the IME touchable region. */
    fun collectTouchBounds(out: Region) {
        val rect = target ?: return
        for ((corner, point) in corners(rect)) {
            val x = point[0]
            val y = point[1]
            val hotspot = when (corner) {
                Corner.TopLeft -> Rect(x - touchRadius, y - touchRadius, x, y)
                Corner.TopRight -> Rect(x, y - touchRadius, x + touchRadius, y)
                Corner.BottomLeft -> Rect(x - touchRadius, y, x, y + touchRadius)
                Corner.BottomRight -> Rect(x, y, x + touchRadius, y + touchRadius)
            }
            out.op(hotspot, Region.Op.UNION)
        }
    }
}

private object ColorUtils {
    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
}
