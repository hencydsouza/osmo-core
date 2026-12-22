package dev.osmo.app

import dev.osmo.app.data.Binding
import dev.osmo.app.data.ButtonAction
import dev.osmo.app.data.ButtonCodec
import dev.osmo.app.data.Gesture
import dev.osmo.app.data.GestureEngine
import dev.osmo.app.data.Timing
import dev.osmo.app.data.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.osmo_ffi.RemoteMode

private const val PLAY = 85
private const val NEXT = 87
private const val PREV = 88

/** Fake clock: [advance] runs every scheduled block that has come due, in order. */
private class Rig(wantsMoreTaps: (Set<Int>, Int) -> Boolean = { _, _ -> true }) {
    val fired = mutableListOf<Trigger>()
    private var now = 0L
    private val pending = mutableListOf<Triple<Long, () -> Unit, BooleanArray>>()
    val engine = GestureEngine(
        timing = { Timing(multiTapMs = 300, longPressMs = 500) },
        schedule = { ms, block ->
            val cancelled = BooleanArray(1)
            pending += Triple(now + ms, block, cancelled)
            ({ cancelled[0] = true })
        },
        hasLonger = wantsMoreTaps,
        onTrigger = { fired += it },
    )

    fun advance(ms: Long) {
        val end = now + ms
        while (true) {
            val next = pending.filter { !it.third[0] && it.first <= end }.minByOrNull { it.first } ?: break
            pending.remove(next)
            now = next.first
            next.second()
        }
        now = end
    }

    fun tap(key: Int, holdMs: Long = 50) { engine.key(key, true); advance(holdMs); engine.key(key, false) }
}

class GestureEngineTest {
    @Test fun singleTapFiresAfterTheTapWindow() {
        val r = Rig()
        r.tap(PLAY)
        assertTrue(r.fired.isEmpty())
        r.advance(300)
        assertEquals(listOf(Trigger(setOf(PLAY), Gesture.TAP, 1)), r.fired)
    }

    @Test fun singleTapFiresAtOnceWhenNothingWantsMoreTaps() {
        val r = Rig { _, _ -> false }
        r.tap(PLAY)
        assertEquals(listOf(Trigger(setOf(PLAY), Gesture.TAP, 1)), r.fired)
    }

    @Test fun doubleAndTripleTapsAreCounted() {
        val r = Rig()
        r.tap(PLAY); r.advance(100); r.tap(PLAY); r.advance(100); r.tap(PLAY); r.advance(400)
        assertEquals(listOf(Trigger(setOf(PLAY), Gesture.TAP, 3)), r.fired)
    }

    @Test fun tapsFurtherApartThanTheWindowAreSeparate() {
        val r = Rig()
        r.tap(PLAY); r.advance(400); r.tap(PLAY); r.advance(400)
        assertEquals(listOf(1, 1), r.fired.map { it.count })
    }

    @Test fun differentKeyFlushesThePendingTapFirst() {
        val r = Rig()
        r.tap(PLAY); r.advance(100); r.tap(NEXT); r.advance(400)
        assertEquals(listOf(Trigger(setOf(PLAY), Gesture.TAP, 1), Trigger(setOf(NEXT), Gesture.TAP, 1)), r.fired)
    }

    @Test fun holdingPastTheThresholdFiresLongOnceWhileStillHeld() {
        val r = Rig()
        r.engine.key(PLAY, true)
        r.advance(499)
        assertTrue(r.fired.isEmpty())
        r.advance(2)
        assertEquals(listOf(Trigger(setOf(PLAY), Gesture.LONG)), r.fired)
        r.engine.key(PLAY, false)
        r.advance(1000)
        assertEquals(1, r.fired.size)
    }

    @Test fun autoRepeatCountsAsAHold() {
        val r = Rig()
        r.engine.key(PLAY, true)
        r.engine.key(PLAY, true)
        assertEquals(listOf(Trigger(setOf(PLAY), Gesture.LONG)), r.fired)
    }

    @Test fun keysHeldTogetherFormOneChord() {
        val r = Rig()
        r.engine.key(NEXT, true); r.advance(20); r.engine.key(PREV, true); r.advance(30)
        r.engine.key(NEXT, false); r.engine.key(PREV, false)
        r.advance(400)
        assertEquals(listOf(Trigger(setOf(NEXT, PREV), Gesture.TAP, 1)), r.fired)
    }

    @Test fun chordHeldLongIsALongChord() {
        val r = Rig()
        r.engine.key(NEXT, true); r.engine.key(PREV, true); r.advance(600)
        assertEquals(listOf(Trigger(setOf(NEXT, PREV), Gesture.LONG)), r.fired)
    }

    @Test fun tapThenHoldFlushesTheTapBeforeTheLongPress() {
        val r = Rig()
        r.tap(PLAY); r.advance(100); r.engine.key(PLAY, true); r.advance(600)
        assertEquals(listOf(Gesture.TAP, Gesture.LONG), r.fired.map { it.gesture })
    }

    @Test fun fiveTapsFireWithoutWaiting() {
        val r = Rig()
        repeat(5) { r.tap(PLAY); r.advance(50) }
        assertEquals(5, r.fired.single().count)
    }

    @Test fun commonGesturesAreFlaggedAndSafeOnesAreNot() {
        assertTrue(ButtonCodec.isCommon(Trigger(setOf(PLAY), Gesture.TAP, 1)))
        assertTrue(ButtonCodec.isCommon(Trigger(setOf(PLAY), Gesture.TAP, 3)))
        assertTrue(ButtonCodec.isCommon(Trigger(setOf(NEXT), Gesture.TAP, 1)))
        assertTrue(ButtonCodec.isCommon(Trigger(setOf(PLAY), Gesture.LONG)))
        assertTrue(!ButtonCodec.isCommon(Trigger(setOf(PLAY), Gesture.TAP, 4)))
        assertTrue(!ButtonCodec.isCommon(Trigger(setOf(NEXT, PREV), Gesture.TAP)))
        assertTrue(ButtonCodec.defaults.none { ButtonCodec.isCommon(it.trigger) })
    }

    @Test fun codecRoundTripsAndSkipsBrokenLines() {
        val bindings = listOf(
            Binding(Trigger(setOf(NEXT, PREV), Gesture.LONG), ButtonAction.SetMode(RemoteMode.PHOTO)),
            Binding(Trigger(setOf(PLAY), Gesture.TAP, 2), ButtonAction.ToggleRecord),
        )
        assertEquals(bindings, ButtonCodec.decode(ButtonCodec.encode(bindings)))
        assertEquals(bindings.drop(1), ButtonCodec.decode("garbage\n85:TAP:2:toggle\n85:TAP:x:toggle\n85:TAP:1:nope"))
        assertEquals(ButtonCodec.defaults, ButtonCodec.decode(ButtonCodec.encode(ButtonCodec.defaults)))
    }
}
