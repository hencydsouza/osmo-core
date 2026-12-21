package dev.osmo.app.data

import android.annotation.SuppressLint
import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import uniffi.osmo_ffi.GpsIdentity
import uniffi.osmo_ffi.RemoteCommand
import uniffi.osmo_ffi.RemoteController
import uniffi.osmo_ffi.RemoteStatus
import uniffi.osmo_ffi.runRemote
import java.util.concurrent.ConcurrentLinkedQueue

sealed interface RemoteState {
    data object Idle : RemoteState
    data class Connecting(val note: String) : RemoteState
    /** [status] is null until the camera's first status push arrives. */
    data class Connected(val status: RemoteStatus?) : RemoteState
    data class Failed(val message: String) : RemoteState
}

/**
 * Holds one approved Bluetooth link to the camera and sends record / mode commands over it (R-SDK). The link
 * lives on its own thread and a foreground service keeps the process alive with the screen off, so any input
 * (on-screen buttons now, an intercom later) just calls [send].
 */
class RemoteControl(
    private val app: Application,
    private val repo: CameraRepository,
    private val identity: () -> GpsIdentity,
    /** Reason the camera's Bluetooth is taken by something else (GPS sync), or null. */
    private val busyReason: () -> String?,
) {
    private val _state = MutableStateFlow<RemoteState>(RemoteState.Idle)
    val state: StateFlow<RemoteState> = _state.asStateFlow()
    private val queue = ConcurrentLinkedQueue<RemoteCommand>()
    @Volatile private var stopFlag = false
    @Volatile private var thread: Thread? = null

    val running get() = thread?.isAlive == true

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        busyReason()?.let { _state.value = RemoteState.Failed(it); return }
        val device = repo.savedDevice() ?: run { _state.value = RemoteState.Failed("No camera saved. Connect once first."); return }
        stopFlag = false
        queue.clear()
        _state.value = RemoteState.Connecting("Connecting over Bluetooth")
        ContextCompat.startForegroundService(app, Intent(app, RemoteService::class.java))
        thread = Thread({
            try {
                val controller = object : RemoteController {
                    override fun nextCommand(): RemoteCommand? = queue.poll()
                    override fun stopped() = stopFlag
                    override fun onStatus(status: RemoteStatus) { _state.value = RemoteState.Connected(status) }
                    override fun onEvent(message: String) {
                        if (message == "approved" && _state.value !is RemoteState.Connected) _state.value = RemoteState.Connected(null)
                    }
                }
                GattLink(app, device, armPairing = false).use { link ->
                    link.open()
                    _state.value = RemoteState.Connecting("Waiting for approval on the camera")
                    runRemote(link, identity(), controller)
                }
                _state.value = RemoteState.Idle
            } catch (e: Throwable) {
                _state.value = if (stopFlag) RemoteState.Idle else RemoteState.Failed(e.friendly())
            }
        }, "osmo-remote").also { it.start() }
    }

    /** Queue a command. Ignored unless connected, so a stray button press never starts a recording later. */
    fun send(command: RemoteCommand) {
        if (_state.value is RemoteState.Connected) queue.add(command)
    }

    fun stop() { stopFlag = true }
}
