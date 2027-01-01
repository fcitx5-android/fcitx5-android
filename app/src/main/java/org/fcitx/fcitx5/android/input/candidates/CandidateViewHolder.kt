/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2024-2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android.input.candidates

import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.daemon.launchOnReady
import org.fcitx.fcitx5.android.input.InputView
import org.fcitx.fcitx5.android.input.candidates.CandidateController.Expansion
import org.fcitx.fcitx5.android.input.candidates.CandidateController.Snapshot

class CandidateViewHolder(val ui: CandidateItemUi) : RecyclerView.ViewHolder(ui.root) {
    private var candidate = CandidateWord.Empty
    private var index = -1
    private var snapshot: Snapshot? = null
    private var expansion: Expansion? = null

    fun bindActions(controller: CandidateController, fcitx: FcitxConnection, inputView: InputView) {
        itemView.setOnClickListener {
            val list = snapshot ?: return@setOnClickListener
            val page = expansion
            val idx = index
            fcitx.launchOnReady { if (controller.isCurrent(list, page)) it.select(idx) }
        }
        itemView.setOnLongClickListener {
            val list = snapshot ?: return@setOnLongClickListener false
            val page = expansion
            if (!controller.isCurrent(list, page)) return@setOnLongClickListener false
            inputView.showCandidateActionMenu(index, candidate.text, ui.root) {
                controller.isCurrent(list, page)
            }
            true
        }
    }

    fun update(idx: Int, word: CandidateWord, list: Snapshot, page: Expansion? = null) {
        if (snapshot !== list || expansion !== page || index != idx) ui.root.cancelGestures()
        index = idx
        snapshot = list
        expansion = page
        if (candidate != word) {
            candidate = word
            ui.updateCandidate(word)
        }
    }

    fun clear() {
        ui.root.cancelGestures()
        snapshot = null
        expansion = null
    }
}
