package br.com.bessersoft.trollerobd.obd

enum class SniffDir(val label: String) { TO_ECU("SCN→ECU"), FROM_ECU("ECU→SCN"), UNKNOWN("?") }

/** Um quadro KWP2000 (ISO 14230) como o ELM327 mostra em ATMA com ATH1: formato, [destino, origem], [tamanho], dados, [checksum]. */
data class KwpFrame(
    val raw: List<Int>,
    val target: Int?,
    val source: Int?,
    val data: List<Int>,
    val checksumOk: Boolean?,
) {
    val dir: SniffDir
        get() = when {
            source == 0x11 || target == 0xF1 -> SniffDir.FROM_ECU
            source == 0xF1 || target == 0x11 || target == 0x33 -> SniffDir.TO_ECU
            else -> SniffDir.UNKNOWN
        }

    fun describe(): String = when (dir) {
        SniffDir.FROM_ECU -> Kwp.describe(data)
        else -> KwpSniff.describeRequest(data)
    }
}

object KwpSniff {
    /** Serviços que gravam, apagam ou atuam: marcados no log para ficar claro que foi o scanner que pediu. */
    private val RISKY = setOf(0x04, 0x11, 0x14, 0x27, 0x2E, 0x2F, 0x30, 0x31, 0x34, 0x35, 0x36, 0x37, 0x3B, 0x3D, 0x85)

    private val REQUESTS = mapOf(
        0x10 to "startDiagnosticSession",
        0x11 to "ecuReset",
        0x12 to "readFreezeFrameData",
        0x14 to "clearDiagnosticInformation",
        0x17 to "readStatusOfDTC",
        0x18 to "readDTCByStatus",
        0x1A to "readEcuIdentification",
        0x20 to "stopDiagnosticSession",
        0x21 to "readDataByLocalIdentifier",
        0x22 to "readDataByCommonIdentifier",
        0x23 to "readMemoryByAddress",
        0x27 to "securityAccess",
        0x2C to "dynamicallyDefineLocalId",
        0x2E to "writeDataByCommonIdentifier",
        0x2F to "inputOutputControlByCommonId",
        0x30 to "inputOutputControlByLocalId",
        0x31 to "startRoutineByLocalId",
        0x32 to "stopRoutineByLocalId",
        0x33 to "requestRoutineResults",
        0x34 to "requestDownload",
        0x35 to "requestUpload",
        0x36 to "transferData",
        0x37 to "requestTransferExit",
        0x3B to "writeDataByLocalIdentifier",
        0x3D to "writeMemoryByAddress",
        0x3E to "testerPresent",
        0x81 to "startCommunication",
        0x82 to "stopCommunication",
        0x83 to "accessTimingParameters",
        0x85 to "controlDTCSetting",
    )

    fun describeRequest(data: List<Int>): String {
        val sid = data.firstOrNull() ?: return "(vazio)"
        val name = REQUESTS[sid] ?: "serviço 0x%02X".format(sid)
        val args = if (data.size > 1) " " + Kwp.hex(data.drop(1)) else ""
        return (if (sid in RISKY) "⚠ " else "") + name + args
    }

    /** Interpreta uma linha do ATMA. Devolve null se não tiver bytes em hex. */
    fun parse(line: String): KwpFrame? {
        val tokens = line.trim().split(Regex("\\s+"))
        if (tokens.isEmpty() || tokens.any { !Regex("[0-9A-Fa-f]{2}").matches(it) }) return null
        val b = tokens.map { it.toInt(16) }
        val fmt = b[0]
        var i = 1
        var target: Int? = null
        var source: Int? = null
        if (fmt and 0xC0 != 0) {
            if (b.size < 3) return KwpFrame(b, null, null, b, null)
            target = b[1]
            source = b[2]
            i = 3
        }
        var len = fmt and 0x3F
        if (len == 0) {
            if (b.size <= i) return KwpFrame(b, target, source, emptyList(), null)
            len = b[i]
            i++
        }
        if (b.size < i + len) return KwpFrame(b, target, source, b.drop(i), null)
        val data = b.subList(i, i + len)
        val cs = b.getOrNull(i + len)
        val ok = cs?.let { b.subList(0, i + len).sum() and 0xFF == it }
        return KwpFrame(b, target, source, data, ok)
    }
}
