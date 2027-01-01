/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import android.annotation.SuppressLint
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import androidx.annotation.RequiresApi
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.candidates.CandidateController
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateStyle
import org.fcitx.fcitx5.android.input.candidates.expanded.window.FlexboxExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.candidates.expanded.window.GridExpandedCandidateWindow
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateComponent
import org.fcitx.fcitx5.android.input.clipboard.ClipboardWindow
import org.fcitx.fcitx5.android.input.editing.TextEditingWindow
import org.fcitx.fcitx5.android.input.editorinfo.EditorInfoWindow
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyboardLayoutManager
import org.fcitx.fcitx5.android.input.keyboard.KeyboardWindow
import org.fcitx.fcitx5.android.input.picker.emojiPicker
import org.fcitx.fcitx5.android.input.picker.emoticonPicker
import org.fcitx.fcitx5.android.input.picker.symbolPicker
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.fcitx.fcitx5.android.input.status.StatusAreaWindow
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.input.wm.WindowId
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.wrapToUniqueComponent
import org.mechdancer.dependency.plusAssign
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.core.add
import splitties.views.dsl.core.matchParent

@SuppressLint("ViewConstructor")
class InputView(
    service: FcitxInputMethodService,
    fcitx: FcitxConnection,
    theme: Theme
) : BaseInputView(service, fcitx, theme) {
    private val keyboardPrefs = AppPrefs.getInstance().keyboard
    private val scope = DynamicScope()
    private val work = service.lifecycleScope.coroutineContext.let {
        CoroutineScope(it + SupervisorJob(it[Job]))
    }
    private val state = InputState(fcitx, work)
    private val candidates = CandidateController()
    private val commonKeyActionListener = CommonKeyActionListener()
    private val keyboardLayouts = KeyboardLayoutManager()
    private val windowManager = InputWindowManager(scope, ::createWindow)
    private val bar = KawaiiBarComponent()
    private val horizontalCandidate = HorizontalCandidateComponent()

    private fun createWindow(id: WindowId): InputWindow = when (id) {
        WindowId.Keyboard -> KeyboardWindow()
        WindowId.Clipboard -> ClipboardWindow()
        WindowId.TextEditing -> TextEditingWindow()
        WindowId.StatusArea -> StatusAreaWindow()
        WindowId.EditorInfo -> EditorInfoWindow()
        WindowId.ExpandedCandidates -> when (keyboardPrefs.expandedCandidateStyle.getValue()) {
            ExpandedCandidateStyle.Grid -> GridExpandedCandidateWindow()
            ExpandedCandidateStyle.Flexbox -> FlexboxExpandedCandidateWindow()
        }
        WindowId.Picker.Symbol -> symbolPicker()
        WindowId.Picker.Emoji -> emojiPicker()
        WindowId.Picker.Emoticon -> emoticonPicker()
    }

    init {
        // Some devices disable pointer splitting by default. A finger resting on the padding
        // must not prevent another finger from pressing a key.
        isMotionEventSplittingEnabled = true
        scope += this@InputView.wrapToUniqueComponent()
        scope += service.wrapToUniqueComponent()
        scope += fcitx.wrapToUniqueComponent()
        scope += theme.wrapToUniqueComponent()
        scope += themedContext.wrapToUniqueComponent()
        scope += state
        scope += candidates
        scope += PopupComponent()
        scope += commonKeyActionListener
        scope += keyboardLayouts
        scope += windowManager
        scope += bar
        scope += horizontalCandidate

        horizontalCandidate.bind(work)
        bar.bind(work)
        windowManager.bind(work)
        add(windowManager.view, lParams(matchParent, matchParent) { centerInParent() })
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        windowManager.view.navigationInset = getNavBarBottomInset(insets)
        return insets
    }

    fun computeInsets(outInsets: InputMethodService.Insets) = windowManager.computeInsets(outInsets)

    fun startInput(info: EditorInfo, capFlags: CapabilityFlags, restarting: Boolean = false) {
        val reset = keyboardPrefs.focusChangeResetKeyboard.getValue() || !restarting
        keyboardLayouts.startInput(info, reset)
        val range = service.currentInputSelection
        state.updateSelection(range.start, range.end)
        state.startInput(info, capFlags)
        if (reset) windowManager.show(WindowId.Keyboard)
    }

    fun finishInput() {
        keyboardLayouts.resetModifiers()
        candidates.update(FcitxEvent.CandidateListEvent.Data())
    }

    fun setWindowsVisible(visible: Boolean) = windowManager.setVisible(visible)

    override fun onStartHandleFcitxEvent() {
        val ime = fcitx.runImmediately { inputMethodEntryCached }
        state.updatePanel(
            fcitx.runImmediately { inputPanelCached },
            fcitx.runImmediately { clientPreeditCached }
        )
        if (ime != state.ime.value) {
            keyboardLayouts.resetModifiers()
            state.updateIme(ime)
        }
        // A recreated input view needs the punctuation mapping even if the status area hasn't changed.
        state.updateStatus(fcitx.runImmediately { statusAreaActionsCached }, ime.languageCode)
        val list = fcitx.runImmediately { candidateListCached }
        if (list !== candidates.candidates.value.data) {
            candidates.update(list ?: FcitxEvent.CandidateListEvent.Data())
        }
    }

    override fun handleFcitxEvent(it: FcitxEvent<*>) {
        when (it) {
            is FcitxEvent.CandidateListEvent -> {
                dismissCandidateActionMenu()
                candidates.update(it.data)
            }
            is FcitxEvent.ClientPreeditEvent -> state.updatePanel(client = it.data)
            is FcitxEvent.InputPanelEvent -> state.updatePanel(it.data)
            is FcitxEvent.IMChangeEvent -> {
                keyboardLayouts.resetModifiers()
                state.updateIme(it.data)
            }
            is FcitxEvent.StatusAreaEvent -> state.updateStatus(it.data.actions, it.data.im.languageCode)
            else -> {}
        }
    }

    fun updateSelection(start: Int, end: Int) = state.updateSelection(start, end)

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse) = bar.handleInlineSuggestions(response)

    override fun onDetachedFromWindow() {
        windowManager.destroy()
        bar.destroy()
        work.cancel()
        // Clearing the dependency scope makes detachment final. Never reattach this InputView.
        scope.clear()
        super.onDetachedFromWindow()
    }
}
