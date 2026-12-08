package br.com.bessersoft.trollerobd.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeElm(private val responses: Map<String, String>) : ObdTransport {
    val sent = mutableListOf<String>()
    private var pending = ByteArray(0)

    override fun write(data: ByteArray) {
        val cmd = String(data).trim()
        sent += cmd
        pending = ((responses[cmd] ?: "OK") + "\r\r>").toByteArray()
    }

    override fun read(): ByteArray = pending.also { pending = ByteArray(0) }
    override fun clear() { pending = ByteArray(0) }
    override fun close() {}
}

class Elm327Test {
    private val noLog = ObdLog { _, _, _ -> }

    @Test fun parseBytesIgnoresNonHexLines() {
        assertEquals(listOf(0x50, 0x81, 0x7E), Kwp.parseBytes(listOf("SEARCHING...", "50 81", "BUS INIT: OK", "7e")))
    }

    @Test fun ecuAnswered() {
        assertTrue(Kwp.ecuAnswered(listOf(0x50, 0x81)))
        assertTrue(Kwp.ecuAnswered(listOf(0x7F, 0x10, 0x12)))
        assertFalse(Kwp.ecuAnswered(listOf(0x7F, 0x10, 0x78)))
        assertFalse(Kwp.ecuAnswered(emptyList()))
    }

    @Test fun describeAndValidate() {
        assertTrue("serviceNotSupported" in Kwp.describe(listOf(0x7F, 0x21, 0x11)))
        assertTrue(Kwp.isValidInput("21 01"))
        assertTrue(Kwp.isValidInput("atrv"))
        assertFalse(Kwp.isValidInput("21 0G"))
    }

    @Test fun identifyAndVoltage() {
        val elm = Elm327(FakeElm(mapOf("ATZ" to "ELM327 v1.5", "ATRV" to "13,7V")), noLog)
        assertEquals("ELM327 v1.5", elm.identify())
        assertEquals(13.7, elm.voltage()!!, 0.001)
    }

    @Test fun fastInitSequence() {
        val fake = FakeElm(mapOf("1081" to "50 81"))
        assertEquals(0, Elm327(fake, noLog).connectEcu(0))
        assertEquals(listOf("ATPC", "ATSP5", "ATAL", "ATIB10", "ATSH8111F1", "1081"), fake.sent)
    }

    @Test fun fallsBackToSlowInit() {
        val fake = FakeElm(mapOf("1081" to "NO DATA", "ATSI" to "BUS INIT: ...OK"))
        assertEquals(1, Elm327(fake, noLog).connectEcu(0))
        assertEquals(2, fake.sent.count { it == "1081" })
    }

    @Test fun hypothesesMatchRecordedSamples() {
        val idle = "19 19 71 01 45 32 B0 0C D3 00 00 00 7B 03 4E 00 00 45 51 10 18 07 33 00 00 00 A6 0C 44 5E 00 30 00 F9 76 DC 7C 5D 81 30 7E 8E 12"
            .split(" ").map { it.toInt(16) }
        assertEquals(812.0, Kwp.rpmHypothesis(idle)!!, 0.01)
        assertEquals(323.8, Kwp.railHypothesis(idle)!!, 0.01)
        assertTrue("SID901" in Kwp.describe(listOf(0x5A, 0x93, 0x53, 0x49, 0x44, 0x39, 0x30, 0x31)))
    }

    @Test fun consoleBlocksWriteAndControlServices() {
        for (cmd in listOf("14 FF 00", "1400", "04", "3B 01 00", "30 01 07", "31 01", "11 01", "27 01", "34", "2E F1 90", "10 85", "10", "85 02")) {
            assertTrue("deveria bloquear $cmd", Kwp.blockedReason(cmd) != null)
        }
        for (cmd in listOf("10 81", "1081", "21 01", "1A 90", "18 00 FF 00", "3E", "ATRV", "ATZ")) {
            assertEquals("deveria permitir $cmd", null, Kwp.blockedReason(cmd))
        }
    }

    @Test fun keepAliveTimestampIgnoresAtCommands() {
        val elm = Elm327(FakeElm(mapOf("3E" to "7E")), noLog)
        elm.command("ATRV")
        assertEquals(0L, elm.lastEcuTx)
        assertTrue(elm.testerPresent())
        assertTrue(elm.lastEcuTx > 0)
    }

    @Test fun sid901DecodesRealIdleSample() {
        // Teste 2, 01:31:32, marcha lenta com o ponteiro na risca mínima
        val d = "FE 17 71 01 47 30 34 0C CE 00 00 00 4F 03 5A 00 00 47 51 10 18 FF 2E 00 00 00 47 0C 48 5D 00 30 00 D7 7A 2A 7F AF 7D B2 7B B9 12"
            .split(" ").map { it.toInt(16) }
        val c = "03 01 00 00 00 00 01 00 00 00 00 00".split(" ").map { it.toInt(16) }
        val v = Sid901.decode(d, c)!!
        assertEquals(781.0, v.rpm, 0.01)
        assertEquals(314.3, v.railBar, 0.01)
        assertEquals(50, v.coolantC)
        assertEquals(12.875, v.batteryV, 0.001)
        assertEquals(61.42, v.airKgH, 0.001)
        assertEquals(0.0, v.pedalPct, 0.001)
        assertEquals(255, v.secondsRunning)
        assertEquals(true, v.engineRunning)
        assertEquals(true, v.acRequest)
        assertEquals(false, v.acCompressor)
        assertEquals(null, Sid901.decode(d.take(20)))
        // Teste 2, 01:37:09, pisada forte: b10=0x6F b11=0x02 -> 623 = 62,3 %
        val kick = d.toMutableList().also { it[10] = 0x6F; it[11] = 0x02 }
        assertEquals(62.3, Sid901.decode(kick)!!.pedalPct, 0.001)
    }

    @Test fun sniffParsesRequestAndResponseFrames() {
        val req = KwpSniff.parse("82 11 F1 21 01 A6")!!
        assertEquals(SniffDir.TO_ECU, req.dir)
        assertEquals(listOf(0x21, 0x01), req.data)
        assertEquals(true, req.checksumOk)
        assertTrue("readDataByLocalIdentifier" in req.describe())

        val resp = KwpSniff.parse("83 F1 11 7F 21 12 FF")!!
        assertEquals(SniffDir.FROM_ECU, resp.dir)
        assertEquals(listOf(0x7F, 0x21, 0x12), resp.data)
        assertEquals(false, resp.checksumOk)

        val noCs = KwpSniff.parse("81 11 F1 3E")!!
        assertEquals(null, noCs.checksumOk)
        assertTrue("⚠" in KwpSniff.parse("83 11 F1 14 FF 00")!!.describe())
        assertEquals(null, KwpSniff.parse("BUS INIT: ERROR"))
    }

    @Test fun monitorReassemblesLinesAndStopsOnBufferFull() {
        val chunks = ArrayDeque(listOf("ATMA\r82 11 F1 2", "1 01 A6\r", "", "BUFFER FULL\r"))
        val sent = mutableListOf<String>()
        val t = object : ObdTransport {
            override fun write(data: ByteArray) { sent += String(data) }
            override fun read(): ByteArray = (chunks.removeFirstOrNull() ?: "").toByteArray()
            override fun clear() {}
            override fun close() {}
        }
        val lines = mutableListOf<String>()
        val end = Elm327(t, noLog).monitor({ lines += it }, { false })
        assertEquals(Elm327.MonitorEnd.BUFFER_FULL, end)
        assertEquals(listOf("82 11 F1 21 01 A6", "BUFFER FULL"), lines)
        assertEquals(listOf("ATMA\r"), sent)
    }

    @Test fun listenSetupSendsOnlyAtCommands() {
        val fake = FakeElm(mapOf("ATDPN" to "5"))
        assertTrue(Elm327(fake, noLog).setupListen())
        assertTrue(fake.sent.all { Kwp.isAt(it) })
        assertTrue("ATSW00" in fake.sent && "ATSP5" in fake.sent)
    }

    @Test fun dtcDecoding() {
        assertEquals("P0087", Dtcs.code(0x00, 0x87))
        assertEquals("P1234", Dtcs.code(0x12, 0x34))
        assertEquals("U0100", Dtcs.code(0xC1, 0x00))
        assertEquals(emptyList<Dtc>(), Dtcs.parse(listOf(0x58, 0x00)))
        val list = Dtcs.parse(listOf(0x58, 0x02, 0x00, 0x87, 0xE0, 0x12, 0x34, 0x20))!!
        assertEquals(listOf("P0087", "P1234"), list.map { it.code })
        assertTrue("presente agora" in list[0].statusText && "luz" in list[0].statusText)
        assertTrue("registrada" in list[1].statusText)
        assertTrue("rail" in list[0].description)
        assertTrue("fabricante" in list[1].description)
        assertEquals(null, Dtcs.parse(listOf(0x7F, 0x18, 0x11)))
        assertTrue(Dtcs.REQUESTS.all { Kwp.blockedReason(it) == null })
    }
}
