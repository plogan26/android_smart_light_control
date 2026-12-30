package com.arcflicker.govee

import android.content.Context
import android.net.wifi.WifiManager
import com.arcflicker.data.GoveeInfo
import com.arcflicker.data.Light
import com.arcflicker.data.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Sends light commands to Govee lights: over local Wi-Fi when the light answered a LAN scan, otherwise
 * through Govee's cloud with the API key. Like the BRMesh transmitter, only the newest command per light
 * is kept, so fast effects merge instead of piling up. Cloud lights are paced to save Govee's daily limit.
 */
class Govee(private val context: Context, private val store: Store) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val lock = Any()
    private val pending = LinkedHashMap<Int, IntArray>()
    private val last = HashMap<Int, GoveeState>()
    private val nextAllowed = HashMap<Int, Long>()
    private var cloudPausedUntil = 0L
    private val socket by lazy { DatagramSocket() }

    private val _error = MutableStateFlow<String?>(null)
    /** Last Govee problem worth showing, or null. */
    val error: StateFlow<String?> = _error

    init { scope.launch { loop() } }

    fun send(lightId: Int, data: IntArray) {
        synchronized(lock) { pending[lightId] = data }
        wake.trySend(Unit)
    }

    private suspend fun loop() {
        while (true) {
            val now = System.currentTimeMillis()
            val due = synchronized(lock) {
                val ready = pending.keys.filter { (nextAllowed[it] ?: 0) <= now }
                ready.map { it to pending.remove(it)!! }
            }
            for ((id, data) in due) {
                val light = store.lights.value.firstOrNull { it.id == id } ?: continue
                val info = light.govee ?: continue
                val state = GoveeState.from(data)
                val ok = runCatching { deliver(light, info, state, last[id]) }.onFailure {
                    _error.value = "${light.name}: ${it.message ?: "couldn't reach the light"}"
                }.getOrDefault(false)
                if (ok) last[id] = state else last.remove(id)
                nextAllowed[id] = System.currentTimeMillis() + if (info.ip != null) LAN_GAP_MS else CLOUD_GAP_MS
            }
            val wait = synchronized(lock) {
                if (pending.isEmpty()) 60_000L
                else (pending.keys.minOf { nextAllowed[it] ?: 0 } - System.currentTimeMillis()).coerceIn(10, CLOUD_GAP_MS)
            }
            withTimeoutOrNull(wait) { wake.receive() }
        }
    }

    private fun deliver(light: Light, info: GoveeInfo, state: GoveeState, prev: GoveeState?): Boolean {
        val ip = info.ip
        if (ip != null) {
            val addr = InetAddress.getByName(ip)
            GoveeLanApi.commands(state, prev).forEach { m ->
                val b = m.toByteArray()
                socket.send(DatagramPacket(b, b.size, addr, GoveeLanApi.CONTROL_PORT))
            }
            return true
        }
        val key = store.goveeKey.value
        if (!info.cloud || key == null) {
            _error.value = "${light.name} isn't reachable on Wi-Fi, and there's no Govee API key. See Setup → Govee lights."
            return false
        }
        if (System.currentTimeMillis() < cloudPausedUntil) return false
        for (cap in GoveeCloudApi.capabilities(state, prev)) {
            val (code, body) = http("POST", "${GoveeCloudApi.BASE}/device/control", key, GoveeCloudApi.controlBody(info, cap))
            when (code) {
                200 -> Unit
                429 -> { cloudPausedUntil = System.currentTimeMillis() + 60_000; _error.value = "Govee's cloud limit was reached; pausing cloud lights for a minute."; return false }
                401, 403 -> { _error.value = "Govee rejected the API key."; return false }
                else -> { _error.value = "${light.name}: Govee cloud error $code ${body.take(80)}"; return false }
            }
        }
        _error.value = null
        return true
    }

    // ------------------------------------------------------------ finding lights

    /** Asks the local network for Govee lights with LAN Control on. Takes about [ms]. */
    suspend fun scanLan(ms: Long = 3000): List<GoveeInfo> = withContext(Dispatchers.IO) {
        val wifi = context.applicationContext.getSystemService(WifiManager::class.java)
        val lockM = wifi?.createMulticastLock("govee-scan")?.apply { setReferenceCounted(false); acquire() }
        val found = LinkedHashMap<String, GoveeInfo>()
        try {
            DatagramSocket(null).use { s ->
                s.reuseAddress = true
                s.bind(InetSocketAddress(GoveeLanApi.LISTEN_PORT))
                s.soTimeout = 300
                val msg = GoveeLanApi.scanMessage.toByteArray()
                val group = InetAddress.getByName(GoveeLanApi.MULTICAST)
                val end = System.currentTimeMillis() + ms
                var nextScan = 0L
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() >= nextScan) { // ask a few times; UDP can be lost
                        s.send(DatagramPacket(msg, msg.size, group, GoveeLanApi.SCAN_PORT)); nextScan = System.currentTimeMillis() + 1000
                    }
                    try {
                        val p = DatagramPacket(buf, buf.size); s.receive(p)
                        GoveeLanApi.parseScan(String(p.data, 0, p.length))?.let { found[norm(it.device)] = it }
                    } catch (_: SocketTimeoutException) {}
                }
            }
        } finally { lockM?.release() }
        found.values.toList()
    }

    /** Lights on the Govee account for [key]. Throws with a readable message. */
    suspend fun cloudDevices(key: String): List<GoveeCloudApi.CloudDevice> = withContext(Dispatchers.IO) {
        val (code, body) = http("GET", "${GoveeCloudApi.BASE}/user/devices", key, null)
        when (code) {
            200 -> GoveeCloudApi.parseDevices(body)
            401, 403 -> throw IllegalStateException("Govee rejected the API key.")
            429 -> throw IllegalStateException("Govee's limit was reached. Try again in a minute.")
            else -> throw IllegalStateException("Govee cloud error $code.")
        }
    }

    /** Updates the Wi-Fi addresses of saved Govee lights (they can change when the router restarts). */
    suspend fun refreshAddresses() {
        if (store.lights.value.none { it.isGovee }) return
        val found = runCatching { scanLan(2500) }.getOrDefault(emptyList()).associateBy { norm(it.device) }
        if (found.isEmpty()) return
        val updated = store.lights.value.map { l ->
            val g = l.govee ?: return@map l
            found[norm(g.device)]?.let { f -> if (f.ip != g.ip) l.copy(govee = g.copy(ip = f.ip)) else l } ?: l
        }
        if (updated != store.lights.value) store.setLights(updated)
    }

    fun clearError() { _error.value = null }

    private fun http(method: String, url: String, key: String, body: String?): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty(GoveeCloudApi.HEADER, key)
            c.setRequestProperty("Content-Type", "application/json")
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally { c.disconnect() }
    }

    companion object {
        /** Local Wi-Fi: at most one update per light this often (fast enough for flicker and fades). */
        const val LAN_GAP_MS = 100L
        /** Cloud: Govee limits requests per day, so update a cloud light at most this often. */
        const val CLOUD_GAP_MS = 2000L
        fun norm(device: String) = device.uppercase().replace("-", ":").trim()
    }
}
