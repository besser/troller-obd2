#include "kwp.h"

#include <cctype>

namespace kwp {

static const char* const FAST[] = {"ATSP5", "ATAL", "ATIB10"};
static const char* const SLOW11[] = {"ATSP4", "ATAL", "ATKW0", "ATIIA11", "ATSTFF"};
static const char* const SLOW33[] = {"ATSP4", "ATAL", "ATKW0", "ATIIA33", "ATSTFF"};

const ConnectMethod METHODS[3] = {
    {"fast init 10400 bd + 10 81", FAST, 3, false},
    {"slow init 5 baud, 0x11", SLOW11, 5, true},
    {"slow init 5 baud, 0x33", SLOW33, 5, true},
};

std::vector<std::string> splitLines(const std::string& raw) {
    std::vector<std::string> out;
    std::string cur;
    auto flush = [&] {
        size_t a = cur.find_first_not_of(" \t");
        size_t b = cur.find_last_not_of(" \t");
        if (a != std::string::npos) out.push_back(cur.substr(a, b - a + 1));
        cur.clear();
    };
    for (char ch : raw) {
        if (ch == '\r' || ch == '\n') flush();
        else if (ch != '>') cur += ch;
    }
    flush();
    return out;
}

static int hexVal(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    c = (char)std::toupper((unsigned char)c);
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    return -1;
}

std::vector<uint8_t> parseBytes(const std::vector<std::string>& lines) {
    std::vector<uint8_t> out;
    for (const auto& line : lines) {
        std::string s;
        bool ok = true;
        for (char c : line) {
            if (c == ' ') continue;
            if (hexVal(c) < 0) { ok = false; break; }
            s += c;
        }
        if (!ok || s.empty() || s.size() % 2) continue;
        for (size_t i = 0; i < s.size(); i += 2) out.push_back((uint8_t)(hexVal(s[i]) * 16 + hexVal(s[i + 1])));
    }
    return out;
}

bool ecuAnswered(const std::vector<uint8_t>& d) {
    for (size_t i = 0; i < d.size(); i++) {
        if (d[i] == 0x50) return true;
        if (d[i] == 0x7F && i + 2 < d.size() && d[i + 2] != 0x78) return true;
    }
    return false;
}

static std::string normalize(const std::string& cmd) {
    std::string s;
    for (char c : cmd) if (c != ' ') s += (char)std::toupper((unsigned char)c);
    return s;
}

bool allowedRequest(const std::string& cmd) {
    std::string s = normalize(cmd);
    if (s.size() >= 2 && s[0] == 'A' && s[1] == 'T') return true;
    if (s == "1081" || s == "3E" || s == "2101" || s == "2102" || s == "1800FF00" || s == "1802FF00") return true;
    // OBD2 padrão, modo 01 (só leitura): lista de PIDs e velocidade do veículo
    if (s == "0100" || s == "010D") return true;
    // 1A xx: identificação da central (só leitura)
    return s.size() == 4 && s[0] == '1' && s[1] == 'A' && hexVal(s[2]) >= 0 && hexVal(s[3]) >= 0;
}

bool isPositive(const std::vector<uint8_t>& d, uint8_t sid, int lid) {
    if (d.empty() || d[0] != (uint8_t)(sid + 0x40)) return false;
    return lid < 0 || (d.size() > 1 && d[1] == (uint8_t)lid);
}

bool pidSupported(const std::vector<uint8_t>& r, uint8_t pid) {
    if (pid < 1 || pid > 0x20 || !isPositive(r, 0x01, 0x00) || r.size() < 6) return false;
    int bit = pid - 1;
    return r[2 + bit / 8] & (0x80 >> (bit % 8));
}

int vehicleSpeed(const std::vector<uint8_t>& r) {
    if (!isPositive(r, 0x01, 0x0D) || r.size() < 3) return -1;
    return r[2];
}

}  // namespace kwp
