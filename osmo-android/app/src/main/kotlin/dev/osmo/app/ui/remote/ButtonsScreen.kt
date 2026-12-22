package dev.osmo.app.ui.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement.spacedBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.osmo.app.data.Binding
import dev.osmo.app.data.ButtonAction
import dev.osmo.app.data.ButtonCodec
import dev.osmo.app.data.RemoteButtons
import dev.osmo.app.data.Trigger
import dev.osmo.app.data.modeLabel
import uniffi.osmo_ffi.RemoteMode

@Composable
fun ButtonsScreen(buttons: RemoteButtons, onBack: () -> Unit) {
    DisposableEffect(Unit) {
        buttons.acquire()
        onDispose { buttons.stopLearning(); buttons.release() }
    }
    val bindings by buttons.bindings.collectAsStateWithLifecycle()
    val timing by buttons.timing.collectAsStateWithLifecycle()
    val cycle by buttons.cycle.collectAsStateWithLifecycle()
    val sounds by buttons.sounds.collectAsStateWithLifecycle()
    val last by buttons.last.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Binding?>(null) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Buttons", style = MaterialTheme.typography.titleLarge) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = spacedBy(12.dp),
        ) {
            item { ButtonAccessCard() }
            item {
                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primaryContainer) {
                    Column(Modifier.padding(20.dp), verticalArrangement = spacedBy(4.dp)) {
                        Text("Last button input", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(
                            last.ifEmpty { "Press a button on your intercom or headset" },
                            style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            "If this stays empty when you press, the intercom isn't sending media buttons to the phone. Anything you haven't set below goes straight on to your music and calls, and the camera steps aside during a call.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            item { Text("Bindings", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
            items(bindings, key = { it.trigger.toString() }) { b ->
                Surface(
                    Modifier.fillMaxWidth().clickable { editing = b },
                    shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(RemoteButtons.describe(b.trigger), style = MaterialTheme.typography.titleMedium)
                            Text(b.action.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (ButtonCodec.isCommon(b.trigger)) CommonWarning()
                        }
                        IconButton(onClick = { buttons.setBindings(bindings - b) }) { Icon(Icons.Filled.Delete, "Remove binding") }
                    }
                }
            }
            item {
                FilledTonalButton(onClick = { adding = true }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.Add, null)
                    Text("Add binding", Modifier.padding(start = 8.dp))
                }
            }

            item { Text("Timing", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp)) }
            item {
                Column {
                    Text("Wait for more taps: ${timing.multiTapMs} ms", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = timing.multiTapMs.toFloat(), onValueChange = { buttons.setTiming(timing.copy(multiTapMs = it.toLong() / 10 * 10)) },
                        valueRange = 150f..800f,
                    )
                    Text("Count as a long press after: ${timing.longPressMs} ms", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = timing.longPressMs.toFloat(), onValueChange = { buttons.setTiming(timing.copy(longPressMs = it.toLong() / 10 * 10)) },
                        valueRange = 300f..1500f,
                    )
                }
            }

            item { Text("Next and Previous step through", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp)) }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = spacedBy(8.dp)) {
                    RemoteMode.entries.forEach { m ->
                        FilterChip(
                            selected = m in cycle,
                            onClick = { buttons.setCycle(if (m in cycle) cycle - m else RemoteMode.entries.filter { it in cycle || it == m }) },
                            label = { Text(modeLabel(m)) },
                        )
                    }
                }
                Text(
                    "Only Video and Photo are confirmed on an Action 4. The others are untested.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            item { Text("Sounds while connected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp)) }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Beep when recording starts and stops", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = sounds.startStop, onCheckedChange = { buttons.setSounds(sounds.copy(startStop = it)) })
                }
            }
            item {
                Text("Tick while recording", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = spacedBy(8.dp)) {
                    listOf(0, 10, 30, 60).forEach { n ->
                        FilterChip(
                            selected = sounds.tickSeconds == n,
                            onClick = { buttons.setSounds(sounds.copy(tickSeconds = n)) },
                            label = { Text(if (n == 0) "Off" else "Every $n s") },
                        )
                    }
                }
            }
            item { TextButton(onClick = buttons::resetDefaults, Modifier.padding(top = 16.dp)) { Text("Reset to defaults") } }
        }
    }

    if (adding) AddBindingDialog(buttons, onDone = { t, a ->
        adding = false
        if (t != null && a != null) buttons.setBindings(bindings.filterNot { it.trigger == t } + Binding(t, a))
    })
    editing?.let { b ->
        ActionPickerDialog(
            title = RemoteButtons.describe(b.trigger), initial = b.action,
            onPick = { a -> editing = null; if (a != null) buttons.setBindings(bindings.map { if (it == b) b.copy(action = a) else it }) },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AddBindingDialog(buttons: RemoteButtons, onDone: (Trigger?, ButtonAction?) -> Unit) {
    val learned by buttons.learned.collectAsStateWithLifecycle()
    var action by remember { mutableStateOf<ButtonAction?>(null) }
    DisposableEffect(Unit) { buttons.startLearning(); onDispose { buttons.stopLearning() } }
    val t = learned
    AlertDialog(
        onDismissRequest = { onDone(null, null) },
        title = { Text(if (t == null) "Do the gesture now" else RemoteButtons.describe(t)) },
        text = {
            if (t == null) {
                Column(verticalArrangement = spacedBy(12.dp)) {
                    LoadingIndicator()
                    Text("Press the intercom button or buttons the way you want to use them: a tap, several taps, a long press, or two buttons together.")
                }
            } else {
                Column(verticalArrangement = spacedBy(8.dp)) {
                    if (ButtonCodec.isCommon(t)) CommonWarning()
                    ActionList(action) { action = it }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(t, action) }, enabled = t != null && action != null) { Text("Save") } },
        dismissButton = {
            Row {
                if (t != null) TextButton(onClick = { action = null; buttons.startLearning() }) { Text("Try again") }
                TextButton(onClick = { onDone(null, null) }) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun ActionPickerDialog(title: String, initial: ButtonAction, onPick: (ButtonAction?) -> Unit) {
    var action by remember { mutableStateOf<ButtonAction?>(initial) }
    AlertDialog(
        onDismissRequest = { onPick(null) },
        title = { Text(title) },
        text = { ActionList(action) { action = it } },
        confirmButton = { TextButton(onClick = { onPick(action) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { onPick(null) }) { Text("Cancel") } },
    )
}

@Composable
private fun ActionList(selected: ButtonAction?, onSelect: (ButtonAction) -> Unit) {
    Column(Modifier.verticalScroll(rememberScrollState())) {
        ButtonAction.all.forEach { a ->
            Row(Modifier.fillMaxWidth().clickable { onSelect(a) }, verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = a == selected, onClick = { onSelect(a) })
                Text(a.label, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun CommonWarning() = Text(
    "Music and calls use this gesture too. While the camera remote is connected it goes to the camera, not to them.",
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
)
