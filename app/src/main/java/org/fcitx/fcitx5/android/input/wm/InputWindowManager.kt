/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.wm

import android.inputmethodservice.InputMethodService
import androidx.lifecycle.lifecycleScope
import androidx.transition.TransitionManager
import androidx.transition.TransitionSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.InputState
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.bar.ui.TitleUi
import org.fcitx.fcitx5.android.input.dependency.UniqueViewComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.inputMethodService
import org.fcitx.fcitx5.android.input.dependency.inputView
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.popup.PopupComponent
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.manager.must
import org.mechdancer.dependency.minusAssign
import org.mechdancer.dependency.plusAssign
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent

class InputWindowManager(
    private val scope: DynamicScope,
    private val factory: (WindowId) -> InputWindow
) : UniqueViewComponent<InputWindowManager, WindowHost>() {
    private val state: InputState by manager.must()
    private val context by manager.context()
    private val theme by manager.theme()
    private val service by manager.inputMethodService()
    private val inputView by manager.inputView()
    private val bar: KawaiiBarComponent by manager.must()
    private val popup: PopupComponent by manager.must()
    private val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation

    override val view by lazy { WindowHost(context, theme, popup.root) }

    fun bind(scope: CoroutineScope) = view.bind(scope, state)

    fun computeInsets(out: InputMethodService.Insets) = view.computeInsets(out)

    private val title by lazy {
        TitleUi(context, theme).apply {
            setReturnButtonOnClickListener { show(WindowId.Keyboard) }
        }
    }

    private class Entry(val id: WindowId, val window: InputWindow, val content: WindowContent)

    private val retained = mutableMapOf<WindowId, Entry>()
    private var mounted: Entry? = null
    private var visibleScope: CoroutineScope? = null
    private val _destination = MutableStateFlow<WindowId>(WindowId.Keyboard)
    val destination = _destination.asStateFlow()
    private val selected get() = destination.value
    private var visible = false
    private var updating = false
    private var destroyed = false

    fun show(id: WindowId) {
        _destination.value = id
        update()
    }

    // Defer hierarchy changes until touch dispatch finishes, but never outlive the source window.
    fun navigateAfterGesture(destination: () -> WindowId) {
        visibleScope?.launch(Dispatchers.Main) { show(destination()) }
    }

    fun setVisible(value: Boolean) {
        visible = value
        update()
    }

    fun destroy() {
        destroyed = true
        update()
    }

    // onShow may immediately navigate again, e.g. a replayed empty candidate list.
    private fun update() {
        if (updating) return
        updating = true
        try {
            while (true) {
                val old = mounted
                if (visibleScope != null && (!visible || destroyed || old?.id != selected)) {
                    hide(checkNotNull(old))
                    continue
                }
                if (destroyed) {
                    if (old != null) unmount(old)
                    retained.values.forEach { release(it.window) }
                    retained.clear()
                    return
                }
                if (old != null && old.id != selected) {
                    if (visible) {
                        val next = obtain(selected)
                        prepareAnimation(old, next)
                        val keepBar = old.content.decoration === Decoration.InputBar &&
                                next.content.decoration === Decoration.InputBar
                        unmount(old, keepBar)
                        mount(next)
                    } else {
                        unmount(old)
                    }
                } else if (visible && old == null) {
                    mount(obtain(selected))
                } else if (visible && visibleScope == null) {
                    start(checkNotNull(old), resuming = true)
                } else return
            }
        } finally {
            updating = false
        }
    }

    private fun obtain(id: WindowId): Entry = retained[id] ?: run {
        val window = factory(id)
        scope += window
        val entry = Entry(id, window, window.createContent())
        if (window.retention == Retention.Retained) retained[id] = entry
        entry
    }

    private fun mount(entry: Entry) {
        val decoration = when (val d = entry.content.decoration) {
            Decoration.InputBar -> bar.view
            is Decoration.Custom -> d.view
            is Decoration.TitleBar -> title.apply {
                setTitle(d.title)
                d.actions?.let { addExtension(it) }
            }.root
        }
        if (decoration.parent !== view.decoration) {
            view.decoration.apply { add(decoration, lParams(matchParent, matchParent)) }
        }
        view.content.apply { add(entry.content.body, lParams(matchParent, matchParent)) }
        mounted = entry
        start(entry, resuming = false)
    }

    private fun start(entry: Entry, resuming: Boolean) {
        val parent = service.lifecycleScope.coroutineContext
        val work = CoroutineScope(parent + SupervisorJob(parent[Job]))
        visibleScope = work
        entry.window.onShow(work, resuming)
    }

    private fun hide(entry: Entry) {
        view.cancelPendingInputEvents()
        popup.dismissAll()
        inputView.dismissCandidateActionMenu()
        visibleScope?.cancel()
        visibleScope = null
        entry.window.onHide()
    }

    private fun unmount(entry: Entry, keepBar: Boolean = false) {
        view.content.removeView(entry.content.body)
        if (!keepBar) view.decoration.removeAllViews()
        if (entry.content.decoration is Decoration.TitleBar) title.removeExtension()
        mounted = null
        if (entry.window.retention == Retention.Transient) release(entry.window)
    }

    private fun release(window: InputWindow) {
        window.onDestroy()
        scope -= window
    }

    private fun prepareAnimation(old: Entry, next: Entry) {
        if (disableAnimation) return
        val exit = old.window.exitAnimation(next.window)
        val enter = next.window.enterAnimation(old.window)
        if (exit == null && enter == null) return
        TransitionManager.beginDelayedTransition(view.content, TransitionSet().apply {
            enter?.let { addTransition(it.addTarget(next.content.body)) }
            exit?.let { addTransition(it.addTarget(old.content.body)) }
            duration = 100
        })
    }
}
