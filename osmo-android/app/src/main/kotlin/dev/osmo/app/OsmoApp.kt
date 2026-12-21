package dev.osmo.app

import android.app.Application
import dev.osmo.app.data.CameraRepository

class OsmoApp : Application() {
    val repo: CameraRepository by lazy { CameraRepository(this) }
    val gps: dev.osmo.app.data.GpsSync by lazy { dev.osmo.app.data.GpsSync(this, repo) }
    val remote: dev.osmo.app.data.RemoteControl by lazy {
        dev.osmo.app.data.RemoteControl(this, repo, { gps.identity() }, { if (gps.running) "GPS sync is using the camera's Bluetooth. Stop it first." else null })
    }
    val buttons: dev.osmo.app.data.RemoteButtons by lazy { dev.osmo.app.data.RemoteButtons(this, remote) }
}
