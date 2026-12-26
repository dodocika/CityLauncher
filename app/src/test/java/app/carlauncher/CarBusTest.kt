package app.carlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CarBusTest {
    /** The smallest file with a string table: header, offsets, then length + text + 0 for each. */
    private fun dex(vararg texts: String): ByteArray {
        val b = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
        b.put("dex\n035\u0000".toByteArray())
        b.putInt(0x38, texts.size).putInt(0x3C, 0x70)
        var at = 0x70 + texts.size * 4
        texts.forEachIndexed { i, t ->
            b.putInt(0x70 + i * 4, at)
            var n = t.length
            while (n > 127) { b.put(at++, (n and 127 or 128).toByte()); n = n shr 7 }
            b.put(at++, n.toByte())
            t.toByteArray().forEach { b.put(at++, it) }
            b.put(at++, 0)
        }
        return b.array().copyOf(at)
    }

    @Test fun readsTextsFromADexFile() {
        val long = "x".repeat(300)
        assertEquals(listOf("com.maker.ACTION_DOOR", "ประตู", long), dexStrings(dex("com.maker.ACTION_DOOR", "ประตู", long)).toList())
    }

    @Test fun brokenDexGivesNothingInsteadOfCrashing() {
        assertEquals(0, dexStrings(ByteArray(10)).count())
        assertEquals(0, dexStrings(ByteArray(500)).count())
        val cut = dex("com.maker.ACTION_DOOR", "com.maker.ACTION_AIR").copyOf(0x80)
        dexStrings(cut).count()
        val wild = dex("a").also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(0x38, Int.MAX_VALUE).putInt(0x3C, -5) }
        assertEquals(0, dexStrings(wild).count())
    }

    @Test fun picksNamesThatMayBeAboutTheCar() {
        assertTrue(maybeCarSignal("com.maker.radio.CAR_DOOR_STATE", canApp = false))
        assertTrue(maybeCarSignal("MCU_EVENT_REPORT", canApp = false))
        assertFalse(maybeCarSignal("com.maker.radio.NEXT_STATION", canApp = false))
        assertTrue("anything a CAN app names", maybeCarSignal("com.maker.canbus.EVENT_7", canApp = true))
        assertFalse(maybeCarSignal("android.intent.action.BOOT_COMPLETED", canApp = true))
        assertFalse(maybeCarSignal("open the door", canApp = true))
        assertFalse("calls are not our business", maybeCarSignal("com.maker.canbus.PHONE_CALL", canApp = true))
    }

    @Test fun findsCanApps() {
        listOf("com.maker.canbus", "com.maker.can.ui", "com.syu.mcu", "com.android.car").forEach { assertTrue(it, isCanApp(it)) }
        listOf("com.maker.scanner", "com.google.android.apps.maps", "com.maker.cardgame").forEach { assertFalse(it, isCanApp(it)) }
    }

    @Test fun hidesPersonalValues() {
        listOf("ro.serialno", "bluetooth_address", "android_id", "wifi_ssid", "car.vin", "persist.mac").forEach { assertTrue(it, isPrivate(it)) }
        listOf("door_front_left", "machine_state", "ac_temp", "moving").forEach { assertFalse(it, isPrivate(it)) }
    }

    @Test fun restlessValuesDoNotBuryTheDoor() {
        fun row(name: String, count: Int, at: Long) = BusRow("g", name, "1", "0", count, at)
        assertEquals(listOf("light", "door", "counter"), busOrder(listOf(row("counter", 500, 99), row("door", 1, 10), row("light", 2, 20))).map { it.name })
    }
}
