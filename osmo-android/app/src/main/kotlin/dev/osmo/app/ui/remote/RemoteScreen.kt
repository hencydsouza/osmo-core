@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.osmo.app.ui.remote

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.SettingsRemote
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.osmo.app.data.RemoteControl
import dev.osmo.app.data.RemoteState
import uniffi.osmo_ffi.RemoteCommand
import uniffi.osmo_ffi.RemoteMode

private const val MODE_VIDEO: UByte = 1u
private const val MODE_PHOTO: UByte = 5u

@Composable
fun RemoteScreen(remote: RemoteControl, onButtons: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val state by remote.state.collectAsStateWithLifecycle()
    val perms = buildList {
        if (android.os.Build.VERSION.SDK_INT >= 31) add(Manifest.permission.BLUETOOTH_CONNECT)
        if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { remote.start() }
    fun connect() {
        if (perms.all { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }) remote.start() else launcher.launch(perms)
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Remote", style = MaterialTheme.typography.titleLarge) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = { IconButton(onClick = onButtons) { Icon(Icons.Filled.Tune, "Button settings") } },
        )
    }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ButtonAccessCard()
            when (val s = state) {
                is RemoteState.Connected -> Controls(remote, s)
                is RemoteState.Connecting -> {
                    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
                        Column(Modifier.padding(20.dp), verticalArrangement = spacedBy(8.dp)) {
                            LoadingIndicator()
                            Text(s.note, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    OutlinedButton(onClick = remote::stop, Modifier.fillMaxWidth()) { Text("Cancel") }
                }
                else -> {
                    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.padding(20.dp), verticalArrangement = spacedBy(8.dp)) {
                            Text("Control the camera from here", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Start and stop recording and switch between video and photo over Bluetooth. It keeps running with the screen off. The first time, approve the connection on the camera's screen.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (s is RemoteState.Failed) Text(s.message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
                    Button(onClick = ::connect, Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
                        Icon(Icons.Filled.SettingsRemote, null)
                        Text("Connect remote", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun Controls(remote: RemoteControl, s: RemoteState.Connected) {
    val haptic = LocalHapticFeedback.current
    val status = s.status
    val recording = status?.recording == true
    val photo = status?.mode == MODE_PHOTO
    val secs = status?.recordSeconds?.toInt() ?: 0

    // Connected button group (M3 Expressive): pick what the camera captures. Locked while recording.
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        listOf(RemoteMode.VIDEO to ("Video" to Icons.Filled.Videocam), RemoteMode.PHOTO to ("Photo" to Icons.Filled.PhotoCamera))
            .forEachIndexed { i, (mode, label) ->
                val selected = if (mode == RemoteMode.PHOTO) photo else status?.mode == MODE_VIDEO
                ToggleButton(
                    checked = selected,
                    onCheckedChange = { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); remote.send(RemoteCommand.SetMode(mode)) },
                    enabled = !recording,
                    modifier = Modifier.weight(1f),
                    shapes = if (i == 0) ButtonGroupDefaults.connectedLeadingButtonShapes() else ButtonGroupDefaults.connectedTrailingButtonShapes(),
                ) {
                    Icon(label.second, null, Modifier.size(ToggleButtonDefaults.IconSize))
                    Text(label.first, Modifier.padding(start = ToggleButtonDefaults.IconSpacing))
                }
            }
    }

    Text(
        if (recording) "%d:%02d".format(secs / 60, secs % 60) else if (photo) "Photo" else "Ready",
        style = MaterialTheme.typography.displayLarge,
        color = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 24.dp),
    )

    // Toggle icon button, extra large (M3 Expressive): round while idle, morphs to square while recording.
    val size = IconButtonDefaults.extraLargeContainerSize()
    FilledIconToggleButton(
        checked = recording,
        onCheckedChange = {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            remote.send(if (recording) RemoteCommand.StopRecording else RemoteCommand.StartRecording)
        },
        enabled = status != null,
        modifier = Modifier.padding(vertical = 16.dp).size(size.width, size.height),
        shape = IconButtonDefaults.extraLargeRoundShape,
        colors = IconButtonDefaults.filledIconToggleButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            checkedContainerColor = MaterialTheme.colorScheme.errorContainer,
            checkedContentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Icon(
            when { recording -> Icons.Filled.Stop; photo -> Icons.Filled.PhotoCamera; else -> Icons.Filled.FiberManualRecord },
            if (recording) "Stop recording" else if (photo) "Take photo" else "Start recording",
            Modifier.size(IconButtonDefaults.extraLargeIconSize),
        )
    }

    Row(horizontalArrangement = spacedBy(16.dp)) {
        status?.batteryPercent?.let { Text("Battery $it%", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (status == null) Text("Waiting for the camera", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    OutlinedButton(onClick = remote::stop, Modifier.fillMaxWidth()) { Text("Disconnect") }
}
