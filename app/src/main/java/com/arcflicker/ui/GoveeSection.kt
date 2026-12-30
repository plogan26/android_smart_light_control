package com.arcflicker.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arcflicker.ArcApp
import com.arcflicker.data.GoveeInfo
import com.arcflicker.data.Light
import com.arcflicker.govee.Govee
import kotlinx.coroutines.launch

/** Setup tab: find Govee lights on Wi-Fi or on the Govee account, and add them alongside the BRMesh lights. */
@Composable
internal fun GoveeSection(app: ArcApp) {
    val scope = rememberCoroutineScope()
    val lights by app.store.lights.collectAsStateWithLifecycle()
    val savedKey by app.store.goveeKey.collectAsStateWithLifecycle()
    val error by app.govee.error.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<Pair<GoveeInfo, String>>>(emptyList()) }
    var keyText by remember(savedKey) { mutableStateOf(savedKey ?: "") }
    val govee = lights.filter { it.isGovee }
    val have = govee.mapNotNull { it.govee?.device?.let(Govee::norm) }.toSet()

    /** Adds or updates a Govee light; a light found both ways keeps its Wi-Fi address and is marked as on the account. */
    fun addOrMerge(info: GoveeInfo, name: String) {
        val all = app.store.lights.value
        val i = all.indexOfFirst { it.govee?.device?.let(Govee::norm) == Govee.norm(info.device) }
        if (i >= 0) {
            val g = all[i].govee!!
            val merged = g.copy(ip = info.ip ?: g.ip, cloud = g.cloud || info.cloud)
            app.store.setLights(all.mapIndexed { j, l -> if (j == i) l.copy(govee = merged) else l })
        } else {
            val id = maxOf(GoveeInfo.FIRST_ID - 1, all.maxOfOrNull { it.id } ?: 0) + 1
            app.store.setLights(all + Light(id, name, govee = info))
        }
    }

    Section("Govee lights")
    Text("Govee lights work everywhere BRMesh lights do: routines, sequences, schedules, the watch and shortcuts. " +
        "Lights with LAN Control on are fast enough for flicker and fades. Others go through Govee's cloud, which only updates about every 2 seconds and has a daily limit.",
        style = MaterialTheme.typography.bodySmall)

    govee.forEach { l ->
        val g = l.govee!!
        Row(verticalAlignment = Alignment.CenterVertically) {
            var name by remember(l) { mutableStateOf(l.name) }
            Column(Modifier.width(96.dp)) {
                Text(g.sku, style = MaterialTheme.typography.labelLarge)
                Text(if (g.ip != null) "Wi-Fi" else if (g.cloud) "Cloud" else "Not reachable", style = MaterialTheme.typography.labelSmall,
                    color = if (g.ip == null && !g.cloud) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedTextField(name, { name = it }, Modifier.weight(1f), singleLine = true)
            TextButton(onClick = { app.store.setLights(app.store.lights.value.map { if (it.id == l.id) it.copy(name = name) else it }) }, enabled = name != l.name) { Text("Rename") }
            TextButton(onClick = { app.store.setLights(app.store.lights.value.filter { it.id != l.id }) }) { Text("Remove") }
        }
    }

    Text("On Wi-Fi", fontWeight = FontWeight.Bold)
    Text("In the Govee Home app, open each light → gear icon → turn on LAN Control. Then, on the same Wi-Fi, tap Find.", style = MaterialTheme.typography.bodySmall)
    Button(onClick = {
        busy = "Looking for Govee lights on Wi-Fi…"; message = null
        scope.launch {
            val list = runCatching { app.govee.scanLan() }
            busy = null
            list.onSuccess { r ->
                // Lights already added just get their address updated.
                r.filter { Govee.norm(it.device) in have }.forEach { addOrMerge(it, "") }
                found = r.filter { Govee.norm(it.device) !in have }.map { it to "Govee ${it.sku}" }
                message = when {
                    r.isEmpty() -> "No Govee lights answered. Check LAN Control is on and the phone is on the same Wi-Fi (not mobile data)."
                    found.isEmpty() -> "Found ${r.size}; all are already added (addresses updated)."
                    else -> "Found ${r.size}."
                }
            }.onFailure { message = "Couldn't search Wi-Fi: ${it.message}" }
        }
    }, enabled = busy == null) { Text("Find on Wi-Fi") }

    Text("Through Govee's cloud", fontWeight = FontWeight.Bold)
    Text("For lights without LAN Control. In the Govee Home app: profile → settings (gear) → Apply for API key. Govee emails the key.", style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(keyText, { keyText = it.trim() }, Modifier.weight(1f), label = { Text("Govee API key") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Spacer(Modifier.width(8.dp))
        Button(onClick = { app.store.setGoveeKey(keyText) }, enabled = keyText.isNotBlank() && keyText != savedKey) { Text("Save") }
    }
    OutlinedButton(onClick = {
        val key = savedKey ?: return@OutlinedButton
        busy = "Asking Govee for your lights…"; message = null
        scope.launch {
            val r = runCatching { app.govee.cloudDevices(key) }
            busy = null
            r.onSuccess { list ->
                list.filter { Govee.norm(it.device) in have }.forEach { addOrMerge(GoveeInfo(it.device, it.sku, cloud = true), it.name) }
                found = list.filter { Govee.norm(it.device) !in have }.map { GoveeInfo(it.device, it.sku, cloud = true) to it.name }
                message = if (list.isEmpty()) "No lights on this Govee account." else "Found ${list.size} on your Govee account."
            }.onFailure { message = it.message }
        }
    }, enabled = busy == null && savedKey != null) { Text("Load lights from Govee account") }

    busy?.let { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(it) } }
    message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    found.forEach { (info, name) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$name (${info.sku}${info.ip?.let { ", $it" } ?: ""})", Modifier.weight(1f))
            TextButton(onClick = { addOrMerge(info, name); found = found.filter { it.first.device != info.device } }) { Text("Add") }
        }
    }
    error?.let {
        Card(colors = CardDefaults.cardColors(MaterialTheme.colorScheme.errorContainer)) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { app.govee.clearError() }) { Text("OK") }
            }
        }
    }
}
