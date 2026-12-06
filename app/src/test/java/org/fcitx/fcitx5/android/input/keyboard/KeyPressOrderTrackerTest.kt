/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyPressOrderTrackerTest {

    /**
     * Pure-Kotlin model mirroring the press/gesture lifecycle in [CustomGestureView]
     * wired to [KeyPressOrderTracker], so every rollover edge case can be verified on JVM.
     */
    private class FakeKey(
        val label: String,
        val hasPressBehavior: Boolean = true,
        val doubleTapEnabled: Boolean = false,
        private val onCommit: (String) -> Unit,
        private val onDoubleTap: (() -> Unit)? = null,
        private val onDismissPopup: (String) -> Unit = {}
    ) {
        var isPressed = false
        var pressCommitted = false
        var touchMovedOutside = false
        var longPressFired = false
        var repeatStarted = false
        var swipeRepeatTriggered = false
        var gestureConsumed = false
        var longPressTimerActive = false
        var repeatTimerActive = false
        private var maybeDoubleTap = false

        fun commitPendingPress(): Boolean {
            if (!isPressed || pressCommitted || touchMovedOutside ||
                longPressFired || repeatStarted || swipeRepeatTriggered || gestureConsumed
            ) {
                return false
            }
            pressCommitted = true
            isPressed = false
            longPressTimerActive = false
            repeatTimerActive = false
            triggerClick(fromRollover = true)
            onDismissPopup(label)
            return true
        }

        private fun triggerClick(fromRollover: Boolean = false) {
            if (doubleTapEnabled) {
                if (maybeDoubleTap) {
                    maybeDoubleTap = false
                    onDoubleTap?.invoke()
                } else {
                    maybeDoubleTap = !fromRollover
                    onCommit(label)
                }
            } else {
                onCommit(label)
            }
        }

        fun down(tracker: KeyPressOrderTracker<FakeKey>) {
            resetTouchState()
            tracker.onKeyDown(this, hasPressBehavior)
            isPressed = true
            longPressTimerActive = true
            repeatTimerActive = true
        }

        fun moveOutside(tracker: KeyPressOrderTracker<FakeKey>) {
            if (pressCommitted) return
            touchMovedOutside = true
            longPressTimerActive = false
            repeatTimerActive = false
            tracker.onKeyCancelled(this)
        }

        fun fireLongPress(tracker: KeyPressOrderTracker<FakeKey>) {
            if (!longPressTimerActive || pressCommitted) return
            longPressTimerActive = false
            longPressFired = true
            tracker.onKeyCancelled(this)
        }

        fun startRepeat(tracker: KeyPressOrderTracker<FakeKey>) {
            if (!repeatTimerActive || pressCommitted) return
            repeatStarted = true
            tracker.onKeyCancelled(this)
        }

        fun triggerSwipeRepeat(tracker: KeyPressOrderTracker<FakeKey>) {
            if (pressCommitted) return
            swipeRepeatTriggered = true
            longPressTimerActive = false
            repeatTimerActive = false
            tracker.onKeyCancelled(this)
        }

        fun crossSwipeSymbolThreshold(tracker: KeyPressOrderTracker<FakeKey>) {
            if (pressCommitted) return
            tracker.onKeyCancelled(this)
        }

        fun up(tracker: KeyPressOrderTracker<FakeKey>, onSwipeSymbol: (() -> Unit)? = null) {
            isPressed = false
            if (pressCommitted) {
                resetTouchState()
                return
            }
            tracker.onKeyCancelled(this)
            if (onSwipeSymbol != null) {
                onSwipeSymbol()
                gestureConsumed = true
            }
            val shouldClick = !(touchMovedOutside || longPressFired || repeatStarted ||
                swipeRepeatTriggered || gestureConsumed)
            resetTouchState()
            if (shouldClick && hasPressBehavior) {
                triggerClick()
            }
        }

        private fun resetTouchState() {
            pressCommitted = false
            touchMovedOutside = false
            longPressFired = false
            repeatStarted = false
            swipeRepeatTriggered = false
            gestureConsumed = false
            longPressTimerActive = false
            repeatTimerActive = false
        }
    }

    private fun createHarness(): Pair<MutableList<String>, KeyPressOrderTracker<FakeKey>> {
        val committed = mutableListOf<String>()
        val tracker = KeyPressOrderTracker<FakeKey> { key ->
            key.commitPendingPress()
        }
        return committed to tracker
    }

    @Test
    fun singleTapCommitsOnRelease() {
        val (committed, tracker) = createHarness()
        val w = FakeKey("w", onCommit = committed::add)

        w.down(tracker)
        assertEquals(emptyList<String>(), committed)
        assertSame(w, tracker.pendingKey)

        w.up(tracker)
        assertEquals(listOf("w"), committed)
        assertNull(tracker.pendingKey)
    }

    @Test
    fun twoKeyRolloverCommitsInPressOrderWhenSecondReleasesFirst() {
        val (committed, tracker) = createHarness()
        val dismissed = mutableListOf<String>()
        val w = FakeKey("w", onCommit = committed::add, onDismissPopup = dismissed::add)
        val o = FakeKey("o", onCommit = committed::add, onDismissPopup = dismissed::add)

        w.down(tracker)
        o.down(tracker)

        // w is committed immediately on o's ACTION_DOWN, its timers cancelled and popup dismissed
        assertEquals(listOf("w"), committed)
        assertEquals(listOf("w"), dismissed)
        assertTrue(w.pressCommitted)
        assertFalse(w.longPressTimerActive)
        assertFalse(w.repeatTimerActive)
        assertSame(o, tracker.pendingKey)

        // o releases before w
        o.up(tracker)
        assertEquals(listOf("w", "o"), committed)
        assertNull(tracker.pendingKey)

        // w finally releases: must NOT double-commit
        w.up(tracker)
        assertEquals(listOf("w", "o"), committed)
    }

    @Test
    fun threeKeyRolloverPreservesExactPressOrder() {
        val (committed, tracker) = createHarness()
        val z = FakeKey("z", onCommit = committed::add)
        val h = FakeKey("h", onCommit = committed::add)
        val o = FakeKey("o", onCommit = committed::add)

        z.down(tracker)
        h.down(tracker)
        o.down(tracker)
        o.up(tracker)
        h.up(tracker)
        z.up(tracker)

        assertEquals(listOf("z", "h", "o"), committed)
        assertNull(tracker.pendingKey)
    }

    @Test
    fun backspaceThenLetterRolloverDeletesBeforeTypingLetter() {
        val (committed, tracker) = createHarness()
        val bs = FakeKey("BS", onCommit = committed::add)
        val a = FakeKey("a", onCommit = committed::add)

        bs.down(tracker)
        a.down(tracker)
        a.up(tracker)
        bs.up(tracker)

        assertEquals(listOf("BS", "a"), committed)
    }

    @Test
    fun movedOutsideKeyIsNotCommittedWhenNextKeyPressed() {
        val (committed, tracker) = createHarness()
        val w = FakeKey("w", onCommit = committed::add)
        val o = FakeKey("o", onCommit = committed::add)

        w.down(tracker)
        w.moveOutside(tracker)
        assertNull(tracker.pendingKey)

        o.down(tracker)
        o.up(tracker)
        w.up(tracker)

        assertEquals(listOf("o"), committed)
    }

    @Test
    fun longPressedKeyIsNotCommittedAsPlainPressOnSecondKeyDown() {
        val (committed, tracker) = createHarness()
        val a = FakeKey("a", onCommit = committed::add)
        val b = FakeKey("b", onCommit = committed::add)

        a.down(tracker)
        a.fireLongPress(tracker)
        assertNull(tracker.pendingKey)

        b.down(tracker)
        b.up(tracker)
        a.up(tracker)

        assertEquals(listOf("b"), committed)
    }

    @Test
    fun repeatingBackspaceDoesNotLeaveStalePendingPress() {
        val (committed, tracker) = createHarness()
        val bs = FakeKey("BS", onCommit = committed::add)
        val a = FakeKey("a", onCommit = committed::add)

        bs.down(tracker)
        bs.startRepeat(tracker)
        assertNull(tracker.pendingKey)
        bs.up(tracker)

        a.down(tracker)
        a.up(tracker)

        assertEquals(listOf("a"), committed)
    }

    @Test
    fun swipeRepeatKeyDoesNotCommitOnNextKeyDown() {
        val (committed, tracker) = createHarness()
        val space = FakeKey("SPACE", onCommit = committed::add)
        val h = FakeKey("h", onCommit = committed::add)

        space.down(tracker)
        space.triggerSwipeRepeat(tracker)
        assertNull(tracker.pendingKey)

        h.down(tracker)
        h.up(tracker)
        space.up(tracker)

        assertEquals(listOf("h"), committed)
    }

    @Test
    fun swipeSymbolKeyDoesNotDoubleEmitLetterAndSymbol() {
        val (committed, tracker) = createHarness()
        val q = FakeKey("q", onCommit = committed::add)
        val w = FakeKey("w", onCommit = committed::add)

        q.down(tracker)
        q.crossSwipeSymbolThreshold(tracker)
        assertNull(tracker.pendingKey)

        w.down(tracker)
        q.up(tracker, onSwipeSymbol = { committed.add("1") })
        w.up(tracker)

        assertEquals(listOf("1", "w"), committed)
    }

    @Test
    fun capsRolloverAndDoubleTapBehaveCorrectly() {
        val (committed, tracker) = createHarness()
        val caps = FakeKey(
            label = "CAPS_ONCE",
            doubleTapEnabled = true,
            onCommit = committed::add,
            onDoubleTap = { committed.add("CAPS_LOCK") }
        )
        val a = FakeKey("a", onCommit = committed::add)

        // Chord Caps + a -> CAPS_ONCE then a (and does NOT arm double-tap for next tap)
        caps.down(tracker)
        a.down(tracker)
        a.up(tracker)
        caps.up(tracker)
        assertEquals(listOf("CAPS_ONCE", "a"), committed)

        // Subsequent single Caps tap should be CAPS_ONCE, not CAPS_LOCK
        caps.down(tracker)
        caps.up(tracker)
        assertEquals(listOf("CAPS_ONCE", "a", "CAPS_ONCE"), committed)

        // Immediate second Caps tap -> CAPS_LOCK
        caps.down(tracker)
        caps.up(tracker)
        assertEquals(listOf("CAPS_ONCE", "a", "CAPS_ONCE", "CAPS_LOCK"), committed)
    }

    @Test
    fun nonPressKeyStillFlushesPreviousPendingKey() {
        val (committed, tracker) = createHarness()
        val a = FakeKey("a", onCommit = committed::add)
        val nonPress = FakeKey("NOP", hasPressBehavior = false, onCommit = committed::add)

        a.down(tracker)
        nonPress.down(tracker)

        assertEquals(listOf("a"), committed)
        assertNull(tracker.pendingKey)
    }

    @Test
    fun resetDuringCommitPreventsStalePendingKey() {
        val committed = mutableListOf<String>()
        lateinit var tracker: KeyPressOrderTracker<FakeKey>
        tracker = KeyPressOrderTracker { key ->
            if (key.commitPendingPress()) {
                // Simulate synchronous keyboard detach/reset during layout switch
                tracker.reset()
            }
        }
        val switchKey = FakeKey("SWITCH", onCommit = committed::add)
        val q = FakeKey("q", onCommit = committed::add)

        switchKey.down(tracker)
        q.down(tracker)

        assertEquals(listOf("SWITCH"), committed)
        assertNull(tracker.pendingKey)
    }

    @Test
    fun repeatedDownOnSameKeyDoesNotSelfCommit() {
        val (committed, tracker) = createHarness()
        val space = FakeKey("SPACE", onCommit = committed::add)

        space.down(tracker)
        space.down(tracker)
        assertEquals(emptyList<String>(), committed)
        assertSame(space, tracker.pendingKey)

        space.up(tracker)
        assertEquals(listOf("SPACE"), committed)
    }
}
