/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates.expanded

import android.view.ViewGroup
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.candidates.CandidateItemUi
import org.fcitx.fcitx5.android.input.candidates.CandidateViewHolder

open class PagingCandidateViewAdapter(
    private val theme: Theme,
    private val bindActions: (CandidateViewHolder) -> Unit
) : PagingDataAdapter<PagedCandidate, CandidateViewHolder>(diffCallback) {

    companion object {
        private val diffCallback = object : DiffUtil.ItemCallback<PagedCandidate>() {
            // Identical words can have different selection indices after a list or strip-width change.
            override fun areItemsTheSame(oldItem: PagedCandidate, newItem: PagedCandidate) =
                oldItem.expansion === newItem.expansion && oldItem.index == newItem.index

            override fun areContentsTheSame(oldItem: PagedCandidate, newItem: PagedCandidate) =
                oldItem.word == newItem.word
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CandidateViewHolder =
        CandidateViewHolder(CandidateItemUi(parent.context, theme)).also(bindActions)

    override fun onBindViewHolder(holder: CandidateViewHolder, position: Int) {
        val row = getItem(position) ?: return holder.clear()
        holder.update(row.index, row.word, row.expansion.snapshot, row.expansion)
    }

    override fun onViewRecycled(holder: CandidateViewHolder) {
        holder.clear()
    }
}
