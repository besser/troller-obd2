#include "dtc.h"

#include <cstdio>
#include <cstring>

namespace dtc {

const char* const REQUESTS[2] = {"18 00 FF 00", "18 02 FF 00"};

std::string code(uint8_t hi, uint8_t lo) {
    char buf[6];
    std::snprintf(buf, sizeof buf, "%c%d%X%X%X", "PCBU"[(hi >> 6) & 3], (hi >> 4) & 3, hi & 0x0F, lo >> 4, lo & 0x0F);
    return buf;
}

bool parse(const std::vector<uint8_t>& r, std::vector<Dtc>& out) {
    if (r.size() < 2 || r[0] != 0x58) return false;
    unsigned n = r[1];
    for (unsigned i = 0; i < n; i++) {
        size_t o = 2 + i * 3;
        if (o + 2 >= r.size()) break;
        Dtc d{};
        std::strncpy(d.code, code(r[o], r[o + 1]).c_str(), sizeof d.code - 1);
        d.status = r[o + 2];
        out.push_back(d);
    }
    return true;
}

struct Entry {
    const char* code;
    const char* text;
};

// Códigos SAE genéricos mais comuns em diesel common rail.
static const Entry GENERIC[] = {
    {"P0087", "Pressão do rail muito baixa"},
    {"P0088", "Pressão do rail muito alta"},
    {"P0089", "Regulador de pressão do combustível: desempenho"},
    {"P0093", "Vazamento de combustível (grande)"},
    {"P0100", "Sensor de fluxo de ar: circuito"},
    {"P0101", "Sensor de fluxo de ar: faixa/desempenho"},
    {"P0102", "Sensor de fluxo de ar: sinal baixo"},
    {"P0103", "Sensor de fluxo de ar: sinal alto"},
    {"P0105", "Sensor de pressão absoluta: circuito"},
    {"P0107", "Sensor de pressão absoluta: sinal baixo"},
    {"P0108", "Sensor de pressão absoluta: sinal alto"},
    {"P0110", "Sensor de temp. do ar de admissão: circuito"},
    {"P0112", "Sensor de temp. do ar de admissão: sinal baixo"},
    {"P0113", "Sensor de temp. do ar de admissão: sinal alto"},
    {"P0115", "Sensor de temp. do motor: circuito"},
    {"P0116", "Sensor de temp. do motor: faixa/desempenho"},
    {"P0117", "Sensor de temp. do motor: sinal baixo"},
    {"P0118", "Sensor de temp. do motor: sinal alto"},
    {"P0180", "Sensor de temp. do combustível: circuito"},
    {"P0182", "Sensor de temp. do combustível: sinal baixo"},
    {"P0183", "Sensor de temp. do combustível: sinal alto"},
    {"P0190", "Sensor de pressão do rail: circuito"},
    {"P0191", "Sensor de pressão do rail: faixa/desempenho"},
    {"P0192", "Sensor de pressão do rail: sinal baixo"},
    {"P0193", "Sensor de pressão do rail: sinal alto"},
    {"P0200", "Circuito dos injetores"},
    {"P0201", "Injetor do cilindro 1: circuito"},
    {"P0202", "Injetor do cilindro 2: circuito"},
    {"P0203", "Injetor do cilindro 3: circuito"},
    {"P0204", "Injetor do cilindro 4: circuito"},
    {"P0234", "Sobrepressão do turbo"},
    {"P0235", "Sensor de pressão do turbo: circuito"},
    {"P0237", "Sensor de pressão do turbo: sinal baixo"},
    {"P0238", "Sensor de pressão do turbo: sinal alto"},
    {"P0299", "Pressão do turbo baixa"},
    {"P0335", "Sensor de rotação: circuito"},
    {"P0336", "Sensor de rotação: faixa/desempenho"},
    {"P0340", "Sensor de fase: circuito"},
    {"P0341", "Sensor de fase: faixa/desempenho"},
    {"P0380", "Velas aquecedoras: circuito"},
    {"P0400", "EGR: fluxo"},
    {"P0401", "EGR: fluxo insuficiente"},
    {"P0403", "EGR: circuito de comando"},
    {"P0500", "Sensor de velocidade do veículo"},
    {"P0560", "Tensão do sistema (bateria)"},
    {"P0562", "Tensão do sistema baixa"},
    {"P0563", "Tensão do sistema alta"},
    {"P0602", "Central: erro de programação"},
    {"P0603", "Central: memória (KAM)"},
    {"P0605", "Central: memória ROM"},
    {"P0606", "Central: processador"},
    {"P0670", "Módulo das velas: circuito"},
    {"P0704", "Interruptor da embreagem: circuito"},
    {"P1000", "Ciclo de diagnóstico não concluído"},
    {"P2135", "Pedal do acelerador: sinais A/B não conferem"},
};

const char* describe(const char* c) {
    for (const auto& e : GENERIC)
        if (std::strcmp(e.code, c) == 0) return e.text;
    if (std::strlen(c) == 5 && (c[1] == '1' || c[1] == '3')) return "Código do fabricante (tabela Siemens/MWM)";
    return "Sem descrição na tabela";
}

std::string statusText(uint8_t s) {
    static const char* const STATE[] = {"sem falha agora", "registrada, ausente agora", "intermitente", "presente agora"};
    std::string t = STATE[(s >> 5) & 3];
    if (s & 0x80) t += " · luz acesa";
    return t;
}

}  // namespace dtc
