package dev.osmo.app.data

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator

/** What the rider hears while the remote is connected. [tickSeconds] 0 turns the tick off. */
data class Sounds(val startStop: Boolean = true, val tickSeconds: Int = 30)

enum class Cue { START, STOP, TICK }

/** Turns the camera's status reports into cues. Connecting to a camera that is already recording is not a "start". */
class CueTracker {
    private var was: Boolean? = null
    private var slot = 0

    fun next(recording: Boolean, seconds: Int, sounds: Sounds): Cue? {
        val before = was
        val now = if (sounds.tickSeconds > 0) seconds / sounds.tickSeconds else 0
        val cue = when {
            before == null -> null
            recording != before -> when {
                !sounds.startStop -> null
                recording -> Cue.START
                else -> Cue.STOP
            }
            recording && now > slot -> Cue.TICK
            else -> null
        }
        was = recording
        slot = now
        return cue
    }
}

/** Plays cues on the media stream, so they come out of the intercom on top of any music. Silent during calls. */
class CuePlayer(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    // ToneGenerator throws when the audio system is out of resources; no beeps is better than no remote.
    private val tones = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull()
    private val tracker = CueTracker()

    fun onStatus(recording: Boolean, seconds: Int, sounds: Sounds) {
        val cue = tracker.next(recording, seconds, sounds) ?: return
        if (audio.mode != AudioManager.MODE_NORMAL) return
        when (cue) {
            Cue.START -> tones?.startTone(ToneGenerator.TONE_PROP_BEEP2) // two short beeps
            Cue.STOP -> tones?.startTone(ToneGenerator.TONE_PROP_BEEP, 500) // one long
            Cue.TICK -> tones?.startTone(ToneGenerator.TONE_PROP_BEEP, 40) // one blip
        }
    }

    fun release() { tones?.release() }
}
