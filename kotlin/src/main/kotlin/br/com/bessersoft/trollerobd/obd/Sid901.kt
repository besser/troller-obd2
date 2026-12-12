package br.com.bessersoft.trollerobd.obd

/**
 * Valores convertidos dos blocos 21 01 (43 bytes) e 21 02 (12 bytes) da SID901.
 * Fórmulas levantadas no Teste 2 (02/12/2026); `sure = false` marca as que ainda são hipótese.
 */
data class Sid901Live(
    val rpm: Double,
    val railBar: Double,
    val coolantC: Int,
    val pedalPct: Double,
    val injection: Int,
    val airKgH: Double,
    val batteryV: Double,
    val intakeC: Int,
    val fuelC: Int,
    val secondsRunning: Int,
    val engineRunning: Boolean?,
    val acRequest: Boolean?,
    val acCompressor: Boolean?,
)

object Sid901 {
    fun decode(d: List<Int>, c: List<Int> = emptyList()): Sid901Live? {
        if (d.size < 43) return null
        fun w(i: Int) = d[i] or (d[i + 1] shl 8)
        return Sid901Live(
            rpm = w(6) / 4.0,
            railBar = w(26) / 10.0,
            coolantC = d[14] - 40,
            // Palavra de 16 bits em décimos de %: só o b10 dá a volta 4 vezes no curso do pedal.
            pedalPct = w(10) / 10.0,
            injection = d[22],
            airKgH = w(0) / 100.0,
            batteryV = d[8] / 16.0,
            intakeC = d[4] - 40,
            fuelC = d[28] - 40,
            secondsRunning = d[21],
            engineRunning = c.getOrNull(0)?.let { it and 0x03 != 0 },
            acRequest = c.getOrNull(1)?.let { it != 0 },
            // c06 ≠ 0 = compressor engatado; c02 é o contrário (os dois alternam com o A/C ligado).
            acCompressor = c.getOrNull(6)?.let { it != 0 },
        )
    }
}
