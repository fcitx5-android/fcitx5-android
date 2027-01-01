/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.wm.WindowId
import org.mechdancer.dependency.UniqueComponent

class KeyboardLayoutManager : UniqueComponent<KeyboardLayoutManager>() {
    private var lastSymbolLayout by AppPrefs.getInstance().internal.lastSymbolLayout
    private val number = MutableStateFlow(false)
    val isNumber = number.asStateFlow()

    internal var onReset: (() -> Unit)? = null

    fun startInput(info: EditorInfo, reset: Boolean) {
        number.value = when (info.inputType and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE -> true
            else -> false
        }
        if (reset) resetModifiers()
    }

    fun resetModifiers() = onReset?.invoke()

    fun select(request: String): WindowId {
        val layout = request.ifEmpty { lastSymbolLayout }
        if (layout != TextKeyboard.Name && layout != NumberKeyboard.Name) {
            lastSymbolLayout = WindowId.Picker.Symbol.name
            return WindowId.Picker.Symbol
        }
        if (layout == NumberKeyboard.Name) lastSymbolLayout = layout
        number.value = layout == NumberKeyboard.Name
        return WindowId.Keyboard
    }
}
