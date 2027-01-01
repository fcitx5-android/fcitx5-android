/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.wm

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Point
import android.graphics.Rect
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.Keep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceProvider
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.input.InputState
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.keyboard.KeyboardHeightPercentBase
import org.fcitx.fcitx5.android.input.preedit.PreeditUi
import org.fcitx.fcitx5.android.utils.windowManager
import splitties.dimensions.dp
import splitties.views.backgroundColor
import splitties.views.dsl.core.frameLayout
import splitties.views.horizontalPadding

@SuppressLint("ViewConstructor")
class WindowHost(
    context: Context,
    theme: Theme,
    private val popups: View
) : ViewGroup(context) {
    private val prefs = AppPrefs.getInstance()
    private val keyBorder = ThemeManager.prefs.keyBorder.getValue()
    private val keyboard = prefs.keyboard
    private val heightBase = prefs.advanced.keyboardHeightPercentBase
    private val sizeKeys = with(keyboard) {
        setOf(
            heightBase.key, keyboardHeightPercent.key, keyboardHeightPercentLandscape.key,
            keyboardSidePadding.key, keyboardSidePaddingLandscape.key,
            keyboardBottomPadding.key, keyboardBottomPaddingLandscape.key
        )
    }

    private val preedit = PreeditUi(context, theme) {
        backgroundColor = if (!keyBorder && theme is Theme.Builtin) theme.barColor else theme.backgroundColor
        horizontalPadding = dp(8)
    }.apply {
        root.alpha = 0.8f
        root.visibility = INVISIBLE
    }

    val content = context.frameLayout(R.id.input_window) {
        isMotionEventSplittingEnabled = true
    }
    val decoration = context.frameLayout {
        isMotionEventSplittingEnabled = true
        if (!keyBorder) backgroundColor = theme.barColor
    }
    private val group = FrameLayout(context).apply {
        isMotionEventSplittingEnabled = true
        addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageDrawable(theme.backgroundDrawable(keyBorder))
            // Give fingers on padding a separate target while another finger types.
            isClickable = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        addView(decoration)
        addView(content)
    }

    init {
        isMotionEventSplittingEnabled = true
        addView(preedit.root)
        addView(group)
        addView(popups)
    }

    fun bind(scope: CoroutineScope, state: InputState) {
        scope.launch {
            state.panel.collect {
                preedit.update(it)
                preedit.root.visibility = if (preedit.visible) VISIBLE else INVISIBLE
            }
        }
    }

    private var policy: LayoutPolicy? = null
    private var placement: WindowPlacement? = null
    var navigationInset = 0
        set(value) {
            if (field == value) return
            field = value
            placement = null
            requestLayout()
        }

    @Keep
    private val sizeListener = ManagedPreferenceProvider.OnChangeListener { key ->
        if (key in sizeKeys) invalidatePolicy()
    }

    private fun invalidatePolicy() {
        policy = null
        placement = null
        requestLayout()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        keyboard.registerOnChangeListener(sizeListener)
        prefs.advanced.registerOnChangeListener(sizeListener)
    }

    override fun onDetachedFromWindow() {
        keyboard.unregisterOnChangeListener(sizeListener)
        prefs.advanced.unregisterOnChangeListener(sizeListener)
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        invalidatePolicy()
    }

    @Suppress("DEPRECATION")
    private fun dockedPolicy(): DockedLayout = with(keyboard) {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val base = when (heightBase.getValue()) {
            KeyboardHeightPercentBase.DisplayMetrics -> resources.displayMetrics.heightPixels
            KeyboardHeightPercentBase.RealSize -> {
                val screen = display ?: context.windowManager.defaultDisplay
                Point().also { screen.getRealSize(it) }.y
            }
        }
        val percent = if (landscape) keyboardHeightPercentLandscape else keyboardHeightPercent
        val side = if (landscape) keyboardSidePaddingLandscape else keyboardSidePadding
        val bottom = if (landscape) keyboardBottomPaddingLandscape else keyboardBottomPadding
        DockedLayout(
            barHeight = dp(KawaiiBarComponent.HEIGHT),
            contentHeight = base * percent.getValue() / 100,
            sidePadding = dp(side.getValue()),
            bottomPadding = dp(bottom.getValue())
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        if (placement == null || width != measuredWidth || height != measuredHeight) {
            val layout = policy ?: dockedPolicy().also { policy = it }
            placement = layout.place(width, height, navigationInset).also { p ->
                decoration.setPadding(p.sidePadding, 0, p.sidePadding, 0)
                decoration.layoutParams.height = p.barHeight
                group.forceLayout()
                (content.layoutParams as FrameLayout.LayoutParams).apply {
                    this.height = p.contentHeight
                    setMargins(p.sidePadding, p.barHeight, p.sidePadding, 0)
                }
                preedit.root.setPadding(p.sidePadding, 0, p.sidePadding, 0)
            }
        }
        val p = checkNotNull(placement)
        setMeasuredDimension(width, height)
        group.measure(exact(p.width), exact(p.height))
        preedit.root.measure(exact(p.width), MeasureSpec.makeMeasureSpec(p.top, MeasureSpec.AT_MOST))
        popups.measure(exact(width), exact(height))
    }

    private fun exact(size: Int) = MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY)

    private val origin = IntArray(2)
    private val touchBounds = Rect()
    private var reservedTop = 0

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val p = checkNotNull(placement)
        group.layout(p.left, p.top, p.left + p.width, p.top + p.height)
        preedit.root.layout(p.left, p.top - preedit.root.measuredHeight, p.left + p.width, p.top)
        popups.layout(0, 0, width, height)
        // Publish only applied bounds. A pending preference change must not move input ahead of drawing.
        getLocationInWindow(origin)
        reservedTop = origin[1] + p.reservedTop
        touchBounds.set(group.left, group.top, group.right, group.bottom)
        touchBounds.offset(origin[0], origin[1])
    }

    fun computeInsets(out: InputMethodService.Insets) {
        val top = if (touchBounds.isEmpty) rootView.height else reservedTop
        out.contentTopInsets = top
        out.visibleTopInsets = top
        out.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
        out.touchableRegion.set(touchBounds)
    }
}
