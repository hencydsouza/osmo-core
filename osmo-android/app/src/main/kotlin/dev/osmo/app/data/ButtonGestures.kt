package dev.osmo.app.data

import uniffi.osmo_ffi.RemoteMode

enum class Gesture { TAP, LONG }

/** [keys] are Android key codes held together. [count] is the number of taps; it means nothing for [Gesture.LONG]. */
data class Trigger(val keys: Set<Int>, val gesture: Gesture, val count: Int = 1)

data class Timing(val multiTapMs: Long = 350, val longPressMs: Long = 600)

sealed class ButtonAction(val id: String, val label: String) {
    data object ToggleRecord : ButtonAction("toggle", "Start or stop recording")
    data object StartRecording : ButtonAction("start", "Start recording")
    data object StopRecording : ButtonAction("stop", "Stop recording")
    data object NextMode : ButtonAction("next", "Next mode")
    data object PrevMode : ButtonAction("prev", "Previous mode")
    data class SetMode(val mode: RemoteMode) : ButtonAction("mode_${mode.name}", "Switch to ${modeLabel(mode)}")

    companion object {
        // A getter, not a val: a val here is built while the sealed class initialises and captures null objects.
        val all: List<ButtonAction>
            get() = listOf(ToggleRecord, StartRecording, StopRecording, NextMode, PrevMode) + RemoteMode.entries.map { SetMode(it) }

        fun fromId(id: String): ButtonAction? = all.firstOrNull { it.id == id }
    }
}

fun modeLabel(m: RemoteMode) = when (m) {
    RemoteMode.VIDEO -> "Video"
    RemoteMode.PHOTO -> "Photo"
    RemoteMode.SLOW_MOTION -> "Slow motion"
    RemoteMode.TIMELAPSE -> "Timelapse"
    RemoteMode.HYPERLAPSE -> "Hyperlapse"
    RemoteMode.LOW_LIGHT -> "Low light"
}

data class Binding(val trigger: Trigger, val action: ButtonAction)

/**
 * Turns raw key down/up events into gestures: N taps, a long press, or the same on several keys held together
 * (a chord). Everything runs on one thread; [schedule] runs a block later and returns a cancel function.
 *
 * Taps wait [Timing.multiTapMs] for another tap, unless [hasLonger] says no binding wants more taps for those keys,
 * so a plain single-tap binding fires instantly.
 */
class GestureEngine(
    private val timing: () -> Timing,
    private val schedule: (Long, () -> Unit) -> (() -> Unit),
    private val hasLonger: (keys: Set<Int>, taps: Int) -> Boolean,
    private val onTrigger: (Trigger) -> Unit,
) {
    private val down = mutableSetOf<Int>()
    private var pressKeys = emptySet<Int>()
    private var longFired = false
    private var cancelLong: (() -> Unit)? = null
    private var tapKeys = emptySet<Int>()
    private var taps = 0
    private var cancelTap: (() -> Unit)? = null

    fun key(code: Int, isDown: Boolean) = if (isDown) press(code) else release(code)

    private fun press(code: Int) {
        // A key already held that reports down again is auto-repeat: the user is holding it.
        if (code in down) return fireLong()
        if (down.isEmpty()) {
            if (code in tapKeys) { cancelTap?.invoke(); cancelTap = null } else flush()
            pressKeys = setOf(code)
            longFired = false
            cancelLong = schedule(timing().longPressMs) { fireLong() }
        } else {
            pressKeys = pressKeys + code
        }
        down += code
    }

    private fun release(code: Int) {
        if (!down.remove(code) || down.isNotEmpty()) return
        cancelLong?.invoke(); cancelLong = null
        if (longFired) return
        if (taps > 0 && tapKeys == pressKeys) taps++ else { flush(); tapKeys = pressKeys; taps = 1 }
        if (taps >= MAX_TAPS || !hasLonger(tapKeys, taps)) flush() else cancelTap = schedule(timing().multiTapMs) { flush() }
    }

    private fun fireLong() {
        if (longFired || down.isEmpty()) return
        longFired = true
        flush()
        onTrigger(Trigger(pressKeys, Gesture.LONG))
    }

    private fun flush() {
        cancelTap?.invoke(); cancelTap = null
        if (taps == 0) return
        val t = Trigger(tapKeys, Gesture.TAP, taps)
        taps = 0
        onTrigger(t)
    }

    companion object { const val MAX_TAPS = 5 }
}

object ButtonCodec {
    fun encode(bindings: List<Binding>): String = bindings.joinToString("\n") { b ->
        "${b.trigger.keys.sorted().joinToString("+")}:${b.trigger.gesture}:${b.trigger.count}:${b.action.id}"
    }

    /** Skips lines it can't read, so one bad entry never loses the rest. */
    fun decode(text: String): List<Binding> = text.lines().mapNotNull { line ->
        val p = line.split(":")
        if (p.size != 4) return@mapNotNull null
        val keys = p[0].split("+").map { it.toIntOrNull() ?: return@mapNotNull null }.toSet()
        val gesture = Gesture.entries.firstOrNull { it.name == p[1] } ?: return@mapNotNull null
        val count = p[2].toIntOrNull()?.coerceIn(1, GestureEngine.MAX_TAPS) ?: return@mapNotNull null
        val action = ButtonAction.fromId(p[3]) ?: return@mapNotNull null
        if (keys.isEmpty()) null else Binding(Trigger(keys, gesture, count), action)
    }

    // Android key codes: CALL 5, ENDCALL 6, HEADSETHOOK 79, PLAY_PAUSE 85, STOP 86, NEXT 87, PREVIOUS 88, PLAY 126, PAUSE 127.
    private val mediaKeys = setOf(5, 6, 79, 85, 86, 87, 88, 126, 127)

    /**
     * Gestures that music and call apps already use on a headset: one to three taps, or a long press, on a media key.
     * Binding one means the camera takes it from them while the remote is connected.
     */
    fun isCommon(t: Trigger): Boolean = t.keys.size == 1 && t.keys.first() in mediaKeys && (t.gesture == Gesture.LONG || t.count <= 3)

    // Defaults avoid what music and calls use: four or five taps, or two buttons together.
    val defaults = listOf(
        Binding(Trigger(setOf(85), Gesture.TAP, 4), ButtonAction.ToggleRecord),
        Binding(Trigger(setOf(79), Gesture.TAP, 4), ButtonAction.ToggleRecord),
        Binding(Trigger(setOf(85), Gesture.TAP, 5), ButtonAction.NextMode),
        Binding(Trigger(setOf(79), Gesture.TAP, 5), ButtonAction.NextMode),
        Binding(Trigger(setOf(87, 88), Gesture.TAP), ButtonAction.ToggleRecord),
        Binding(Trigger(setOf(87, 88), Gesture.LONG), ButtonAction.NextMode),
    )
}
