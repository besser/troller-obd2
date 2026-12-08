#pragma once
// KWP2000 (ISO 14230) pela SID901 através do ELM327: utilidades sem dependência de Arduino.
#include <cstdint>
#include <string>
#include <vector>

namespace kwp {

constexpr const char* HEADER = "ATSH8111F1";  // formato 0x81, destino 0x11 (motor), origem 0xF1 (tester)

struct ConnectMethod {
    const char* name;
    const char* const* commands;
    int count;
    bool slowInit;
};
extern const ConnectMethod METHODS[3];

/** Quebra a resposta do ELM327 em linhas não vazias (sem o prompt '>'). */
std::vector<std::string> splitLines(const std::string& raw);

/** Junta os bytes das linhas que são só hex (descarta SEARCHING..., OK, BUS INIT etc.). */
std::vector<uint8_t> parseBytes(const std::vector<std::string>& lines);

/** Critério do 10 81: resposta positiva 0x50, ou 7F com NRC diferente de 0x78 (responsePending). */
bool ecuAnswered(const std::vector<uint8_t>& d);

/**
 * Lista branca: só comandos AT e as leituras (10 81, 3E, 1A xx, 21 01/02, 18 00/02 FF 00, 01 00, 01 0D).
 * Nada que grave, apague, acione ou troque de sessão chega à central.
 */
bool allowedRequest(const std::string& cmd);

/** Resposta positiva ao serviço `sid` (sid + 0x40), opcionalmente com o identificador local `lid`. */
bool isPositive(const std::vector<uint8_t>& d, uint8_t sid, int lid = -1);

/** Resposta ao 01 00 (41 00 + 4 bytes de mapa) lista o PID (1 a 0x20) como suportado. */
bool pidSupported(const std::vector<uint8_t>& r, uint8_t pid);

/** Velocidade em km/h da resposta ao 01 0D (41 0D vv), ou -1. */
int vehicleSpeed(const std::vector<uint8_t>& r);

}  // namespace kwp
