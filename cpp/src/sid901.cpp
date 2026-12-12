#include "sid901.h"

bool sid901Decode(const uint8_t* d, size_t n, const uint8_t* c, size_t cn, Sid901Live& v) {
    if (!d || n < 43) return false;
    auto w = [d](int i) { return (int)d[i] | ((int)d[i + 1] << 8); };
    v.rpm = w(6) / 4.0f;
    v.railBar = w(26) / 10.0f;
    v.pedalPct = w(10) / 10.0f;  // palavra de 16 bits em décimos de %
    v.airKgH = w(0) / 100.0f;
    v.batteryV = d[8] / 16.0f;
    v.coolantC = d[14] - 40;
    v.injection = d[22];
    v.intakeC = d[4] - 40;
    v.fuelC = d[28] - 40;
    v.secondsRunning = d[21];
    v.engineRunning = (c && cn > 0) ? ((c[0] & 0x03) != 0) : -1;
    v.acRequest = (c && cn > 1) ? (c[1] != 0) : -1;
    // c06 ≠ 0 = compressor engatado; c02 é o contrário (os dois alternam com o A/C ligado). Visto no carro em 12/12.
    v.acCompressor = (c && cn > 6) ? (c[6] != 0) : -1;
    return true;
}
