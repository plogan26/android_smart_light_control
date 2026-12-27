package com.arcflicker.shortcut

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.arcflicker.ArcApp
import com.arcflicker.data.Routine
import com.arcflicker.flicker.EffectService
import com.arcflicker.ui.MainActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Opened by a routine shortcut (Bixby, Modes and Routines, side key, home screen). Starts the routine,
 * shows a small card for a moment, then closes.
 *
 * Automation apps can also start it with the routine's name:
 * action com.arcflicker.RUN_ROUTINE, string extra "name" (not case sensitive).
 */
class RunRoutineActivity : ComponentActivity() {
    private var status by mutableStateOf("")
    private var problem by mutableStateOf(false)
    private var showOpenApp by mutableStateOf(false)

    private val enableBt = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (btOn()) start() else fail("Bluetooth is off.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                // Tapping outside closes the card; the routine keeps running.
                Box(Modifier.fillMaxSize().clickable(MutableInteractionSource(), null) { finish() }, contentAlignment = Alignment.Center) {
                    Card(Modifier.padding(32.dp).widthIn(max = 360.dp)) {
                        Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(status, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                                color = if (problem) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                            if (showOpenApp) {
                                Spacer(Modifier.height(12.dp))
                                Button(onClick = { startActivity(Intent(this@RunRoutineActivity, MainActivity::class.java)); finish() }) { Text("Open Melpo Control") }
                            }
                        }
                    }
                }
            }
        }
        if (savedInstanceState == null) check()
    }

    private fun routine(): Routine? {
        val routines = (application as ArcApp).store.routines.value
        intent.getStringExtra(EXTRA_ROUTINE)?.let { id -> return routines.firstOrNull { it.id == id } }
        val name = intent.getStringExtra(EXTRA_NAME)?.trim() ?: return null
        return findByName(routines, name)
    }

    private fun check() {
        val app = application as ArcApp
        when {
            routine() == null -> fail("That routine doesn't exist anymore.", openApp = true)
            app.store.key.value == null -> fail("Set up Melpo Control first.", openApp = true)
            !hasPermission() -> fail("Melpo Control needs Bluetooth permission.", openApp = true)
            !btOn() -> {
                status = "Turning on Bluetooth…"
                runCatching { enableBt.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }.onFailure { fail("Bluetooth is off.") }
            }
            else -> start()
        }
    }

    private fun start() {
        val r = routine() ?: return fail("That routine doesn't exist anymore.", openApp = true)
        runCatching { EffectService.startRoutine(this, r.id) }
            .onFailure { return fail("Couldn't start ${r.name}: ${it.message ?: "unknown error"}", openApp = true) }
        status = "✓ ${r.name}"
        lifecycleScope.launch { delay(900); finish() }
    }

    private fun fail(msg: String, openApp: Boolean = false) {
        status = msg; problem = true; showOpenApp = openApp
        if (!openApp) lifecycleScope.launch { delay(4000); finish() }
    }

    private fun btOn() = getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true

    private fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED

    companion object {
        const val ACTION_RUN = "com.arcflicker.RUN_ROUTINE"
        private const val EXTRA_ROUTINE = "routine"
        const val EXTRA_NAME = "name"

        fun intent(ctx: Context, routineId: String): Intent =
            Intent(ctx, RunRoutineActivity::class.java).setAction(ACTION_RUN).putExtra(EXTRA_ROUTINE, routineId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        /** Exact name first (ignoring case and spaces at the ends), then a name that starts with it. */
        fun findByName(routines: List<Routine>, name: String): Routine? {
            val n = name.trim()
            return routines.firstOrNull { it.name.trim().equals(n, ignoreCase = true) }
                ?: routines.firstOrNull { it.name.trim().startsWith(n, ignoreCase = true) }
        }
    }
}
