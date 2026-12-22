package dev.osmo.app.data

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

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

private const val RATE = 44100

/** A soft bell per note: fast fade in, exponential ring out. Easier on the ears than the stock DTMF-style tones. */
fun chime(cue: Cue): ShortArray {
    // (frequency Hz, start s), then ring length s and loudness
    val (notes, ring, gain) = when (cue) {
        Cue.START -> Triple(listOf(784.0 to 0.0, 1175.0 to 0.11), 0.35, 0.45) // rising G5, D6
        Cue.STOP -> Triple(listOf(1175.0 to 0.0, 784.0 to 0.11), 0.35, 0.45) // falling
        Cue.TICK -> Triple(listOf(587.0 to 0.0), 0.09, 0.2) // quiet D5 tap
    }
    val out = DoubleArray(((notes.last().second + ring) * RATE).toInt())
    for ((hz, at) in notes) {
        val from = (at * RATE).toInt()
        for (i in 0 until (ring * RATE).toInt().coerceAtMost(out.size - from)) {
            val t = i.toDouble() / RATE
            val env = minOf(1.0, t / 0.008) * exp(-5.0 * t / ring) * minOf(1.0, (ring - t) / 0.01)
            out[from + i] += env * (sin(2 * PI * hz * t) + 0.2 * sin(4 * PI * hz * t))
        }
    }
    return ShortArray(out.size) { (out[it] * gain / 1.2 * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort() }
}

/** Plays cues on the media stream, so they come out of the intercom on top of any music. Silent during calls. */
class CuePlayer(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val tracks = mutableMapOf<Cue, AudioTrack>()
    private val tracker = CueTracker()

    fun onStatus(recording: Boolean, seconds: Int, sounds: Sounds) {
        val cue = tracker.next(recording, seconds, sounds) ?: return
        if (audio.mode != AudioManager.MODE_NORMAL) return
        // Building a track throws when the audio system is out of resources; no chime is better than no remote.
        runCatching {
            tracks[cue]?.apply { stop(); reloadStaticData(); play() } ?: run { tracks[cue] = track(chime(cue)).apply { play() } }
        }
    }

    private fun track(samples: ShortArray) = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
        )
        .setAudioFormat(
            AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
        )
        .setBufferSizeInBytes(samples.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
        .apply { write(samples, 0, samples.size) }

    fun release() { tracks.values.forEach { it.release() }; tracks.clear() }
}
