/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.horizontal

import android.content.res.Configuration
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import android.view.ViewGroup
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import com.google.android.flexbox.FlexboxLayoutManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.AppPrefs
import org.fcitx.fcitx5.android.input.candidates.CandidateController
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder
import org.fcitx.fcitx5.android.input.candidates.expanded.decoration.FlexboxVerticalDecoration
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateMode.AlwaysFillWidth
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateMode.AutoFillWidth
import org.fcitx.fcitx5.android.input.candidates.horizontal.HorizontalCandidateMode.NeverFillWidth
import org.fcitx.fcitx5.android.input.dependency.UniqueViewComponent
import org.fcitx.fcitx5.android.input.dependency.context
import org.fcitx.fcitx5.android.input.dependency.fcitx
import org.fcitx.fcitx5.android.input.dependency.inputView
import org.fcitx.fcitx5.android.input.dependency.theme
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp
import kotlin.math.max

class HorizontalCandidateComponent :
    UniqueViewComponent<HorizontalCandidateComponent, RecyclerView>() {

    private val context by manager.context()
    private val fcitx by manager.fcitx()
    private val theme by manager.theme()
    private val inputView by manager.inputView()
    private val controller: CandidateController by manager.must()

    private val fillStyle by AppPrefs.getInstance().keyboard.horizontalCandidateStyle
    private val maxSpanCountPref by lazy {
        AppPrefs.getInstance().keyboard.run {
            if (context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT)
                expandedCandidateGridSpanCount
            else
                expandedCandidateGridSpanCountLandscape
        }
    }

    private var layoutMinWidth = 0
    private var layoutFlexGrow = 1f

    private val stripAdapter by lazy {
        object : HorizontalCandidateViewAdapter(theme) {
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidateViewHolder =
                super.onCreateViewHolder(parent, viewType).apply {
                    bindActions(controller, fcitx, inputView)
                }

            override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
                super.onBindViewHolder(holder, position)
                holder.itemView.updateLayoutParams<FlexboxLayoutManager.LayoutParams> {
                    minWidth = layoutMinWidth
                    flexGrow = layoutFlexGrow
                }
            }
        }
    }

    private val stripLayout by lazy {
        object : FlexboxLayoutManager(context) {
            private var laidOut: CandidateController.Snapshot? = null

            override fun canScrollVertically() = false
            override fun canScrollHorizontally() = false

            override fun onLayoutChildren(recycler: RecyclerView.Recycler, state: RecyclerView.State) {
                if (!state.isPreLayout) laidOut = stripAdapter.snapshot
                super.onLayoutChildren(recycler, state)
            }

            override fun onLayoutCompleted(state: RecyclerView.State) {
                super.onLayoutCompleted(state)
                val snapshot = laidOut ?: return
                if (snapshot !== stripAdapter.snapshot) return
                // Auto-fill stretches a short list only if it didn't fit at its natural width.
                if (fillStyle == AutoFillWidth && layoutFlexGrow == 0f &&
                    childCount in 1 until snapshot.data.candidates.size
                ) {
                    // Updating the children triggers another onLayoutCompleted. Set the guard
                    // first so the second pass doesn't request yet another layout.
                    layoutFlexGrow = 1f
                    for (i in 0 until childCount) {
                        getChildAt(i)!!.updateLayoutParams<LayoutParams> { flexGrow = 1f }
                    }
                }
                controller.measure(snapshot, childCount)
            }
        }
    }

    private val dividerDrawable by lazy {
        ShapeDrawable(RectShape()).apply {
            val intrinsicSize = max(1, context.dp(1))
            intrinsicWidth = intrinsicSize
            intrinsicHeight = intrinsicSize
            paint.color = theme.dividerColor
        }
    }

    override val view by lazy {
        object : RecyclerView(context) {
            override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                super.onSizeChanged(w, h, oldw, oldh)
                if (w != oldw && fillStyle == AutoFillWidth) {
                    stripAdapter.snapshot?.let { display(it, w) }
                }
            }
        }.apply {
            id = R.id.candidate_view
            itemAnimator = null
            adapter = stripAdapter
            layoutManager = stripLayout
            addItemDecoration(FlexboxVerticalDecoration(dividerDrawable))
        }
    }

    fun bind(scope: CoroutineScope) {
        scope.launch {
            controller.candidates.collect { display(it, view.width) }
        }
    }

    private fun display(snapshot: CandidateController.Snapshot, width: Int) {
        val spanCount = maxSpanCountPref.getValue()
        layoutMinWidth = if (fillStyle == AutoFillWidth) {
            (width / spanCount - dividerDrawable.intrinsicWidth).coerceAtLeast(0)
        } else 0
        layoutFlexGrow = when (fillStyle) {
            NeverFillWidth -> 0f
            AutoFillWidth -> if (snapshot.data.candidates.size < spanCount) 0f else 1f
            AlwaysFillWidth -> 1f
        }
        stripAdapter.updateCandidates(snapshot)
    }
}
