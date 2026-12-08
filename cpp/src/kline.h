#pragma once
// Quadros KWP2000 na linha K (ISO 14230), para falar com a central sem o ELM327.
// Quadro: formato (0x80 | tamanho), destino, origem, dados, soma. Tamanho > 63 vai num byte extra.
#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace kline {

constexpr uint8_t ECU = 0x11;     // central do motor (o mesmo destino do ATSH8111F1)
constexpr uint8_t TESTER = 0xF1;  // o testador (quem consulta)
constexpr uint8_t START_COMM = 0x81;

/** "2101" ou "21 01" → {0x21, 0x01}; vazio se não for hexadecimal com número par de dígitos. */
std::vector<uint8_t> hexToBytes(const std::string& s);

/** Bytes em hexadecimal separados por espaço ("83 F1 11"). */
std::string toHex(const uint8_t* d, size_t n);

/** Monta o quadro com endereços e soma de verificação. */
std::vector<uint8_t> frame(const std::vector<uint8_t>& data, uint8_t target = ECU, uint8_t source = TESTER);

/**
 * Tenta ler um quadro no começo de `buf`. Devolve 0 se ainda faltam bytes, -1 se o começo não forma
 * um quadro válido (formato ou soma errados) e, se deu certo, quantos bytes o quadro ocupa. Os dados
 * vão em `payload`; destino e origem, se pedidos, em `target`/`source`.
 */
int parse(const uint8_t* buf, size_t n, std::vector<uint8_t>& payload, uint8_t* target = nullptr,
          uint8_t* source = nullptr);

/** 7F xx 78: a central pediu mais tempo (responsePending); a resposta de verdade vem depois. */
bool isPending(const std::vector<uint8_t>& payload);

}  // namespace kline
