/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.view.Gravity
import androidx.transition.Slide
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.input.InputState
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.picker.PickerWindow
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.Retention
import org.fcitx.fcitx5.android.input.wm.WindowContent
import org.mechdancer.dependency.manager.must
import splitties.views.dsl.core.add
import splitties.views.dsl.core.frameLayout
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

class KeyboardWindow : InputWindow() {
    private val theme by manager.theme()
    private val layouts: KeyboardLayoutManager by manager.must()
    private val actions: CommonKeyActionListener by manager.must()
    private val popup: PopupComponent by manager.must()
    private val state: InputState by manager.must()
    private val container by lazy { context.frameLayout(R.id.keyboard_view) }
    private val text by lazy { TextKeyboard(context, theme) }
    private val number by lazy { NumberKeyboard(context, theme) }
    private var current: BaseKeyboard? = null

    override val retention = Retention.Retained

    override fun enterAnimation(lastWindow: InputWindow) =
        if (lastWindow is PickerWindow) null else Slide(Gravity.BOTTOM)

    override fun exitAnimation(nextWindow: InputWindow) =
        if (nextWindow is PickerWindow) null else super.exitAnimation(nextWindow)

    override fun createContent(): WindowContent {
        layouts.onReset = {
            current?.cancelPendingInputEvents()
            (current as? TextKeyboard)?.resetModifiers()
        }
        return WindowContent(container)
    }

    private fun selectKeyboard(numeric: Boolean) {
        val next = if (numeric) number else text
        if (current === next) return
        current?.let {
            it.cancelPendingInputEvents()
            popup.dismissAll()
            container.removeView(it)
        }
        next.keyActionListener = actions.listener
        next.popupActionListener = popup.listener
        if (next is TextKeyboard) next.resetModifiers()
        next.onReturnDrawableUpdate(state.returnKey.value)
        next.onInputMethodUpdate(state.ime.value)
        next.onPunctuationUpdate(state.punctuation.value)
        container.apply { add(next, lParams(matchParent, matchParent)) }
        current = next
    }

    override fun onShow(scope: CoroutineScope, resuming: Boolean) {
        if (!resuming) layouts.resetModifiers()
        scope.launch { layouts.isNumber.collect(::selectKeyboard) }
        scope.launch { state.returnKey.collect { current?.onReturnDrawableUpdate(it) } }
        scope.launch { state.ime.collect { current?.onInputMethodUpdate(it) } }
        scope.launch { state.punctuation.collect { current?.onPunctuationUpdate(it) } }
    }

    override fun onDestroy() {
        layouts.onReset = null
    }
}
