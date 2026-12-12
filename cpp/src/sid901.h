#pragma once
// Valores dos blocos 21 01 (43 bytes) e 21 02 (12 bytes) da Siemens VDO SID901 (Troller 3.0).
// Fórmulas e confiança de cada uma: README.md, seção "Bloco 21 01".
#include <cstddef>
#include <cstdint>

struct Sid901Live {
    float rpm = 0;
    float railBar = 0;
    float pedalPct = 0;
    float airKgH = 0;    // hipótese
    float batteryV = 0;  // medida na central: ~0,3 V abaixo do borne
    int coolantC = 0;
    int injection = 0;  // bruto, escala desconhecida
    int intakeC = 0;    // hipótese
    int fuelC = 0;      // hipótese
    int secondsRunning = 0;
    int8_t engineRunning = -1;  // -1 = sem o bloco 21 02
    int8_t acRequest = -1;
    int8_t acCompressor = -1;  // embreagem do compressor engatada (c06)
};

/** `d` = dados do 21 01 sem o `61 01`; `c` = dados do 21 02 sem o `61 02` (pode ser vazio). */
bool sid901Decode(const uint8_t* d, size_t n, const uint8_t* c, size_t cn, Sid901Live& out);
