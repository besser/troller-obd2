#pragma once
// Códigos de falha pelo serviço 18 (readDTCByStatus) do KWP2000. Só leitura.
#include <cstdint>
#include <string>
#include <vector>

struct Dtc {
    char code[6];  // ex.: "P0380"
    uint8_t status;
};

namespace dtc {
extern const char* const REQUESTS[2];  // "18 00 FF 00", "18 02 FF 00"

std::string code(uint8_t hi, uint8_t lo);
/** Resposta `58 N [hi lo status]×N`. Devolve false se não for resposta positiva ao 18. */
bool parse(const std::vector<uint8_t>& resp, std::vector<Dtc>& out);
const char* describe(const char* code);
/** statusOfDTC (ISO 14230-3) em texto curto. */
std::string statusText(uint8_t status);
}  // namespace dtc
