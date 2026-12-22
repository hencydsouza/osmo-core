package dev.osmo.app.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** A button's icon, swapped for the M3 loading indicator while that button's action runs. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BusyIcon(busy: Boolean, icon: @Composable () -> Unit) {
    if (busy) LoadingIndicator(Modifier.size(32.dp)) else icon()
}
