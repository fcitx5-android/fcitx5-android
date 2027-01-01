/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.wm

import android.view.Gravity
import android.view.View
import androidx.transition.Fade
import androidx.transition.Slide
import androidx.transition.Transition
import kotlinx.coroutines.CoroutineScope
import org.fcitx.fcitx5.android.input.dependency.context
import org.mechdancer.dependency.Dependent
import org.mechdancer.dependency.ScopeEvent
import org.mechdancer.dependency.manager.DependencyManager

sealed interface WindowId {
    data object Keyboard : WindowId
    data object Clipboard : WindowId
    data object TextEditing : WindowId
    data object StatusArea : WindowId
    data object EditorInfo : WindowId
    data object ExpandedCandidates : WindowId
    enum class Picker : WindowId { Symbol, Emoji, Emoticon }
}

enum class Retention { Retained, Transient }

sealed interface Decoration {
    data object InputBar : Decoration
    class TitleBar(val title: String, val actions: View? = null) : Decoration
    class Custom(val view: View) : Decoration
}

class WindowContent(val body: View, val decoration: Decoration = Decoration.InputBar)

abstract class InputWindow : Dependent {
    protected val manager = DependencyManager()
    protected val context by manager.context()

    final override fun handle(scopeEvent: ScopeEvent) = manager.handle(scopeEvent)

    // Several retained pickers share a class but must coexist in DynamicScope.
    final override fun equals(other: Any?) = this === other
    final override fun hashCode() = System.identityHashCode(this)

    /** Controls reuse after replacement. Temporarily hiding the IME keeps either kind of window mounted. */
    open val retention = Retention.Transient

    open fun enterAnimation(lastWindow: InputWindow): Transition? = Slide(Gravity.TOP)
    open fun exitAnimation(nextWindow: InputWindow): Transition? = Fade()

    /** Called once per instance, after registration in the dependency scope and before mounting. */
    abstract fun createContent(): WindowContent

    /** Called with a fresh [scope] after mounting, or with [resuming] true if the views stayed mounted. */
    open fun onShow(scope: CoroutineScope, resuming: Boolean) {}

    /** Called after cancelling the visible scope, while the body and decoration are still mounted. */
    open fun onHide() {}

    /** Called once before leaving the dependency scope, even if the window was already hidden. */
    open fun onDestroy() {}
}
