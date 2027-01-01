/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.candidates.expanded

import androidx.paging.PagingSource
import androidx.paging.PagingState
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.input.candidates.CandidateController
import org.fcitx.fcitx5.android.input.candidates.CandidateController.Expansion

class PagedCandidate(val expansion: Expansion, val index: Int, val word: CandidateWord)

class CandidatesPagingSource(
    private val controller: CandidateController,
    private val expansion: Expansion,
    private val fetch: suspend (offset: Int, limit: Int) -> Array<CandidateWord>
) : PagingSource<Int, PagedCandidate>() {

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, PagedCandidate> {
        if (invalid || controller.expansion.value !== expansion) return LoadResult.Invalid()
        val start = params.key ?: expansion.offset
        val words = fetch(start, params.loadSize)
        if (invalid || controller.expansion.value !== expansion) return LoadResult.Invalid()

        val end = start + words.size
        val total = expansion.snapshot.data.total
        val next = if (words.size == params.loadSize && (total < 0 || end < total)) end else null
        // Refresh starts immediately after the strip; the pager never drops pages.
        return LoadResult.Page(
            data = words.mapIndexed { i, word -> PagedCandidate(expansion, start + i, word) },
            prevKey = null,
            nextKey = next
        )
    }

    override fun getRefreshKey(state: PagingState<Int, PagedCandidate>) = null
}
