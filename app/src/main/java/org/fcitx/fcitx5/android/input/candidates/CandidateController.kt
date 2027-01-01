/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.fcitx.fcitx5.android.core.FcitxEvent.CandidateListEvent
import org.mechdancer.dependency.UniqueComponent

class CandidateController : UniqueComponent<CandidateController>() {
    class Snapshot(val generation: Long, val data: CandidateListEvent.Data)

    // Identity also distinguishes a resize from five visible items to four and back to five.
    class Expansion(val snapshot: Snapshot, val offset: Int) {
        val hasMore = offset in 1..snapshot.data.candidates.size &&
            (snapshot.data.total < 0 || offset < snapshot.data.total)
    }

    private val current = MutableStateFlow(Snapshot(0, CandidateListEvent.Data()))
    val candidates = current.asStateFlow()

    // Null means the new strip hasn't been measured yet, not that it has no overflow.
    private val measured = MutableStateFlow<Expansion?>(Expansion(current.value, 0))
    val expansion = measured.asStateFlow()

    private val overflow = MutableStateFlow(false)
    val hasMore = overflow.asStateFlow()

    fun update(data: CandidateListEvent.Data) {
        val snapshot = Snapshot(current.value.generation + 1, data)
        overflow.value = false
        // FlexboxLayoutManager can skip onLayoutCompleted for an empty list, so publish zero now.
        measured.value = if (data.candidates.isEmpty()) Expansion(snapshot, 0) else null
        current.value = snapshot
    }

    fun measure(snapshot: Snapshot, count: Int) {
        if (snapshot !== current.value || measured.value?.offset == count) return
        val result = Expansion(snapshot, count)
        measured.value = result
        overflow.value = result.hasMore
    }

    fun isCurrent(snapshot: Snapshot, expansion: Expansion? = null) =
        snapshot === current.value && (expansion == null || expansion === measured.value)
}
