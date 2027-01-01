/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input

import android.view.inputmethod.EditorInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.core.CapabilityFlags
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.data.punctuation.PunctuationManager
import org.mechdancer.dependency.UniqueComponent
import splitties.bitflags.hasFlag

/** Main-thread state for one input view. Consumers can join after an event was delivered. */
class InputState(
    private val fcitx: FcitxConnection,
    private val scope: CoroutineScope
) : UniqueComponent<InputState>() {
    // Equal attributes on a restart still start a new inline suggestion session.
    class Editor(val imeOptions: Int, val flags: CapabilityFlags)
    data class Selection(val start: Int, val end: Int)

    private val _editor = MutableStateFlow<Editor?>(null)
    val editor = _editor.asStateFlow()
    private val _selection = MutableStateFlow(Selection(0, 0))
    val selection = _selection.asStateFlow()
    private val _ime = MutableStateFlow(fcitx.runImmediately { inputMethodEntryCached })
    val ime = _ime.asStateFlow()
    private val _panel = MutableStateFlow(FcitxEvent.InputPanelEvent.Data())
    val panel = _panel.asStateFlow()
    private var clientPreedit = FormattedText.Empty
    private val _preeditEmpty = MutableStateFlow(true)
    val preeditEmpty = _preeditEmpty.asStateFlow()
    private val _status = MutableStateFlow(emptyArray<Action>())
    val status = _status.asStateFlow()
    private val _punctuation = MutableStateFlow(emptyMap<String, String>())
    val punctuation = _punctuation.asStateFlow()
    private var punctuationJob: Job? = null
    private var editorAction = R.drawable.ic_baseline_keyboard_return_24
    private val _returnKey = MutableStateFlow(editorAction)
    val returnKey = _returnKey.asStateFlow()

    fun startInput(info: EditorInfo, flags: CapabilityFlags) {
        editorAction = when {
            info.imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_ENTER_ACTION) -> R.drawable.ic_baseline_keyboard_return_24
            !info.actionLabel.isNullOrEmpty() && info.actionId != EditorInfo.IME_ACTION_UNSPECIFIED -> R.drawable.ic_baseline_check_24
            else -> when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_GO -> R.drawable.ic_baseline_arrow_forward_24
                EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_baseline_search_24
                EditorInfo.IME_ACTION_SEND -> R.drawable.ic_baseline_send_24
                EditorInfo.IME_ACTION_NEXT -> R.drawable.ic_baseline_keyboard_tab_24
                EditorInfo.IME_ACTION_DONE -> R.drawable.ic_baseline_done_24
                EditorInfo.IME_ACTION_PREVIOUS -> R.drawable.ic_baseline_keyboard_tab_reverse_24
                else -> R.drawable.ic_baseline_keyboard_return_24
            }
        }
        updatePreedit()
        _editor.value = Editor(info.imeOptions, flags)
    }

    fun updateSelection(start: Int, end: Int) {
        _selection.value = Selection(start, end)
    }

    fun updateIme(entry: InputMethodEntry) {
        _ime.value = entry
    }

    fun updatePanel(
        data: FcitxEvent.InputPanelEvent.Data = panel.value,
        client: FormattedText = clientPreedit
    ) {
        clientPreedit = client
        _panel.value = data
        updatePreedit()
    }

    private fun updatePreedit() {
        val empty = clientPreedit.isEmpty() && panel.value.preedit.isEmpty()
        _preeditEmpty.value = empty
        _returnKey.value = if (empty) editorAction else R.drawable.ic_baseline_keyboard_return_24
    }

    fun updateStatus(actions: Array<Action>, language: String) {
        _status.value = actions
        punctuationJob?.cancel()
        if (actions.none { it.name == "punctuation" && it.icon == "fcitx-punc-active" }) {
            _punctuation.value = emptyMap()
            return
        }
        punctuationJob = scope.launch {
            val entries = fcitx.runOnReady { PunctuationManager.load(this, language) }
            ensureActive()
            _punctuation.value = buildMap {
                // A key can have several mappings. The keyboard displays the first one in config order.
                for (entry in entries) putIfAbsent(entry.key, entry.mapping)
            }
        }
    }
}
