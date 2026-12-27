package com.arcflicker.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arcflicker.ArcApp
import com.arcflicker.shortcut.RoutineShortcuts

/** Routines tab: home-screen icons per routine, and how to start routines with Bixby. */
@Composable
internal fun ShortcutsSection(app: ArcApp) {
    val ctx = LocalContext.current
    val routines by app.store.routines.collectAsStateWithLifecycle()
    var showHow by remember { mutableStateOf(false) }

    Text("Shortcuts & Bixby", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
    Text("Every routine is an app shortcut. Bixby, Modes and Routines, the side key and the home screen can run it. " +
        "Long-press the Melpo Control icon to see them.", style = MaterialTheme.typography.bodySmall)
    if (routines.isEmpty()) { Text("Make a routine first.", style = MaterialTheme.typography.bodySmall); return }
    val canPin = RoutineShortcuts.canPin(ctx)
    routines.forEach { r ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (canPin) TextButton(onClick = { RoutineShortcuts.pin(ctx, r) }) { Text("Add to home screen") }
        }
    }
    TextButton(onClick = { showHow = !showHow }) { Text(if (showHow) "Hide Bixby setup" else "How to set up Bixby voice") }
    if (showHow) {
        Card {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Say \"Hi Bixby, Christmas lights\"", fontWeight = FontWeight.Bold)
                Text("1. Open the Bixby app → menu → Quick commands → +.", style = MaterialTheme.typography.bodySmall)
                Text("2. Type the phrase you'll say, for example \"Christmas lights\".", style = MaterialTheme.typography.bodySmall)
                Text("3. Add an action: open an app or app shortcut → Melpo Control → pick the routine. " +
                    "If only whole apps are offered, add the routine to your home screen first, or use Modes and Routines (below).",
                    style = MaterialTheme.typography.bodySmall)
                Text("No Quick commands on your phone?", fontWeight = FontWeight.Bold)
                Text("Samsung removed them on newer software. Use Settings → Modes and Routines → Routines → +, " +
                    "set \"If\" to a trigger you like, and \"Then\" to Apps → Open an app or do an app action → Melpo Control → the routine.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Side key", fontWeight = FontWeight.Bold)
                Text("Settings → Advanced features → Side button → Double press → Open app, then choose Melpo Control's routine if offered.",
                    style = MaterialTheme.typography.bodySmall)
                Text("Tasker, MacroDroid and similar apps can start an activity with action com.arcflicker.RUN_ROUTINE " +
                    "and text extra \"name\" set to the routine's name.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
