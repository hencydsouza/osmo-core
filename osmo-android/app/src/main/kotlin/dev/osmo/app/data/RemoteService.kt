package dev.osmo.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.IBinder
import dev.osmo.app.MainActivity
import dev.osmo.app.OsmoApp
import dev.osmo.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * Keeps the process (and so the Bluetooth link) alive while the remote runs, and shows the status-bar media
 * notification with record, mode and disconnect buttons. The link itself is in [RemoteControl].
 */
class RemoteService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var listening = false

    override fun onBind(intent: Intent?): IBinder? = null

    private var player: CuePlayer? = null
    private var grabbed = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as OsmoApp
        when (intent?.action) {
            ACTION_STOP -> app.remote.stop()
            ACTION_TOGGLE -> app.buttons.run(ButtonAction.ToggleRecord)
            ACTION_NEXT -> app.buttons.run(ButtonAction.NextMode)
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Camera remote", NotificationManager.IMPORTANCE_LOW))
        // Notification buttons start this service again; only the first start may collect, or every cue would play twice.
        val first = !listening
        // Without notification access unbound keys could not reach the music app, so leave the buttons to it.
        if (first) { grabbed = MediaKeyForwarder.hasAccess(this); app.buttons.acquire(grabbed); listening = true }
        startForeground(ID, notification(app.remote.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (first) scope.launch {
            val cues = CuePlayer(this@RemoteService).also { player = it }
            app.remote.state.collect { s ->
                when (s) {
                    is RemoteState.Idle, is RemoteState.Failed -> stopSelf()
                    else -> {
                        nm.notify(ID, notification(s))
                        (s as? RemoteState.Connected)?.status?.let { cues.onStatus(it.recording, it.recordSeconds.toInt(), app.buttons.sounds.value) }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun action(icon: Int, title: String, act: String, code: Int) =
        Notification.Action.Builder(
            Icon.createWithResource(this, icon), title,
            PendingIntent.getService(this, code, Intent(this, RemoteService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE),
        ).build()

    @Suppress("DEPRECATION")
    private fun notification(s: RemoteState): Notification {
        val status = (s as? RemoteState.Connected)?.status
        val recording = status?.recording == true
        val text = when (s) {
            is RemoteState.Connecting -> s.note
            is RemoteState.Connected -> when {
                recording -> "Recording ${"%d:%02d".format(status!!.recordSeconds.toInt() / 60, status.recordSeconds.toInt() % 60)}"
                status != null -> "Ready${status.batteryPercent?.let { " · Battery $it%" } ?: ""}"
                else -> "Connected, waiting for the camera"
            }
            else -> "Disconnected"
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Osmo remote")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        val ready = status != null
        // Record and Mode only when the camera can take them; Disconnect is always there.
        if (ready) {
            b.addAction(action(if (recording) R.drawable.ic_stop else R.drawable.ic_record, if (recording) "Stop" else "Record", ACTION_TOGGLE, 1))
            if (!recording) b.addAction(action(R.drawable.ic_next_mode, "Mode", ACTION_NEXT, 2))
        }
        b.addAction(action(R.drawable.ic_stop, "Disconnect", ACTION_STOP, 3))
        val compact = if (!ready) intArrayOf(0) else if (recording) intArrayOf(0, 1) else intArrayOf(0, 1, 2)
        b.setStyle(Notification.MediaStyle().also { st ->
            (application as OsmoApp).buttons.token?.let(st::setMediaSession)
            st.setShowActionsInCompactView(*compact)
        })
        return b.build()
    }

    override fun onDestroy() {
        scope.cancel()
        player?.release()
        if (listening) (application as OsmoApp).buttons.release(grabbed)
    }

    private companion object {
        const val CHANNEL = "remote"
        const val ID = 7
        const val ACTION_STOP = "dev.osmo.app.REMOTE_STOP"
        const val ACTION_TOGGLE = "dev.osmo.app.REMOTE_TOGGLE"
        const val ACTION_NEXT = "dev.osmo.app.REMOTE_NEXT"
    }
}
