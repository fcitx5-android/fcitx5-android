/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.floating

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.view.updateLayoutParams
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.InputFeedbacks
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.utils.circlePressHighlightDrawable
import org.fcitx.fcitx5.android.data.theme.Theme
import splitties.dimensions.dp
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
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
        const val FOOTER_HEIGHT_DP = 36

        const val FRAME_MARGIN_DP = 20

        /** Corner radius of the floating keyboard card; the resize brackets follow it. */
        const val CARD_CORNER_RADIUS_DP = 16
    }

    val frameMargin = ctx.dp(FRAME_MARGIN_DP)

    private val handleWidth = ctx.dp(96)
    private val resetWidth = ctx.dp(44)
    private val footerSidePadding = ctx.dp(10)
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

    private val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation
    private val rippleColor = ColorStateList.valueOf(theme.keyPressHighlightColor)

    private fun footerRipple() = if (disableAnimation) {
        circlePressHighlightDrawable(theme.keyPressHighlightColor)
    } else RippleDrawable(rippleColor, null, GradientDrawable().apply {
        cornerRadius = footerHeight / 2f
        setColor(android.graphics.Color.WHITE)
    })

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
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.rawX - downX) > touchSlop || abs(event.rawY - downY) > touchSlop) {
                        moved = true
                    }
                    if (moved && !bracketsShown) {
                        bracketsShown = true
                        lastTapTime = 0L
                        resizeFrame.show()
                    }
                    addVelocityMovement(event)
                    if (moved) listener.onMove(event.rawX, event.rawY)
                }
                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    listener.onEnd()
                    addVelocityMovement(event)
                    val (vx, vy) = flingVelocity()
                    if (!disableAnimation && moved && (abs(vx) > minFlingVelocity || abs(vy) > minFlingVelocity)) {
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
        // Keep the entire footer height touchable around the slim grip.
        background = InsetDrawable(GradientDrawable().apply {
            cornerRadius = ctx.dp(3).toFloat()
            setColor(theme.altKeyTextColor)
        }, ctx.dp(20), ctx.dp(16), ctx.dp(20), ctx.dp(16))
        foreground = footerRipple()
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

    val resetButton: ImageView = imageView {
        imageResource = R.drawable.ic_baseline_settings_backup_restore_24
        imageTintList = ColorStateList.valueOf(theme.altKeyTextColor)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(ctx.dp(12), ctx.dp(8), ctx.dp(12), ctx.dp(8))
        isFocusable = true
        contentDescription = ctx.getString(R.string.reset_floating_keyboard)
        background = footerRipple()
        setOnClickListener { onReset() }
    }

    override val root: FrameLayout = frameLayout {
        isMotionEventSplittingEnabled = false
        isClickable = false
        isFocusable = false
        // Must stay above the floating keyboard card, which has a 6dp elevation.
        elevation = ctx.dp(8).toFloat()
        add(dragHandle, lParams(handleWidth, footerHeight))
        add(resetButton, lParams(resetWidth, footerHeight))
        add(resizeFrame, lParams(matchParent, matchParent))
    }

    var visible: Boolean
        get() = root.visibility == View.VISIBLE
        set(value) {
            root.visibility = if (value) View.VISIBLE else View.GONE
        }

    fun positionTo(keyboard: Rect) {
        resizeFrame.target = keyboard
        val top = keyboard.bottom - footerHeight
        val inset = footerSidePadding.coerceAtMost(keyboard.width() / 12)
        val buttonWidth = resetWidth.coerceAtMost(keyboard.width() / 4)
        val gripWidth = handleWidth.coerceAtMost(keyboard.width() - 2 * (buttonWidth + inset))
        dragHandle.place(keyboard.centerX() - gripWidth / 2, top, gripWidth)
        resetButton.place(keyboard.right - inset - buttonWidth, top, buttonWidth)
    }

    private fun View.place(left: Int, top: Int, targetWidth: Int) {
        val params = layoutParams as FrameLayout.LayoutParams
        if (params.leftMargin == left && params.topMargin == top && params.width == targetWidth) return
        updateLayoutParams<FrameLayout.LayoutParams> {
            gravity = android.view.Gravity.LEFT or android.view.Gravity.TOP
            leftMargin = left
            topMargin = top
            width = targetWidth
        }
    }
}
