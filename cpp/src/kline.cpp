#include "kline.h"

#include <cstdio>

namespace kline {

static int hexVal(char c) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'A' && c <= 'F') return c - 'A' + 10;
    if (c >= 'a' && c <= 'f') return c - 'a' + 10;
    return -1;
}

std::vector<uint8_t> hexToBytes(const std::string& s) {
    std::vector<uint8_t> out;
    int hi = -1;
    for (char c : s) {
        if (c == ' ') continue;
        int v = hexVal(c);
        if (v < 0) return {};
        if (hi < 0) {
            hi = v;
        } else {
            out.push_back((uint8_t)(hi << 4 | v));
            hi = -1;
        }
    }
    if (hi >= 0) return {};
    return out;
}

std::string toHex(const uint8_t* d, size_t n) {
    std::string out;
    char b[4];
    for (size_t i = 0; i < n; i++) {
        snprintf(b, sizeof b, i ? " %02X" : "%02X", d[i]);
        out += b;
    }
    return out;
}

std::vector<uint8_t> frame(const std::vector<uint8_t>& data, uint8_t target, uint8_t source) {
    std::vector<uint8_t> f;
    if (data.size() < 64) {
        f.push_back((uint8_t)(0x80 | data.size()));
        f.push_back(target);
        f.push_back(source);
    } else {
        f.push_back(0x80);
        f.push_back(target);
        f.push_back(source);
        f.push_back((uint8_t)data.size());
    }
    f.insert(f.end(), data.begin(), data.end());
    uint8_t sum = 0;
    for (uint8_t b : f) sum += b;
    f.push_back(sum);
    return f;
}

int parse(const uint8_t* buf, size_t n, std::vector<uint8_t>& payload, uint8_t* target, uint8_t* source) {
    if (n < 1) return 0;
    const uint8_t fmt = buf[0];
    const bool addr = fmt & 0x80;
    if ((fmt & 0xC0) == 0x40) return -1;  // modo de endereço reservado (CARB)
    size_t idx = 1 + (addr ? 2 : 0);
    size_t len = fmt & 0x3F;
    if (len == 0) {
        if (n <= idx) return 0;
        len = buf[idx++];
        if (len == 0) return -1;
    }
    const size_t total = idx + len + 1;
    if (n < total) return 0;
    uint8_t sum = 0;
    for (size_t i = 0; i < total - 1; i++) sum += buf[i];
    if (sum != buf[total - 1]) return -1;
    if (target) *target = addr ? buf[1] : 0;
    if (source) *source = addr ? buf[2] : 0;
    payload.assign(buf + idx, buf + idx + len);
    return (int)total;
}

bool isPending(const std::vector<uint8_t>& p) { return p.size() >= 3 && p[0] == 0x7F && p[2] == 0x78; }

}  // namespace kline
