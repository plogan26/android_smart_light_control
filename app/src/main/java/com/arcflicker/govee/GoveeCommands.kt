package com.arcflicker.govee

import com.arcflicker.data.GoveeInfo
import org.json.JSONObject
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * What a Govee light should show, worked out from the BRMesh light-data bytes the rest of the app uses:
 * [0x00] = off, [0x80|bri] = brightness only (keep colour), [0x80|bri, B, R, G, warm, cold] = colour.
 */
data class GoveeState(val on: Boolean, val brightness: Int = 100, val rgb: Int? = null, val kelvin: Int? = null) {
    companion object {
        fun from(data: IntArray): GoveeState {
            if (data.isEmpty() || data[0] and 0x80 == 0) return GoveeState(on = false)
            val pct = max(1, ((data[0] and 0x7f) * 100f / 127f).roundToInt())
            if (data.size < 6) return GoveeState(true, pct)
            val (b, r, g, warm, cold) = listOf(data[1], data[2], data[3], data[4], data[5])
            if (r == 0 && g == 0 && b == 0 && (warm > 0 || cold > 0)) {
                // White LEDs: more cold = bluer white. 127/127 (the only white BRMesh lights take) ≈ 4600 K.
                val k = 2700 + (3800f * cold / (warm + cold)).roundToInt()
                return GoveeState(true, pct, kelvin = k)
            }
            return GoveeState(true, pct, rgb = (r shl 16) or (g shl 8) or b)
        }
    }
}

/** Govee's local (LAN) API: JSON over UDP. Scan on multicast 239.255.255.250:4001, replies to port 4002, commands to port 4003. */
object GoveeLanApi {
    const val MULTICAST = "239.255.255.250"
    const val SCAN_PORT = 4001
    const val LISTEN_PORT = 4002
    const val CONTROL_PORT = 4003

    val scanMessage: String = msg("scan", JSONObject().put("account_topic", "reserve"))

    private fun msg(cmd: String, data: JSONObject) = JSONObject().put("msg", JSONObject().put("cmd", cmd).put("data", data)).toString()

    /**
     * Commands for [state]. The whole state is sent each time (UDP can drop a packet, and it's cheap);
     * "turn on" only when the light might be off, because it briefly shows the old colour.
     */
    fun commands(state: GoveeState, prev: GoveeState?): List<String> {
        if (!state.on) return listOf(msg("turn", JSONObject().put("value", 0)))
        val out = mutableListOf<String>()
        if (prev?.on != true) out += msg("turn", JSONObject().put("value", 1))
        when {
            state.kelvin != null -> out += msg("colorwc", JSONObject()
                .put("color", JSONObject().put("r", 255).put("g", 255).put("b", 255)).put("colorTemInKelvin", state.kelvin))
            state.rgb != null -> out += msg("colorwc", JSONObject()
                .put("color", JSONObject().put("r", state.rgb shr 16 and 0xff).put("g", state.rgb shr 8 and 0xff).put("b", state.rgb and 0xff))
                .put("colorTemInKelvin", 0))
        }
        out += msg("brightness", JSONObject().put("value", state.brightness))
        return out
    }

    /** Reads a scan reply; null if it isn't one. */
    fun parseScan(text: String): GoveeInfo? = runCatching {
        val d = JSONObject(text).getJSONObject("msg").takeIf { it.optString("cmd") == "scan" }!!.getJSONObject("data")
        GoveeInfo(d.getString("device"), d.getString("sku"), d.getString("ip"))
    }.getOrNull()
}

/** Govee's cloud (Platform) API v2. Needs an API key from the Govee Home app. */
object GoveeCloudApi {
    const val BASE = "https://openapi.api.govee.com/router/api/v1"
    const val HEADER = "Govee-API-Key"

    /** One cloud request per change; only what differs from [prev] is sent, to save the daily limit. */
    fun capabilities(state: GoveeState, prev: GoveeState?): List<JSONObject> {
        fun cap(type: String, instance: String, value: Int) =
            JSONObject().put("type", "devices.capabilities.$type").put("instance", instance).put("value", value)
        if (!state.on) return if (prev?.on == false) emptyList() else listOf(cap("on_off", "powerSwitch", 0))
        val out = mutableListOf<JSONObject>()
        if (prev?.on != true) out += cap("on_off", "powerSwitch", 1)
        if (state.kelvin != null && state.kelvin != prev?.kelvin) out += cap("color_setting", "colorTemperatureK", state.kelvin)
        if (state.rgb != null && state.rgb != prev?.rgb) out += cap("color_setting", "colorRgb", state.rgb)
        if (state.brightness != prev?.brightness || prev.on != true) out += cap("range", "brightness", state.brightness)
        return out
    }

    fun controlBody(info: GoveeInfo, capability: JSONObject): String = JSONObject()
        .put("requestId", UUID.randomUUID().toString())
        .put("payload", JSONObject().put("sku", info.sku).put("device", info.device).put("capability", capability))
        .toString()

    data class CloudDevice(val device: String, val sku: String, val name: String)

    /** Reads the "user/devices" reply; lights only. Throws with Govee's message if it's an error. */
    fun parseDevices(text: String): List<CloudDevice> {
        val o = JSONObject(text)
        if (o.optInt("code", 200) != 200) throw IllegalStateException(o.optString("message", "Govee said no (code ${o.optInt("code")})."))
        val a = o.optJSONArray("data") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("type").let { t -> t.isEmpty() || t.contains("light") } }
            .map { CloudDevice(it.getString("device"), it.getString("sku"), it.optString("deviceName", it.getString("sku"))) }
    }
}
