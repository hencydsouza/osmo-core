package dev.osmo.app.data

import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.AudioTrack
import android.media.session.PlaybackState
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import dev.osmo.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import uniffi.osmo_ffi.RemoteCommand
import uniffi.osmo_ffi.RemoteMode

/**
 * Maps media-button input (an intercom, a headset, a wired remote) to camera actions, using the user's bindings.
 *
 * Input reaches us through a [MediaSession], which exists while the Remote service runs or the Buttons screen is open.
 * Gestures (taps, long press, key chords) come from [GestureEngine]; [bindings], [timing] and [cycle] are saved.
 */
class RemoteButtons(private val app: Application, private val remote: RemoteControl) {
    private val prefs = app.getSharedPreferences("remote_buttons", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    private val _bindings = MutableStateFlow(
        prefs.getString("bindings", null)?.let(ButtonCodec::decode) ?: ButtonCodec.defaults,
    )
    val bindings: StateFlow<List<Binding>> = _bindings.asStateFlow()

    private val _timing = MutableStateFlow(
        Timing(prefs.getLong("multiTapMs", Timing().multiTapMs), prefs.getLong("longPressMs", Timing().longPressMs)),
    )
    val timing: StateFlow<Timing> = _timing.asStateFlow()

    /** The modes Next and Previous step through. Defaults to the two live-verified ones. */
    private val _cycle = MutableStateFlow(
        prefs.getString("cycle", null)?.split(",")?.mapNotNull { n -> RemoteMode.entries.firstOrNull { it.name == n } }
            ?.takeIf { it.isNotEmpty() } ?: listOf(RemoteMode.VIDEO, RemoteMode.PHOTO),
    )
    val cycle: StateFlow<List<RemoteMode>> = _cycle.asStateFlow()

    /** What the last gesture was, for the live readout. Empty until something arrives. */
    private val _last = MutableStateFlow("")
    val last: StateFlow<String> = _last.asStateFlow()

    /** While true, the next gesture is reported through [learned] instead of running an action. */
    private val _learning = MutableStateFlow(false)
    val learning: StateFlow<Boolean> = _learning.asStateFlow()
    private val _learned = MutableStateFlow<Trigger?>(null)
    val learned: StateFlow<Trigger?> = _learned.asStateFlow()

    private val engine = GestureEngine(
        timing = { _timing.value },
        schedule = { ms, block ->
            val r = Runnable(block)
            main.postDelayed(r, ms)
            ({ main.removeCallbacks(r) })
        },
        hasLonger = { keys, n ->
            _learning.value || _bindings.value.any { it.trigger.keys == keys && it.trigger.gesture == Gesture.TAP && it.trigger.count > n }
        },
        onTrigger = ::onTrigger,
    )

    // --- settings ---
    fun setBindings(list: List<Binding>) { _bindings.value = list; prefs.edit().putString("bindings", ButtonCodec.encode(list)).apply() }
    private val _sounds = MutableStateFlow(Sounds(prefs.getBoolean("soundStartStop", true), prefs.getInt("soundTick", Sounds().tickSeconds)))
    val sounds: StateFlow<Sounds> = _sounds.asStateFlow()
    fun setSounds(v: Sounds) { _sounds.value = v; prefs.edit().putBoolean("soundStartStop", v.startStop).putInt("soundTick", v.tickSeconds).apply() }

    fun setTiming(t: Timing) { _timing.value = t; prefs.edit().putLong("multiTapMs", t.multiTapMs).putLong("longPressMs", t.longPressMs).apply() }
    fun setCycle(modes: List<RemoteMode>) {
        if (modes.isEmpty()) return
        _cycle.value = modes
        prefs.edit().putString("cycle", modes.joinToString(",") { it.name }).apply()
    }
    fun resetDefaults() {
        _bindings.value = ButtonCodec.defaults; _timing.value = Timing(); _cycle.value = listOf(RemoteMode.VIDEO, RemoteMode.PHOTO)
        _sounds.value = Sounds()
        prefs.edit().clear().apply()
    }
    fun startLearning() { _learned.value = null; _learning.value = true }
    fun stopLearning() { _learning.value = false; _learned.value = null }

    // --- input ---
    private var session: MediaSession? = null
    private var holders = 0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watch: Job? = null

    private var silence: AudioTrack? = null

    private fun buildSession(): MediaSession = MediaSession(app, "osmo-remote").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                val e = IntentCompat.getParcelableExtra(mediaButtonIntent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java) ?: return false
                onKey(e)
                return true
            }
            // Transport buttons from Android Auto / Open Headunit and the media notification take the same bindings.
            // The session always reports "playing" (see publish), so the only transport button shown is pause: make both toggle.
            override fun onPlay() = perform(ButtonAction.ToggleRecord)
            override fun onPause() = perform(ButtonAction.ToggleRecord)
            override fun onSkipToNext() = perform(ButtonAction.NextMode)
            override fun onSkipToPrevious() = perform(ButtonAction.PrevMode)
            override fun onCustomAction(action: String, extras: android.os.Bundle?) {
                ButtonAction.fromId(action)?.let { _last.value = it.label; perform(it) }
            }
        }, main)
        // Android sends media buttons to the session that is "playing", so claim that state.
        isActive = true
    }

    private var grabbers = 0

    /**
     * Open the media session. With [grab] it also takes the media buttons (remote mode, the Buttons screen); without it
     * (Android Auto only showing the session) music keeps them. Pair every call with [release] using the same [grab].
     */
    fun acquire(grab: Boolean = true) {
        if (holders++ == 0) {
            session = buildSession()
            audio.registerAudioPlaybackCallback(audioWatch, main)
            watch = scope.launch { remote.state.collect { publish(it) } }
        }
        if (grab && grabbers++ == 0) startSilence()
        publish(remote.state.value)
    }


    /** Android hands media buttons to the app that most recently started playing audio, so a session alone loses to any music app.
     *  Loop half a second of silence (no audio focus requested, so the music keeps playing). A fresh track counts as the newest player. */
    private fun startSilence() {
        lastSilence = SystemClock.uptimeMillis()
        silence?.apply { stop(); release() }
        silence = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(8000).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(8000).setTransferMode(AudioTrack.MODE_STATIC).build()
            .apply { write(ByteArray(8000), 0, 8000); setLoopPoints(0, 4000, -1); play() }
    }

    /** Shows the camera's status and transport buttons on whatever displays media sessions: notification, lock screen, Android Auto. */
    private fun publish(s: RemoteState) {
        val st = (s as? RemoteState.Connected)?.status
        val recording = st?.recording == true
        val secs = st?.recordSeconds?.toInt() ?: 0
        val (title, subtitle) = when (s) {
            is RemoteState.Connected -> when {
                st == null -> "Connected" to "Waiting for the camera"
                recording -> "Recording %d:%02d".format(secs / 60, secs % 60) to modeText(st.mode, st.batteryPercent)
                else -> "Ready" to modeText(st.mode, st.batteryPercent)
            }
            is RemoteState.Connecting -> s.note to "Osmo remote"
            is RemoteState.Failed -> "Not connected" to s.message
            RemoteState.Idle -> "Not connected" to "Open Osmo and connect the remote"
        }
        session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle).build())
        // Always "playing": Android gives media buttons to the playing session, and a paused one loses them to any music app.
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(if (grabbers > 0) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, secs * 1000L, if (recording) 1f else 0f)
                .addCustomAction(ButtonAction.SetMode(RemoteMode.VIDEO).id, "Video", R.drawable.ic_videocam)
                .addCustomAction(ButtonAction.SetMode(RemoteMode.PHOTO).id, "Photo", R.drawable.ic_photo_camera)
                .build(),
        )
    }

    private fun modeText(mode: UByte, battery: UByte?): String {
        val name = when (mode.toInt()) { 1 -> "Video"; 5 -> "Photo"; else -> "Mode $mode" }
        return if (battery != null) "$name · Battery $battery%" else name
    }

    /** Run an action directly (the notification buttons), through the same checks as a button press. */
    fun run(action: ButtonAction) = perform(action)

    val token: MediaSession.Token? get() = session?.sessionToken

    fun release(grab: Boolean = true) {
        if (holders == 0) return
        if (grab && grabbers > 0 && --grabbers == 0) {
            silence?.apply { stop(); release() }
            silence = null
        }
        if (--holders > 0) { publish(remote.state.value); return }
        watch?.cancel(); watch = null
        audio.unregisterAudioPlaybackCallback(audioWatch)
        session?.apply { isActive = false; release() }
        session = null
    }

    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager

    private fun onKey(e: KeyEvent) {
        // During a call or while ringing the keys are for the call, never for the camera.
        if (audio.mode != android.media.AudioManager.MODE_NORMAL) { forward(listOf(e)); return }
        when (e.action) {
            KeyEvent.ACTION_DOWN -> engine.key(e.keyCode, true)
            KeyEvent.ACTION_UP -> engine.key(e.keyCode, false)
        }
    }

    private fun onTrigger(t: Trigger) {
        _last.value = describe(t)
        if (_learning.value) { _learned.value = t; _learning.value = false; return }
        val binding = _bindings.value.firstOrNull { it.trigger == t }
        if (binding != null) perform(binding.action) else passThrough(t)
    }

    /** A gesture nobody bound belongs to the music or call app: hand it back as the same key presses. */
    private fun passThrough(t: Trigger) {
        val now = android.os.SystemClock.uptimeMillis()
        val events = t.keys.flatMap { k ->
            when (t.gesture) {
                Gesture.TAP -> List(t.count) { listOf(KeyEvent(now, now, KeyEvent.ACTION_DOWN, k, 0), KeyEvent(now, now, KeyEvent.ACTION_UP, k, 0)) }.flatten()
                Gesture.LONG -> listOf(
                    KeyEvent(now, now, KeyEvent.ACTION_DOWN, k, 0),
                    KeyEvent(now, now, KeyEvent.ACTION_DOWN, k, 1, 0, 0, 0, KeyEvent.FLAG_LONG_PRESS),
                    KeyEvent(now, now, KeyEvent.ACTION_UP, k, 0),
                )
            }
        }
        forward(events)
    }

    /** Send key events on to whichever app would have had them, by stepping out of the way for a moment. */
    private fun forward(events: List<KeyEvent>) {
        val s = session ?: return
        s.isActive = false
        lastForward = SystemClock.uptimeMillis()
        silence?.apply { stop(); release() }; silence = null
        // Deactivating reaches the system asynchronously: dispatch only after it has taken effect, and take the buttons back later.
        main.removeCallbacks(reactivate)
        main.postDelayed({ events.forEach(audio::dispatchMediaKeyEvent) }, 80)
        main.postDelayed(reactivate, 500)
    }

    private val reactivate = Runnable {
        val s = session ?: return@Runnable
        s.isActive = true
        if (grabbers > 0) startSilence()
        publish(remote.state.value)
    }

    // The music app restarts its player a moment after a skip and then outranks our silent track again, so start ours once more
    // after the last audio change that followed a hand-off. Our own track starting must not retrigger this.
    private var lastForward = 0L
    private var lastSilence = 0L
    private val retake = Runnable { if (grabbers > 0) startSilence() }
    private val audioWatch = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>) {
            val now = SystemClock.uptimeMillis()
            if (now - lastForward < 8000 && now - lastSilence > 600) { main.removeCallbacks(retake); main.postDelayed(retake, 400) }
        }
    }

    private fun perform(action: ButtonAction) {
        val status = (remote.state.value as? RemoteState.Connected)?.status ?: run { _last.value += " (camera not connected)"; return }
        val recording = status.recording
        val send = { c: RemoteCommand -> remote.send(c); buzz() }
        when (action) {
            ButtonAction.ToggleRecord -> send(if (recording) RemoteCommand.StopRecording else RemoteCommand.StartRecording)
            ButtonAction.StartRecording -> if (!recording) send(RemoteCommand.StartRecording)
            ButtonAction.StopRecording -> if (recording) send(RemoteCommand.StopRecording)
            is ButtonAction.SetMode -> if (!recording) send(RemoteCommand.SetMode(action.mode))
            ButtonAction.NextMode, ButtonAction.PrevMode -> if (!recording) {
                val modes = _cycle.value
                val at = modes.indexOf(modeOf(status.mode))
                val step = if (action == ButtonAction.NextMode) 1 else -1
                // Unknown current mode: Next goes to the first, Previous to the last.
                val to = if (at < 0) (if (step > 0) modes.first() else modes.last()) else modes[(at + step).mod(modes.size)]
                send(RemoteCommand.SetMode(to))
            }
        }
    }

    // Only video (1) and photo (5) are known from a live Action 4.
    private fun modeOf(byte: UByte): RemoteMode? = when (byte.toInt()) { 1 -> RemoteMode.VIDEO; 5 -> RemoteMode.PHOTO; else -> null }

    @Suppress("DEPRECATION")
    private fun buzz() {
        (app.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    companion object {
        fun keyName(code: Int): String = KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_").lowercase().replace('_', ' ')

        fun describe(t: Trigger): String {
            val keys = t.keys.sorted().joinToString(" + ") { keyName(it) }
            return when {
                t.gesture == Gesture.LONG -> "$keys · long press"
                t.count == 1 -> "$keys · tap"
                else -> "$keys · ${t.count} taps"
            }
        }
    }
}
