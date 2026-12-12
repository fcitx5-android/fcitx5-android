/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.floating

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.textView
import splitties.views.imageResource
import kotlin.math.abs

/**
 * Decoration and interaction targets that live around the floating keyboard:
 * - the resize frame with four corner brackets (see [FloatingResizeFrame]),
 * - a footer integrated into the bottom of the keyboard card that contains the drag handle,
 * - a reset button in the same footer.
 *
 * All positions are absolute (from the left) so that the floating keyboard does not move when
 * the interface direction is RTL.
 */
internal class FloatingKeyboardChrome(
    override val ctx: Context,
    private val theme: Theme,
    private val onDock: () -> Unit,
    private val onReset: () -> Unit,
    private val dragListener: Listener,
    frameStart: (Corner, Float, Float) -> Unit,
    frameMove: (Corner, Float, Float) -> Unit,
    frameEnd: () -> Unit
) : Ui {

    interface Listener {
        fun onStart(rawX: Float, rawY: Float)
        fun onMove(rawX: Float, rawY: Float)
        fun onEnd()

        /** Called after [onEnd] when the drag was released with a fling velocity (px/s). */
        fun onFling(velocityX: Float, velocityY: Float)
    }

    companion object {
        private const val HANDLE_BAR_HEIGHT_DP = 36
        private const val HANDLE_WIDTH_DP = 72
        private const val HANDLE_HEIGHT_DP = 24
        private const val RESET_HEIGHT_DP = 24
        private const val FOOTER_SIDE_PADDING_DP = 8

        /** Height of the footer that is reserved at the bottom of the floating keyboard card. */
        const val FOOTER_HEIGHT_DP = HANDLE_BAR_HEIGHT_DP

        /** Space around the card that is needed to draw the corner brackets. */
        const val FRAME_MARGIN_DP = 20

        /** Corner radius of the floating keyboard card; the resize brackets follow it. */
        const val CARD_CORNER_RADIUS_DP = 12
    }

    val frameMargin = ctx.dp(FRAME_MARGIN_DP)

    private val handleWidth = ctx.dp(HANDLE_WIDTH_DP)
    private val handleHeight = ctx.dp(HANDLE_HEIGHT_DP)
    private val resetHeight = ctx.dp(RESET_HEIGHT_DP)
    private val footerSidePadding = ctx.dp(FOOTER_SIDE_PADDING_DP)
    private val footerHeight = ctx.dp(FOOTER_HEIGHT_DP)

    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val doubleTapTimeout = ViewConfiguration.getDoubleTapTimeout().toLong()
    private val minFlingVelocity = ViewConfiguration.get(ctx).scaledMinimumFlingVelocity
    private val maxFlingVelocity = ViewConfiguration.get(ctx).scaledMaximumFlingVelocity

    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var bracketsShown = false
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private var velocityTracker: VelocityTracker? = null

    private val rippleColor = ColorStateList.valueOf(theme.keyPressHighlightColor)

    private fun pillBackground(radius: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = radius.toFloat()
        setColor(theme.altKeyBackgroundColor)
        setStroke(ctx.dp(1), theme.dividerColor)
    }

    private fun pillRipple(radius: Int) =
        RippleDrawable(rippleColor, pillBackground(radius), null)

    private fun touchHandler(listener: Listener): View.OnTouchListener =
        View.OnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    moved = false
                    bracketsShown = false
                    downX = event.rawX
                    downY = event.rawY
                    InputFeedbacks.hapticFeedback(view)
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain()
                    addVelocityMovement(event)
                    listener.onStart(event.rawX, event.rawY)
                    listener.onMove(event.rawX, event.rawY)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downX) > touchSlop || abs(event.rawY - downY) > touchSlop) {
                        moved = true
                    }
                    if (moved && !bracketsShown) {
                        bracketsShown = true
                        resizeFrame.show()
                    }
                    addVelocityMovement(event)
                    listener.onMove(event.rawX, event.rawY)
                }
                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    listener.onEnd()
                    addVelocityMovement(event)
                    val (vx, vy) = flingVelocity()
                    if (moved && (abs(vx) > minFlingVelocity || abs(vy) > minFlingVelocity)) {
                        // brackets stay visible until the fling settles
                        listener.onFling(vx, vy)
                    } else {
                        resizeFrame.hide()
                    }
                    if (!moved) {
                        maybeDock(event)
                    }
                    // keeps accessibility/lint happy: the handle is an interactive view
                    view.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    listener.onEnd()
                    moved = false
                    bracketsShown = false
                    velocityTracker?.recycle()
                    velocityTracker = null
                    resizeFrame.hide()
                }
                else -> {}
            }
            true
        }

    /**
     * VelocityTracker works on the event coordinates local to the view. The drag handle moves
     * together with the finger, so local coordinates stay almost constant; translate a copy of
     * the event to the raw (screen) coordinates instead.
     */
    private fun addVelocityMovement(event: MotionEvent) {
        val tracker = velocityTracker ?: return
        val copy = MotionEvent.obtain(event)
        copy.offsetLocation(event.rawX - event.x, event.rawY - event.y)
        tracker.addMovement(copy)
        copy.recycle()
    }

    private fun flingVelocity(): Pair<Float, Float> {
        val tracker = velocityTracker ?: return 0f to 0f
        tracker.computeCurrentVelocity(1000, maxFlingVelocity.toFloat())
        val vx = tracker.xVelocity
        val vy = tracker.yVelocity
        tracker.recycle()
        velocityTracker = null
        return vx to vy
    }

    /** Double tapping the drag handle brings the keyboard back to the docked layout. */
    private fun maybeDock(event: MotionEvent) {
        val now = event.eventTime
        val isDoubleTap = lastTapTime != 0L && now - lastTapTime <= doubleTapTimeout &&
                abs(event.rawX - lastTapX) <= touchSlop &&
                abs(event.rawY - lastTapY) <= touchSlop
        if (isDoubleTap) {
            lastTapTime = 0L
            onDock()
        } else {
            lastTapTime = now
            lastTapX = event.rawX
            lastTapY = event.rawY
        }
    }

    /** Fullscreen overlay that draws the corner brackets and handles corner drags. */
    val resizeFrame = FloatingResizeFrame(
        ctx, ctx.dp(CARD_CORNER_RADIUS_DP), frameStart, frameMove, frameEnd
    )

    /** Fade the brackets out, after [delayMs] so the final position of a fling can be seen. */
    fun hideResizeFrame(delayMs: Long = 260L) = resizeFrame.hide(delayMs)

    val dragHandle: ImageView = imageView {
        isClickable = true
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = ctx.getString(R.string.drag_floating_keyboard)
        imageResource = R.drawable.ic_baseline_drag_handle_24
        imageTintList = ColorStateList.valueOf(theme.altKeyTextColor)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        background = pillRipple(handleHeight / 2)
        setOnTouchListener(touchHandler(dragListener))
        // activating the handle from an accessibility service docks the keyboard
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun performAccessibilityAction(
                host: View, action: Int, args: Bundle?
            ): Boolean {
                if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                    onDock()
                    return true
                }
                return super.performAccessibilityAction(host, action, args)
            }
        }
    }

    val resetButton: TextView = textView {
        text = ctx.getString(R.string.reset_floating_keyboard)
        textSize = 12f
        setTextColor(theme.altKeyTextColor)
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = ctx.getString(R.string.reset_floating_keyboard)
        background = pillRipple(resetHeight / 2)
        setPadding(ctx.dp(10), 0, ctx.dp(10), 0)
        setOnClickListener { onReset() }
    }

    override val root: FrameLayout = frameLayout {
        isClickable = false
        isFocusable = false
        // Must stay above the floating keyboard card, which has a 6dp elevation.
        elevation = ctx.dp(8).toFloat()
        add(dragHandle, lParams(handleWidth, handleHeight))
        add(resetButton, lParams(ViewGroup.LayoutParams.WRAP_CONTENT, resetHeight))
        add(resizeFrame, lParams(matchParent, matchParent))
    }

    var visible: Boolean
        get() = root.visibility == View.VISIBLE
        set(value) {
            root.visibility = if (value) View.VISIBLE else View.GONE
        }

    private fun FrameLayout.LayoutParams.setPosition(left: Int, top: Int) {
        leftMargin = left
        topMargin = top
    }

    /**
     * Position the chrome around the floating keyboard rectangle.
     */
    fun positionTo(keyboard: Rect, containerWidth: Int, containerHeight: Int) {
        resizeFrame.target = keyboard
        val handleCenterX = keyboard.centerX()
        val handleLeft = (handleCenterX - handleWidth / 2)
            .coerceIn(0, (containerWidth - handleWidth).coerceAtLeast(0))
        // the drag handle lives in the footer inside the keyboard card
        val footerTop = keyboard.bottom - footerHeight
        val handleTop = footerTop + (footerHeight - handleHeight) / 2
        dragHandle.updateLayoutParams<FrameLayout.LayoutParams> {
            setPosition(handleLeft, handleTop.coerceIn(0, (containerHeight - handleHeight).coerceAtLeast(0)))
        }
        resetButton.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val resetWidth = resetButton.measuredWidth.coerceAtLeast(ctx.dp(56))
        resetButton.updateLayoutParams<FrameLayout.LayoutParams> {
            width = resetWidth
            height = resetHeight
            val left = (keyboard.right - footerSidePadding - resetWidth)
                .coerceIn(keyboard.left, (containerWidth - resetWidth).coerceAtLeast(0))
            setPosition(left, handleTop.coerceIn(0, (containerHeight - resetHeight).coerceAtLeast(0)))
        }
    }
}
