package dev.osmo.app.data

import android.media.browse.MediaBrowser
import android.os.Bundle
import android.service.media.MediaBrowserService
import dev.osmo.app.OsmoApp

/**
 * Makes the app show up as a media app on Android Auto (and so on Open Headunit, which receives Android Auto from the
 * phone). Android Auto binds this service, takes the session's token, and draws the status and the buttons itself.
 * There is nothing to browse, so the library is empty.
 */
class OsmoMediaService : MediaBrowserService() {
    override fun onCreate() {
        super.onCreate()
        val buttons = (application as OsmoApp).buttons
        buttons.acquire(grab = false)
        sessionToken = buttons.token
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?) = BrowserRoot("root", null)

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowser.MediaItem>>) = result.sendResult(mutableListOf())

    override fun onDestroy() {
        (application as OsmoApp).buttons.release(grab = false)
        super.onDestroy()
    }
}
