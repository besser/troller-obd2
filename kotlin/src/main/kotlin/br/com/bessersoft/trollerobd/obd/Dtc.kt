package br.com.bessersoft.trollerobd.obd

/** Código de falha lido pelo serviço 18 (readDTCByStatus) do KWP2000. */
data class Dtc(val code: String, val status: Int) {
    val description: String get() = Dtcs.describe(code)

    /** statusOfDTC do ISO 14230-3: bit 7 = luz acionada, bits 6–5 = estado, bit 4 = teste não concluído. */
    val statusText: String
        get() = buildList {
            add(
                when ((status shr 5) and 0x03) {
                    0 -> "sem falha no momento"
                    1 -> "registrada, não está presente agora"
                    2 -> "intermitente"
                    else -> "presente agora"
                }
            )
            if (status and 0x80 != 0) add("luz de falha acionada")
            if (status and 0x10 != 0) add("teste não concluído")
        }.joinToString(" · ")
}

object Dtcs {
    /**
     * Pedidos de leitura, do mais comum para a SID901 em diante. Todos são o serviço 18 (só leitura);
     * muda só o filtro de status. O grupo FF 00 pede todos os códigos.
     */
    val REQUESTS = listOf("18 00 FF 00", "18 02 FF 00")

    /** Converte os 2 bytes no formato SAE: bits 15–14 = letra, depois 4 dígitos (o primeiro vai de 0 a 3). */
    fun code(hi: Int, lo: Int): String =
        "PCBU"[(hi shr 6) and 0x03] + "%d%X%X%X".format((hi shr 4) and 0x03, hi and 0x0F, lo shr 4, lo and 0x0F)

    /** Resposta `58 N [hi lo status]×N`. Devolve null se não for uma resposta positiva ao 18. */
    fun parse(resp: List<Int>): List<Dtc>? {
        if (resp.size < 2 || resp[0] != 0x58) return null
        val n = resp[1]
        return (0 until n).mapNotNull { i ->
            val o = 2 + i * 3
            if (o + 2 < resp.size) Dtc(code(resp[o], resp[o + 1]), resp[o + 2]) else null
        }
    }

    fun describe(code: String): String = GENERIC[code] ?: when {
        code.length == 5 && code[1] in "13" -> "código específico do fabricante (consulte a tabela da Siemens/MWM)"
        else -> "sem descrição na tabela"
    }

    // Códigos SAE genéricos mais comuns em diesel common rail.
    private val GENERIC = mapOf(
        "P0087" to "Pressão do rail muito baixa",
        "P0088" to "Pressão do rail muito alta",
        "P0089" to "Regulador de pressão de combustível: desempenho",
        "P0093" to "Vazamento de combustível detectado (grande)",
        "P0100" to "Sensor de fluxo de ar (MAF): circuito",
        "P0101" to "Sensor de fluxo de ar (MAF): faixa/desempenho",
        "P0102" to "Sensor de fluxo de ar (MAF): sinal baixo",
        "P0103" to "Sensor de fluxo de ar (MAF): sinal alto",
        "P0105" to "Sensor de pressão absoluta/barométrica: circuito",
        "P0107" to "Sensor de pressão absoluta/barométrica: sinal baixo",
        "P0108" to "Sensor de pressão absoluta/barométrica: sinal alto",
        "P0110" to "Sensor de temperatura do ar de admissão: circuito",
        "P0112" to "Sensor de temperatura do ar de admissão: sinal baixo",
        "P0113" to "Sensor de temperatura do ar de admissão: sinal alto",
        "P0115" to "Sensor de temperatura do motor: circuito",
        "P0116" to "Sensor de temperatura do motor: faixa/desempenho",
        "P0117" to "Sensor de temperatura do motor: sinal baixo",
        "P0118" to "Sensor de temperatura do motor: sinal alto",
        "P0180" to "Sensor de temperatura do combustível: circuito",
        "P0182" to "Sensor de temperatura do combustível: sinal baixo",
        "P0183" to "Sensor de temperatura do combustível: sinal alto",
        "P0190" to "Sensor de pressão do rail: circuito",
        "P0191" to "Sensor de pressão do rail: faixa/desempenho",
        "P0192" to "Sensor de pressão do rail: sinal baixo",
        "P0193" to "Sensor de pressão do rail: sinal alto",
        "P0200" to "Circuito dos injetores",
        "P0201" to "Injetor do cilindro 1: circuito",
        "P0202" to "Injetor do cilindro 2: circuito",
        "P0203" to "Injetor do cilindro 3: circuito",
        "P0204" to "Injetor do cilindro 4: circuito",
        "P0234" to "Sobrepressão do turbo",
        "P0235" to "Sensor de pressão do turbo: circuito",
        "P0237" to "Sensor de pressão do turbo: sinal baixo",
        "P0238" to "Sensor de pressão do turbo: sinal alto",
        "P0299" to "Pressão do turbo baixa",
        "P0335" to "Sensor de rotação (virabrequim): circuito",
        "P0336" to "Sensor de rotação (virabrequim): faixa/desempenho",
        "P0340" to "Sensor de fase (comando de válvulas): circuito",
        "P0341" to "Sensor de fase (comando de válvulas): faixa/desempenho",
        "P0380" to "Velas aquecedoras: circuito",
        "P0400" to "Recirculação de gases (EGR): fluxo",
        "P0401" to "Recirculação de gases (EGR): fluxo insuficiente",
        "P0403" to "Recirculação de gases (EGR): circuito de comando",
        "P0500" to "Sensor de velocidade do veículo",
        "P0560" to "Tensão do sistema (bateria)",
        "P0562" to "Tensão do sistema baixa",
        "P0563" to "Tensão do sistema alta",
        "P0602" to "Módulo de controle: erro de programação",
        "P0603" to "Módulo de controle: memória (KAM)",
        "P0605" to "Módulo de controle: memória ROM",
        "P0606" to "Módulo de controle: processador",
        "P0670" to "Módulo das velas aquecedoras: circuito",
        "P0704" to "Interruptor da embreagem: circuito",
        "P1000" to "Ciclo de diagnóstico OBD não concluído",
        "P2135" to "Sensor do pedal do acelerador: sinais A/B não conferem",
    )
}
