/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

/**
 * Tracks the most recently pressed key so overlapping presses (rollover) are
 * committed in press order rather than release order.
 *
 * When a new key is pressed while a previous key is still pending, the previous
 * key is committed immediately before the new key becomes pending. Only the
 * latest pressed key remains eligible for long-press / popup / swipe / repeat.
 */
internal class KeyPressOrderTracker<K : Any>(
    private val onCommitPending: (K) -> Unit
) {
    var pendingKey: K? = null
        private set

    private var generation = 0

    fun onKeyDown(key: K, hasPressBehavior: Boolean) {
        val prev = pendingKey
        val startGeneration = generation
        if (prev != null && prev !== key) {
            pendingKey = null
            onCommitPending(prev)
            if (generation != startGeneration) {
                return
            }
        }
        pendingKey = if (hasPressBehavior) key else null
    }

    fun onKeyCancelled(key: K) {
        if (pendingKey === key) {
            pendingKey = null
        }
    }

    fun reset() {
        generation++
        pendingKey = null
    }
}
