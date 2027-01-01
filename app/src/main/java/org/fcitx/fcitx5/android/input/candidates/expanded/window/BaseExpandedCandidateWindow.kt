/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2025 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded.window

import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.View
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.core.CandidateAction
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.InputState
import org.fcitx.fcitx5.android.input.candidates.CandidateController
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidateTabActionsAdapter
import org.fcitx.fcitx5.android.input.candidates.expanded.CandidatesPagingSource
import org.fcitx.fcitx5.android.input.candidates.expanded.ExpandedCandidateLayout
import org.fcitx.fcitx5.android.input.candidates.expanded.PagingCandidateViewAdapter
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputView
import org.fcitx.fcitx5.android.input.dependency.theme
import org.fcitx.fcitx5.android.input.keyboard.CommonKeyActionListener
import org.fcitx.fcitx5.android.input.keyboard.KeyAction
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.wm.InputWindow
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.input.wm.WindowContent
import org.fcitx.fcitx5.android.input.wm.WindowId
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import splitties.views.recyclerview.verticalLayoutManager
import kotlin.math.max

abstract class BaseExpandedCandidateWindow : InputWindow() {

    protected val theme by manager.theme()
    protected val fcitx by manager.fcitx()
    protected val inputView by manager.inputView()
    private val commonKeyActionListener: CommonKeyActionListener by manager.must()
    private val controller: CandidateController by manager.must()
    private val windowManager: InputWindowManager by manager.must()
    private val state: InputState by manager.must()

    protected val disableAnimation by AppPrefs.getInstance().advanced.disableAnimation

    private lateinit var candidateLayout: ExpandedCandidateLayout

    protected val dividerDrawable by lazy {
        ShapeDrawable(RectShape()).apply {
            val intrinsicSize = max(1, context.dp(1))
            intrinsicWidth = intrinsicSize
            intrinsicHeight = intrinsicSize
            paint.color = theme.dividerColor
        }
    }

    abstract fun onCreateCandidateLayout(): ExpandedCandidateLayout

    final override fun createContent(): WindowContent {
        candidateLayout = onCreateCandidateLayout().apply {
            scrollableTabs.apply {
                adapter = tabsAdapter
                layoutManager = verticalLayoutManager()
            }
            pinnedTabs.apply {
                adapter = pinnedTabsAdapter
                layoutManager = verticalLayoutManager()
            }
        }
        return WindowContent(candidateLayout)
    }

    private val keyActionListener = KeyActionListener { it, source ->
        if (it is KeyAction.LayoutSwitchAction) {
            when (it.act) {
                ExpandedCandidateLayout.Keyboard.UpBtnLabel -> if (adapter.itemCount > 0) prevPage()
                ExpandedCandidateLayout.Keyboard.DownBtnLabel -> if (adapter.itemCount > 0) nextPage()
            }
        } else {
            commonKeyActionListener.listener.onKeyAction(it, source)
        }
    }

    abstract val adapter: PagingCandidateViewAdapter
    abstract val layoutManager: RecyclerView.LayoutManager

    private val tabsAdapter by lazy { tabAdapter(false) }
    private val pinnedTabsAdapter by lazy { tabAdapter(true) }

    private fun tabAdapter(pinned: Boolean) = object : CandidateTabActionsAdapter(theme, pinned) {
        override fun onTriggerTabAction(id: Int) {
            val snapshot = controller.candidates.value
            val panel = state.panel.value
            fcitx.launchOnReady {
                if (controller.isCurrent(snapshot) && panel === state.panel.value) {
                    it.triggerCandidateListTabAction(id)
                }
            }
        }
    }

    private fun updateTabs(newTabs: Array<CandidateAction>) {
        val tabs = newTabs.takeWhile { !it.isSeparator }
        val pinnedTabs = newTabs.drop(tabs.size + 1).filter { !it.isSeparator }
        if (tabs.isEmpty() && pinnedTabs.isEmpty()) {
            candidateLayout.tabsContainer.visibility = View.GONE
        } else {
            candidateLayout.tabsContainer.visibility = View.VISIBLE
        }
        tabsAdapter.updateTabs(tabs)
        pinnedTabsAdapter.updateTabs(pinnedTabs)
    }

    abstract fun prevPage()

    abstract fun nextPage()

    protected fun bindActions(holder: CandidateViewHolder) {
        holder.bindActions(controller, fcitx, inputView)
    }

    private var displayed: CandidateController.Expansion? = null
    private var preeditEmpty = true

    override fun onShow(scope: CoroutineScope, resuming: Boolean) {
        candidateLayout.embeddedKeyboard.keyActionListener = keyActionListener
        scope.launch {
            state.returnKey.collect { candidateLayout.embeddedKeyboard.onReturnDrawableUpdate(it) }
        }
        scope.launch { state.panel.collect { updateTabs(it.tabs) } }
        scope.launch {
            state.preeditEmpty.collect { empty ->
                // Prediction lists can open without a preedit. Collapse only when it clears.
                if (!preeditEmpty && empty) windowManager.show(WindowId.Keyboard)
                preeditEmpty = empty
            }
        }
        // A measurement may arrive inside RecyclerView layout. Navigate after that pass.
        scope.launch(Dispatchers.Main) {
            controller.expansion.collectLatest { expansion ->
                if (expansion != null && !expansion.hasMore) {
                    windowManager.show(WindowId.Keyboard)
                    return@collectLatest
                }
                if (displayed !== expansion) {
                    displayed = expansion
                    candidateLayout.resetPosition()
                    if (adapter.itemCount > 0) adapter.submitData(PagingData.empty())
                }
                if (expansion == null) return@collectLatest

                // On resume the same adapter can be scrolled beyond the first page.
                val config = PagingConfig(
                    pageSize = 48,
                    initialLoadSize = max(48 * 3, adapter.itemCount),
                    enablePlaceholders = false
                )
                Pager(config) {
                    CandidatesPagingSource(controller, expansion) { start, size ->
                        fcitx.runOnReady { getCandidates(start, size) }
                    }
                }.flow.collectLatest { adapter.submitData(it) }
            }
        }
    }

    override fun onHide() {
        candidateLayout.embeddedKeyboard.keyActionListener = null
    }

}