package br.com.bessersoft.trollerobd.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Os mesmos vetores dos testes da lib C++ (vectors/ na raiz do repositório). */
class VectorsTest {
    private fun rows(name: String): List<List<String>> =
        File(System.getProperty("vectors.dir"), name).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line -> line.split("|").map { it.trim() } }

    private fun hex(s: String) = if (s == "-") emptyList() else s.split(" ").map { it.toInt(16) }

    private fun Boolean?.asInt() = when (this) { null -> -1; true -> 1; false -> 0 }

    @Test fun sid901() {
        val rows = rows("sid901.txt")
        assertTrue(rows.size >= 4)
        for (r in rows) {
            assertEquals(r[0], 5, r.size)
            val v = assertNotNullAndGet(r[0], Sid901.decode(hex(r[2]), hex(r[3])))
            val got = mapOf(
                "rpm" to v.rpm, "railBar" to v.railBar, "pedalPct" to v.pedalPct, "airKgH" to v.airKgH,
                "batteryV" to v.batteryV, "coolantC" to v.coolantC.toDouble(), "intakeC" to v.intakeC.toDouble(),
                "fuelC" to v.fuelC.toDouble(), "injection" to v.injection.toDouble(),
                "secondsRunning" to v.secondsRunning.toDouble(), "engineRunning" to v.engineRunning.asInt().toDouble(),
                "acRequest" to v.acRequest.asInt().toDouble(), "acCompressor" to v.acCompressor.asInt().toDouble(),
            )
            val fields = r[4].split(" ").map { it.split("=") }
            assertTrue(fields.size >= 10)
            for ((key, value) in fields) {
                val actual = got[key]
                assertNotNull("${r[0]}: $key", actual)
                assertEquals("${r[0]}: $key", value.toDouble(), actual!!, 0.01)
            }
            if (r[3] == "-") assertNull(r[0], v.engineRunning)
        }
    }

    @Test fun dtc() {
        val rows = rows("dtc.txt")
        assertTrue(rows.size >= 3)
        for (r in rows) {
            val list = Dtcs.parse(hex(r[1]))
            if (r[2] == "ERRO") {
                assertNull(r[0], list)
                continue
            }
            val got = list!!.joinToString(" ") { "%s:%02X".format(it.code, it.status) }
            assertEquals(r[0], if (r[2] == "-") "" else r[2], got)
        }
    }

    private fun <T> assertNotNullAndGet(msg: String, v: T?): T {
        assertNotNull(msg, v)
        return v!!
    }
}
