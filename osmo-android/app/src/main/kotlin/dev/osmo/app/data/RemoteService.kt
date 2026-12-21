package dev.osmo.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.osmo.app.OsmoApp
import dev.osmo.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/** Keeps the process (and so the Bluetooth link) alive while the remote runs. The link itself is in [RemoteControl]. */
class RemoteService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            (application as OsmoApp).remote.stop()
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Camera remote", NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, notification("Connecting to the camera"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        scope.launch {
            (application as OsmoApp).remote.state.collect { s ->
                when (s) {
                    is RemoteState.Idle, is RemoteState.Failed -> stopSelf()
                    is RemoteState.Connecting -> nm.notify(ID, notification(s.note))
                    is RemoteState.Connected -> nm.notify(ID, notification(
                        if (s.status?.recording == true) "Recording ${"%d:%02d".format(s.status!!.recordSeconds.toInt() / 60, s.status!!.recordSeconds.toInt() % 60)}" else "Remote ready",
                    ))
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, RemoteService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Osmo remote")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(0, "Disconnect", stop)
            .build()
    }

    override fun onDestroy() { scope.cancel() }

    private companion object {
        const val CHANNEL = "remote"
        const val ID = 7
        const val ACTION_STOP = "dev.osmo.app.REMOTE_STOP"
    }
}
