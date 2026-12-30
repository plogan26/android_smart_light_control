package com.arcflicker.govee

import com.arcflicker.ble.Target
import com.arcflicker.data.GoveeInfo
import com.arcflicker.data.Light
import com.arcflicker.data.LightColor
import com.arcflicker.data.lightsFromJson
import com.arcflicker.data.lightsToJson
import com.arcflicker.flicker.SequencePlanner
import com.arcflicker.protocol.Fastcon
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GoveeTest {
    private val info = GoveeInfo("1F:80:C5:32:32:36:72:4E", "H6008", "192.168.1.23")

    @Test fun translatesLightData() {
        assertEquals(GoveeState(on = false), GoveeState.from(Fastcon.lightOff()))
        assertEquals(GoveeState(true, 100, rgb = 0xFF0000), GoveeState.from(LightColor("Red", 255, 0, 0).at(1f)))
        assertEquals(GoveeState(true, 50), GoveeState.from(LightColor.KEEP.at(0.5f)))
        val white = GoveeState.from(LightColor.WHITE.at(1f))
        assertNull(white.rgb); assertEquals(4600, white.kelvin)
        assertEquals(1, GoveeState.from(LightColor.WHITE.at(0f)).brightness) // never 0 while on
    }

    @Test fun lanCommands() {
        val red = GoveeState(true, 80, rgb = 0xFF0000)
        val cmds = GoveeLanApi.commands(red, null).map { JSONObject(it).getJSONObject("msg") }
        assertEquals(listOf("turn", "colorwc", "brightness"), cmds.map { it.getString("cmd") })
        assertEquals(255, cmds[1].getJSONObject("data").getJSONObject("color").getInt("r"))
        assertEquals(80, cmds[2].getJSONObject("data").getInt("value"))
        // already on: no "turn on" (it would flash the old colour)
        assertEquals(listOf("colorwc", "brightness"), GoveeLanApi.commands(red, red).map { JSONObject(it).getJSONObject("msg").getString("cmd") })
        val off = JSONObject(GoveeLanApi.commands(GoveeState(false), red).single()).getJSONObject("msg")
        assertEquals("turn", off.getString("cmd")); assertEquals(0, off.getJSONObject("data").getInt("value"))
        assertEquals("scan", JSONObject(GoveeLanApi.scanMessage).getJSONObject("msg").getString("cmd"))
    }

    @Test fun parsesScanReply() {
        val reply = """{"msg":{"cmd":"scan","data":{"ip":"192.168.1.23","device":"1F:80:C5:32:32:36:72:4E","sku":"H6008","bleVersionHard":"3.01.01"}}}"""
        assertEquals(info, GoveeLanApi.parseScan(reply))
        assertNull(GoveeLanApi.parseScan("""{"msg":{"cmd":"devStatus","data":{}}}"""))
        assertNull(GoveeLanApi.parseScan("nonsense"))
    }

    @Test fun cloudSendsOnlyChanges() {
        val red = GoveeState(true, 80, rgb = 0xFF0000)
        assertEquals(listOf("powerSwitch", "colorRgb", "brightness"), GoveeCloudApi.capabilities(red, null).map { it.getString("instance") })
        assertEquals(listOf("brightness"), GoveeCloudApi.capabilities(red.copy(brightness = 40), red).map { it.getString("instance") })
        assertTrue(GoveeCloudApi.capabilities(red, red).isEmpty())
        assertTrue(GoveeCloudApi.capabilities(GoveeState(false), GoveeState(false)).isEmpty())
        val body = JSONObject(GoveeCloudApi.controlBody(info, GoveeCloudApi.capabilities(red, red.copy(rgb = 1))[0]))
        assertEquals("H6008", body.getJSONObject("payload").getString("sku"))
        assertEquals(0xFF0000, body.getJSONObject("payload").getJSONObject("capability").getInt("value"))
    }

    @Test fun parsesCloudDevices() {
        val text = """{"code":200,"message":"success","data":[
            {"sku":"H6008","device":"AA:BB","deviceName":"Desk bulb","type":"devices.types.light"},
            {"sku":"H7121","device":"CC:DD","deviceName":"Purifier","type":"devices.types.air_purifier"}]}"""
        assertEquals(listOf(GoveeCloudApi.CloudDevice("AA:BB", "H6008", "Desk bulb")), GoveeCloudApi.parseDevices(text))
        assertThrows(IllegalStateException::class.java) { GoveeCloudApi.parseDevices("""{"code":401,"message":"Invalid API Key"}""") }
    }

    @Test fun meshAllStaysBrmeshOnly() {
        val known = listOf(1, 2, 1001)
        assertEquals(listOf(Target.ALL, Target.Light(1001)), Target.forIds(setOf(1, 2, 1001), known))
        assertEquals(listOf(Target.ALL), Target.forIds(setOf(1, 2), known))
        assertEquals(listOf(Target.Light(1), Target.Light(1001)), Target.forIds(setOf(1, 1001), known))
        val d = Fastcon.lightOff()
        assertEquals(listOf(Target.ALL to d, Target.Light(1001) to d).map { it.first },
            SequencePlanner.targets(mapOf(1 to d, 2 to d, 1001 to d), known).map { it.first })
    }

    @Test fun goveeLightsSave() {
        val lights = listOf(Light(1, "Porch"), Light(1001, "Desk", govee = info), Light(1002, "Strip", govee = GoveeInfo("X", "H617A", cloud = true)))
        assertEquals(lights, lightsFromJson(lightsToJson(lights)))
    }
}
