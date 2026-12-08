package br.com.bessersoft.trollerobd.obd

import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

interface ObdTransport {
    fun write(data: ByteArray)

    /** Devolve o que chegou em até ~50 ms (vazio se nada chegou). Lança IOException se a conexão caiu. */
    fun read(): ByteArray
    fun clear()
    fun close()
}

enum class LogKind { TX, RX, INFO, ERROR }

fun interface ObdLog {
    fun log(kind: LogKind, text: String, polling: Boolean)
}

data class ConnectMethod(val name: String, val commands: List<String>, val slowInit: Boolean)

/** Constantes e decodificação do KWP2000 (ISO 14230) usado pela SID901. */
object Kwp {
    const val HEADER = "ATSH8111F1" // formato 0x81 (físico), destino 0x11 (ECU motor), origem 0xF1 (tester)
    const val START_DIAG_SESSION = "1081"
    const val TESTER_PRESENT = "3E"
    private const val NRC_RESPONSE_PENDING = 0x78

    val METHODS = listOf(
        ConnectMethod("ISO 14230 fast init 10400 bd + 10 81", listOf("ATSP5", "ATAL", "ATIB10"), slowInit = false),
        ConnectMethod("ISO 14230 slow init 5 baud, endereço 0x11", listOf("ATSP4", "ATAL", "ATKW0", "ATIIA11", "ATSTFF"), slowInit = true),
        ConnectMethod("ISO 14230 slow init 5 baud, endereço 0x33", listOf("ATSP4", "ATAL", "ATKW0", "ATIIA33", "ATSTFF"), slowInit = true),
    )

    val NRC = mapOf(
        0x10 to "generalReject",
        0x11 to "serviceNotSupported",
        0x12 to "subFunctionNotSupported/invalidFormat",
        0x21 to "busyRepeatRequest",
        0x22 to "conditionsNotCorrect",
        0x31 to "requestOutOfRange",
        0x33 to "securityAccessDenied",
        0x35 to "invalidKey",
        0x78 to "responsePending",
        0x80 to "serviceNotSupportedInActiveSession",
    )

    private val HEX_LINE = Regex("^(?:[0-9A-F]{2})+$")
    private val VALID_INPUT = Regex("^(AT[ -~]*|[0-9A-F ]+)$")

    /** Junta os bytes de todas as linhas que são hex puro (descarta SEARCHING..., OK, BUS INIT etc.). */
    fun parseBytes(lines: List<String>): List<Int> = lines.flatMap { line ->
        val s = line.replace(" ", "").uppercase()
        if (HEX_LINE.matches(s)) s.chunked(2).map { it.toInt(16) } else emptyList()
    }

    /** Critério de sucesso do `10 81`: resposta positiva 0x50, ou 7F com NRC diferente de 0x78. */
    fun ecuAnswered(data: List<Int>): Boolean {
        if (data.isEmpty()) return false
        if (0x50 in data) return true
        val i = data.indexOf(0x7F)
        return i >= 0 && i + 2 < data.size && data[i + 2] != NRC_RESPONSE_PENDING
    }

    fun describe(data: List<Int>): String = when {
        data.size >= 3 && data[0] == 0x7F ->
            "negativa: serviço 0x%02X, NRC 0x%02X %s".format(data[1], data[2], NRC[data[2]] ?: "").trimEnd()
        data.isNotEmpty() -> "positiva para o serviço 0x%02X".format((data[0] - 0x40) and 0xFF) +
            (ascii(data.drop(2))?.let { " | ASCII: \"$it\"" } ?: "")
        else -> "sem dados"
    }

    private fun ascii(d: List<Int>): String? =
        d.takeIf { it.isNotEmpty() && it.all { b -> b in 0x20..0x7E } }
            ?.joinToString("") { it.toChar().toString() }?.trimEnd()?.ifEmpty { null }

    /** Palavra de 16 bits little-endian a partir do índice [i] dos dados do `21 01` (sem o `61 01`). */
    fun word(d: List<Int>, i: Int): Int? = if (i + 1 < d.size) d[i] or (d[i + 1] shl 8) else null

    /** Hipótese (teste de 02/12/2026): bytes 6–7 LE / 4 = rotação. 812 rpm em marcha lenta, 2042 acelerado. */
    fun rpmHypothesis(d: List<Int>): Double? = word(d, 6)?.let { it / 4.0 }

    /** Hipótese: bytes 26–27 LE / 10 = pressão do rail em bar (324 em marcha lenta, 462 acelerado). */
    fun railHypothesis(d: List<Int>): Double? = word(d, 26)?.let { it / 10.0 }

    fun hex(data: List<Int>): String = data.joinToString(" ") { "%02X".format(it) }

    fun isValidInput(cmd: String): Boolean = VALID_INPUT.matches(cmd.trim().uppercase())

    /** Serviços que gravam, apagam, acionam ou reprogramam a ECU. O Console recusa enviá-los. */
    private val BLOCKED_SERVICES = mapOf(
        0x04 to "apaga códigos de falha (OBD modo 04)",
        0x08 to "aciona componentes (OBD modo 08)",
        0x11 to "reinicia a ECU",
        0x14 to "apaga códigos de falha",
        0x27 to "acesso de segurança",
        0x28 to "liga/desliga a comunicação da ECU",
        0x2E to "grava dados",
        0x2F to "aciona componentes",
        0x30 to "aciona componentes",
        0x31 to "executa rotinas internas",
        0x34 to "reprogramação",
        0x35 to "reprogramação",
        0x36 to "reprogramação",
        0x37 to "reprogramação",
        0x3B to "grava dados",
        0x3D to "grava memória",
        0x85 to "liga/desliga o registro de falhas",
    )

    /** Motivo do bloqueio, ou null se o comando é permitido. Comandos AT só falam com o adaptador. */
    fun blockedReason(cmd: String): String? {
        val s = cmd.replace(" ", "").uppercase()
        if (s.startsWith("AT") || s.length < 2) return null
        val sid = s.take(2).toIntOrNull(16) ?: return null
        if (sid == 0x10) return if (s.drop(2).take(2) == "81") null else "troca de sessão (só a padrão, 10 81, é permitida)"
        return BLOCKED_SERVICES[sid]
    }

    fun isAt(cmd: String): Boolean = cmd.trim().uppercase().startsWith("AT")
}

/**
 * Escuta: eco e quebras desligados, espaços e cabeçalhos ligados (para ver destino/origem e o checksum),
 * quadros longos aceitos, protocolo fixo ISO 14230 (5) sem busca automática (a busca transmitiria)
 * e sem mensagens de "acordar" (ATSW00).
 */
val LISTEN_SETUP = listOf("ATE0", "ATL0", "ATS1", "ATH1", "ATAL", "ATSW00", "ATSP5")

class Elm327(private val transport: ObdTransport, private val log: ObdLog) {
    private val lock = ReentrantLock()

    @Volatile var cancelled = false

    /** Horário do último pedido que vai para a ECU (não conta comandos AT, que ficam no adaptador). */
    @Volatile var lastEcuTx = 0L
        private set

    /** Envia `cmd\r` e lê até o prompt `>` ou o timeout. Devolve as linhas não vazias. */
    fun command(cmd: String, timeoutMs: Long = 2000, polling: Boolean = false): List<String> = lock.withLock {
        val c = cmd.trim()
        transport.clear()
        log.log(LogKind.TX, c, polling)
        transport.write("$c\r".toByteArray(Charsets.US_ASCII))
        val start = System.currentTimeMillis()
        if (!Kwp.isAt(c)) lastEcuTx = start
        val buf = StringBuilder()
        while (System.currentTimeMillis() - start < timeoutMs && !cancelled) {
            val data = transport.read()
            if (data.isNotEmpty()) buf.append(String(data, Charsets.ISO_8859_1))
            if (buf.endsWith(">")) break
        }
        val lines = buf.toString().replace(">", "").replace("\n", "\r")
            .split("\r").map { it.trim() }.filter { it.isNotEmpty() }
        val ms = System.currentTimeMillis() - start
        log.log(LogKind.RX, "($ms ms) " + if (lines.isEmpty()) "(sem resposta)" else lines.joinToString(" | "), polling)
        lines
    }

    fun request(hexCmd: String, timeoutMs: Long = 2000, polling: Boolean = false): List<Int> =
        Kwp.parseBytes(command(hexCmd, timeoutMs, polling))

    fun identify(): String? {
        val lines = command("ATZ", 4000).toMutableList()
        command("ATE0", 2000)
        lines += command("ATI", 2000)
        lines.firstOrNull { "ELM" in it.uppercase() || "LINK" in it.uppercase() }?.let { return it }
        return lines.firstOrNull { it.uppercase() !in setOf("ATZ", "ATI", "OK", "?", "ATE0") }
    }

    fun voltage(polling: Boolean = false): Double? {
        val m = Regex("""(\d+(?:[.,]\d+)?)""").find(command("ATRV", 1500, polling).joinToString(" "))
        return m?.groupValues?.get(1)?.replace(",", ".")?.toDoubleOrNull()
    }

    /** Testa as 3 formas, começando pela preferida. Devolve o índice que funcionou ou -1. */
    fun connectEcu(preferred: Int, onTry: (Int) -> Unit = {}): Int {
        val n = Kwp.METHODS.size
        val start = preferred.coerceIn(0, n - 1)
        for (i in 0 until n) {
            val idx = (start + i) % n
            if (cancelled) return -1
            onTry(idx)
            val method = Kwp.METHODS[idx]
            command("ATPC", 1500)
            (method.commands + Kwp.HEADER).forEach { command(it, 2500) }
            if (method.slowInit) {
                // Exige o "OK" do BUS INIT; só a ausência de ERROR/UNABLE não basta.
                val resp = command("ATSI", 8000).joinToString(" ").uppercase()
                if ("OK" in resp && "ERROR" !in resp && "UNABLE" !in resp) return idx
            } else {
                repeat(2) {
                    if (Kwp.ecuAnswered(request(Kwp.START_DIAG_SESSION, 6000))) return idx
                }
            }
        }
        return -1
    }

    fun testerPresent(polling: Boolean = false): Boolean = 0x7E in request(Kwp.TESTER_PRESENT, 2000, polling)

    /**
     * Configura o adaptador só para ouvir a linha K. Todos são comandos AT (ficam no adaptador):
     * nada aqui inicializa o barramento nem manda bytes para a ECU.
     */
    fun setupListen(): Boolean {
        for (c in LISTEN_SETUP) command(c, 2000)
        return command("ATDPN", 2000).any { it.trim().trimStart('A').startsWith("5") }
    }

    enum class MonitorEnd { STOPPED, BUFFER_FULL, PROMPT, UNSUPPORTED }

    /**
     * ATMA: devolve cada linha recebida em [onLine] até [shouldStop]. Para sair, manda um `\r`
     * (qualquer caractere encerra o monitoramento do ELM327) e espera o prompt.
     */
    fun monitor(onLine: (String) -> Unit, shouldStop: () -> Boolean): MonitorEnd = lock.withLock {
        transport.clear()
        log.log(LogKind.TX, "ATMA", false)
        transport.write("ATMA\r".toByteArray(Charsets.US_ASCII))
        val buf = StringBuilder()
        var gotLine = false
        while (true) {
            if (shouldStop() || cancelled) {
                try {
                    transport.write("\r".toByteArray(Charsets.US_ASCII))
                    val t0 = System.currentTimeMillis()
                    while (System.currentTimeMillis() - t0 < 1000 && !String(transport.read(), Charsets.ISO_8859_1).contains('>')) Unit
                } catch (_: Exception) {}
                return MonitorEnd.STOPPED
            }
            val data = transport.read()
            if (data.isEmpty()) continue
            buf.append(String(data, Charsets.ISO_8859_1).replace('\n', '\r'))
            while (true) {
                val cut = buf.indexOfFirst { it == '\r' || it == '>' }
                if (cut < 0) break
                val ch = buf[cut]
                val line = buf.substring(0, cut).trim()
                buf.delete(0, cut + 1)
                when {
                    line.isEmpty() || line.equals("ATMA", ignoreCase = true) -> Unit
                    line == "?" && !gotLine -> return MonitorEnd.UNSUPPORTED
                    line.contains("BUFFER FULL", ignoreCase = true) -> { onLine(line); return MonitorEnd.BUFFER_FULL }
                    else -> { gotLine = true; onLine(line) }
                }
                if (ch == '>') return MonitorEnd.PROMPT
            }
        }
        @Suppress("UNREACHABLE_CODE")
        MonitorEnd.STOPPED
    }
}
