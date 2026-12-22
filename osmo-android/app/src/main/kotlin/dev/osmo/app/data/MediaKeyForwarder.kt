package dev.osmo.app.data

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat

/**
 * Android only lists other apps' media sessions to an enabled notification listener, so this exists to hold that access.
 * It reads no notifications.
 */
class MediaKeyForwarder : NotificationListenerService() {
    companion object {
        fun hasAccess(context: Context) = context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        /** The session an unbound button belongs to: whatever is playing, else the next in line after ours. Null without access. */
        fun target(context: Context): MediaController? {
            if (!hasAccess(context)) return null
            val others = context.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(context, MediaKeyForwarder::class.java))
                .filter { it.packageName != context.packageName }
            return others.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: others.firstOrNull()
        }
    }
}
