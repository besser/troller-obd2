#include <unity.h>

#include <cmath>
#include <fstream>
#include <map>
#include <sstream>
#include <string>

#include "dtc.h"
#include "kline.h"
#include "kwp.h"
#include "sid901.h"

static std::vector<uint8_t> hexBytes(const char* s) { return kwp::parseBytes({s}); }

void setUp() {}
void tearDown() {}

static void sid901_real_idle_sample() {
    // Teste 2, 01:31:32, marcha lenta com o ponteiro na risca mínima
    auto d = hexBytes("FE 17 71 01 47 30 34 0C CE 00 00 00 4F 03 5A 00 00 47 51 10 18 FF 2E 00 00 00 47 0C 48 5D 00 30 00 D7 7A 2A 7F AF 7D B2 7B B9 12");
    auto c = hexBytes("03 01 00 00 00 00 01 00 00 00 00 00");
    Sid901Live v;
    TEST_ASSERT_TRUE(sid901Decode(d.data(), d.size(), c.data(), c.size(), v));
    TEST_ASSERT_FLOAT_WITHIN(0.01, 781.0, v.rpm);
    TEST_ASSERT_FLOAT_WITHIN(0.01, 314.3, v.railBar);
    TEST_ASSERT_EQUAL(50, v.coolantC);
    TEST_ASSERT_FLOAT_WITHIN(0.001, 12.875, v.batteryV);
    TEST_ASSERT_FLOAT_WITHIN(0.001, 0.0, v.pedalPct);
    TEST_ASSERT_EQUAL(255, v.secondsRunning);
    TEST_ASSERT_EQUAL(1, v.engineRunning);
    TEST_ASSERT_EQUAL(1, v.acRequest);
    TEST_ASSERT_EQUAL(0, v.acCompressor);
    d[10] = 0x6F;  // pisada forte do Teste 2: b10/b11 = 6F 02 -> 62,3 %
    d[11] = 0x02;
    TEST_ASSERT_TRUE(sid901Decode(d.data(), d.size(), nullptr, 0, v));
    TEST_ASSERT_FLOAT_WITHIN(0.001, 62.3, v.pedalPct);
    TEST_ASSERT_EQUAL(-1, v.engineRunning);
    TEST_ASSERT_FALSE(sid901Decode(d.data(), 20, nullptr, 0, v));
}

static void elm_lines_and_bytes() {
    auto lines = kwp::splitLines("SEARCHING...\r\nBUS INIT: ...OK\r61 01 FE 17\r\r>");
    TEST_ASSERT_EQUAL(3, lines.size());
    auto b = kwp::parseBytes(lines);
    TEST_ASSERT_EQUAL(4, b.size());
    TEST_ASSERT_EQUAL_HEX8(0x61, b[0]);
    TEST_ASSERT_TRUE(kwp::isPositive(b, 0x21, 0x01));
    TEST_ASSERT_FALSE(kwp::isPositive(b, 0x21, 0x02));
    TEST_ASSERT_TRUE(kwp::ecuAnswered(hexBytes("50 81")));
    TEST_ASSERT_TRUE(kwp::ecuAnswered(hexBytes("7F 10 12")));
    TEST_ASSERT_FALSE(kwp::ecuAnswered(hexBytes("7F 10 78")));
    TEST_ASSERT_FALSE(kwp::ecuAnswered({}));
}

static void only_read_requests_are_allowed() {
    for (const char* ok : {"ATZ", "ATSH8111F1", "10 81", "3E", "21 01", "2102", "18 00 FF 00", "18 02 FF 00", "1A 90", "01 00", "010D"})
        TEST_ASSERT_TRUE_MESSAGE(kwp::allowedRequest(ok), ok);
    for (const char* bad : {"14 FF 00", "04", "10 85", "10 92", "11 01", "27 01", "2E 01 00", "30 01", "31 01", "3B 01", "21 90", "18", "85 02", "01 0C", "09 02"})
        TEST_ASSERT_FALSE_MESSAGE(kwp::allowedRequest(bad), bad);
}

static void obd_mode01_speed() {
    auto pids = hexBytes("41 00 BE 1F A8 13");  // 0D = bit 12: byte 1 (1F), máscara 0x08
    TEST_ASSERT_TRUE(kwp::pidSupported(pids, 0x0D));
    TEST_ASSERT_TRUE(kwp::pidSupported(pids, 0x01));
    TEST_ASSERT_FALSE(kwp::pidSupported(pids, 0x02));
    TEST_ASSERT_FALSE(kwp::pidSupported(hexBytes("41 00 BE 17 A8 13"), 0x0D));
    TEST_ASSERT_FALSE(kwp::pidSupported(hexBytes("7F 01 11"), 0x0D));  // modo 01 não suportado
    TEST_ASSERT_EQUAL(72, kwp::vehicleSpeed(hexBytes("41 0D 48")));
    TEST_ASSERT_EQUAL(-1, kwp::vehicleSpeed(hexBytes("7F 01 12")));
}

static void dtc_decoding() {
    TEST_ASSERT_EQUAL_STRING("P0380", dtc::code(0x03, 0x80).c_str());
    TEST_ASSERT_EQUAL_STRING("U0101", dtc::code(0xC1, 0x01).c_str());
    std::vector<Dtc> out;
    TEST_ASSERT_TRUE(dtc::parse(hexBytes("58 02 03 80 E0 01 15 20"), out));
    TEST_ASSERT_EQUAL(2, out.size());
    TEST_ASSERT_EQUAL_STRING("P0380", out[0].code);
    TEST_ASSERT_EQUAL_STRING("Velas aquecedoras: circuito", dtc::describe(out[0].code));
    TEST_ASSERT_EQUAL_STRING("presente agora · luz acesa", dtc::statusText(out[0].status).c_str());
    TEST_ASSERT_EQUAL_STRING("registrada, ausente agora", dtc::statusText(out[1].status).c_str());
    out.clear();
    TEST_ASSERT_TRUE(dtc::parse(hexBytes("58 00"), out));
    TEST_ASSERT_EQUAL(0, out.size());
    TEST_ASSERT_FALSE(dtc::parse(hexBytes("7F 18 11"), out));
}

static void kline_frames() {
    using namespace kline;
    TEST_ASSERT_TRUE((frame({START_COMM}) == std::vector<uint8_t>{0x81, 0x11, 0xF1, 0x81, 0x04}));
    TEST_ASSERT_TRUE((frame(hexToBytes("21 01")) == std::vector<uint8_t>{0x82, 0x11, 0xF1, 0x21, 0x01, 0xA6}));
    TEST_ASSERT_TRUE(hexToBytes("2G").empty());
    TEST_ASSERT_TRUE(hexToBytes("210").empty());
    TEST_ASSERT_EQUAL_STRING("83 F1 11", toHex(std::vector<uint8_t>{0x83, 0xF1, 0x11}.data(), 3).c_str());

    // resposta da central (45 bytes, como o 61 01 real): ida e volta
    std::vector<uint8_t> data(45, 0x5A);
    data[0] = 0x61;
    data[1] = 0x01;
    auto f = frame(data, TESTER, ECU);
    std::vector<uint8_t> p;
    uint8_t t = 0, s = 0;
    TEST_ASSERT_EQUAL(0, parse(f.data(), f.size() - 1, p));  // falta a soma
    TEST_ASSERT_EQUAL((int)f.size(), parse(f.data(), f.size(), p, &t, &s));
    TEST_ASSERT_TRUE(p == data);
    TEST_ASSERT_EQUAL_HEX8(TESTER, t);
    TEST_ASSERT_EQUAL_HEX8(ECU, s);
    f.back() ^= 1;
    TEST_ASSERT_EQUAL(-1, parse(f.data(), f.size(), p));

    // mais de 63 bytes: tamanho num byte extra depois dos endereços
    std::vector<uint8_t> big(70, 1);
    auto fb = frame(big, TESTER, ECU);
    TEST_ASSERT_EQUAL_HEX8(0x80, fb[0]);
    TEST_ASSERT_EQUAL(70, fb[3]);
    TEST_ASSERT_EQUAL((int)fb.size(), parse(fb.data(), fb.size(), p));
    TEST_ASSERT_TRUE(p == big);

    TEST_ASSERT_TRUE(isPending({0x7F, 0x21, 0x78}));
    TEST_ASSERT_FALSE(isPending({0x7F, 0x21, 0x12}));
}

// Linhas "a | b | c" de um arquivo de vetores (vectors/*.txt), sem comentários nem linhas vazias.
static std::vector<std::vector<std::string>> readVectors(const char* name) {
    std::vector<std::vector<std::string>> rows;
    std::ifstream f(std::string(VECTORS_DIR) + "/" + name);
    TEST_ASSERT_TRUE_MESSAGE(f.good(), name);
    std::string line;
    while (std::getline(f, line)) {
        if (line.empty() || line[0] == '#') continue;
        std::vector<std::string> cols;
        std::stringstream ss(line);
        std::string col;
        while (std::getline(ss, col, '|')) {
            size_t a = col.find_first_not_of(' '), b = col.find_last_not_of(' ');
            cols.push_back(a == std::string::npos ? "" : col.substr(a, b - a + 1));
        }
        rows.push_back(cols);
    }
    return rows;
}

static void sid901_shared_vectors() {
    auto rows = readVectors("sid901.txt");
    TEST_ASSERT_TRUE(rows.size() >= 4);
    for (auto& r : rows) {
        TEST_ASSERT_EQUAL_MESSAGE(5, r.size(), r[0].c_str());
        auto d = hexBytes(r[2].c_str());
        std::vector<uint8_t> c;
        if (r[3] != "-") c = hexBytes(r[3].c_str());
        Sid901Live v;
        TEST_ASSERT_TRUE_MESSAGE(sid901Decode(d.data(), d.size(), c.data(), c.size(), v), r[0].c_str());
        std::map<std::string, double> got = {
            {"rpm", v.rpm}, {"railBar", v.railBar}, {"pedalPct", v.pedalPct}, {"airKgH", v.airKgH},
            {"batteryV", v.batteryV}, {"coolantC", v.coolantC}, {"intakeC", v.intakeC}, {"fuelC", v.fuelC},
            {"injection", v.injection}, {"secondsRunning", v.secondsRunning}, {"engineRunning", v.engineRunning},
            {"acRequest", v.acRequest}, {"acCompressor", v.acCompressor}};
        std::stringstream kv(r[4]);
        std::string item;
        int checked = 0;
        while (kv >> item) {
            auto eq = item.find('=');
            std::string key = item.substr(0, eq), msg = r[0] + ": " + key;
            TEST_ASSERT_TRUE_MESSAGE(got.count(key), msg.c_str());
            TEST_ASSERT_FLOAT_WITHIN_MESSAGE(0.01, std::stod(item.substr(eq + 1)), got[key], msg.c_str());
            checked++;
        }
        TEST_ASSERT_TRUE(checked >= 10);
        if (c.empty()) TEST_ASSERT_EQUAL_MESSAGE(-1, v.engineRunning, r[0].c_str());
    }
}

static void dtc_shared_vectors() {
    auto rows = readVectors("dtc.txt");
    TEST_ASSERT_TRUE(rows.size() >= 3);
    for (auto& r : rows) {
        std::vector<Dtc> out;
        bool ok = dtc::parse(hexBytes(r[1].c_str()), out);
        if (r[2] == "ERRO") {
            TEST_ASSERT_FALSE_MESSAGE(ok, r[0].c_str());
            continue;
        }
        TEST_ASSERT_TRUE_MESSAGE(ok, r[0].c_str());
        std::string got;
        char buf[16];
        for (auto& e : out) {
            snprintf(buf, sizeof buf, "%s%s:%02X", got.empty() ? "" : " ", e.code, e.status);
            got += buf;
        }
        TEST_ASSERT_EQUAL_STRING_MESSAGE(r[2] == "-" ? "" : r[2].c_str(), got.c_str(), r[0].c_str());
    }
}

int main() {
    UNITY_BEGIN();
    RUN_TEST(sid901_shared_vectors);
    RUN_TEST(dtc_shared_vectors);
    RUN_TEST(sid901_real_idle_sample);
    RUN_TEST(elm_lines_and_bytes);
    RUN_TEST(only_read_requests_are_allowed);
    RUN_TEST(obd_mode01_speed);
    RUN_TEST(dtc_decoding);
    RUN_TEST(kline_frames);
    return UNITY_END();
}
