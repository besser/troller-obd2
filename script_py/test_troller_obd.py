import unittest

import troller_obd as t


class FakeElm:
    """Simula um ELM327: responde de um dicionário comando -> texto (ou lista de textos, um por chamada)."""

    def __init__(self, responses):
        self.responses = responses
        self.sent = []
        self.pending = b""

    def write(self, data):
        cmd = data.decode().strip()
        self.sent.append(cmd)
        resp = self.responses.get(cmd, "OK")
        if isinstance(resp, list):
            resp = resp.pop(0) if len(resp) > 1 else resp[0]
        self.pending = (resp + "\r\r>").encode()

    def read(self):
        data, self.pending = self.pending, b""
        return data

    def clear(self):
        self.pending = b""

    def close(self):
        pass


class ParseTests(unittest.TestCase):
    def test_parse_bytes_ignores_non_hex_lines(self):
        self.assertEqual(t.parse_bytes(["SEARCHING...", "50 81", "BUS INIT: OK", "7e"]), [0x50, 0x81, 0x7E])

    def test_ecu_answered(self):
        self.assertTrue(t.ecu_answered([0x50, 0x81]))
        self.assertTrue(t.ecu_answered([0x7F, 0x10, 0x12]))
        self.assertFalse(t.ecu_answered([0x7F, 0x10, 0x78]))
        self.assertFalse(t.ecu_answered([]))

    def test_describe_response(self):
        self.assertIn("serviceNotSupported", t.describe_response([0x7F, 0x21, 0x11]))
        self.assertIn("0x21", t.describe_response([0x61, 0x01, 0x00]))


class ElmTests(unittest.TestCase):
    def test_identify_and_voltage(self):
        elm = t.Elm327(FakeElm({"ATZ": "ELM327 v1.5", "ATRV": "12,6V"}))
        self.assertEqual(elm.identify(), "ELM327 v1.5")
        self.assertEqual(elm.voltage(), 12.6)

    def test_fast_init_success(self):
        fake = FakeElm({"1081": "50 81"})
        self.assertEqual(t.Elm327(fake).connect_ecu(0), 0)
        self.assertEqual(fake.sent, ["ATPC", "ATSP5", "ATAL", "ATIB10", "ATSH8111F1", "1081"])

    def test_falls_back_to_slow_init_0x11(self):
        fake = FakeElm({"1081": "NO DATA", "ATSI": "BUS INIT: ...OK"})
        self.assertEqual(t.Elm327(fake).connect_ecu(0), 1)
        self.assertEqual(fake.sent.count("1081"), 2)
        self.assertIn("ATIIA11", fake.sent)
        self.assertNotIn("ATIIA33", fake.sent)

    def test_starts_from_preferred_and_wraps(self):
        fake = FakeElm({"ATSI": "BUS INIT: ...ERROR", "1081": "50 81"})
        self.assertEqual(t.Elm327(fake).connect_ecu(2), 0)
        self.assertLess(fake.sent.index("ATIIA33"), fake.sent.index("ATSP5"))

    def test_none_answers(self):
        fake = FakeElm({"ATSI": "UNABLE TO CONNECT", "1081": "NO DATA"})
        self.assertEqual(t.Elm327(fake).connect_ecu(0), -1)

    def test_tester_present(self):
        self.assertTrue(t.Elm327(FakeElm({"3E": "7E"})).tester_present())
        self.assertFalse(t.Elm327(FakeElm({"3E": "NO DATA"})).tester_present())


if __name__ == "__main__":
    unittest.main()
