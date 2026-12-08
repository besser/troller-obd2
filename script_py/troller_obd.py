#!/usr/bin/env python3
"""Cliente ELM327 / KWP2000 (ISO 14230, linha K) para a ECU Siemens VDO SID901 do Troller 3.0.

Usa o protocolo KWP2000 observado na SID901: fast init a 10400 baud ou 5-baud init no endereço 0x11/0x33.

Exemplos:
    python troller_obd.py --tcp 192.168.0.10:35000
    python troller_obd.py --serial /dev/rfcomm0          # BT clássico: sudo rfcomm bind 0 <MAC>
    python troller_obd.py --ble-scan
    python troller_obd.py --ble AA:BB:CC:DD:EE:FF --shell
"""
from __future__ import annotations

import argparse
import queue
import re
import socket
import sys
import threading
import time
from pathlib import Path

PROMPT = b">"
HEADER_CMD = "ATSH8111F1"  # formato 0x81 (físico), destino 0x11 (ECU motor), origem 0xF1 (tester)
START_DIAG_SESSION = "1081"
TESTER_PRESENT = "3E"
NRC_RESPONSE_PENDING = 0x78

# (comandos AT, usa slow init 5 baud?), na ordem de tentativa
METHODS: list[tuple[list[str], bool]] = [
    (["ATSP5", "ATAL", "ATIB10"], False),
    (["ATSP4", "ATAL", "ATKW0", "ATIIA11", "ATSTFF"], True),
    (["ATSP4", "ATAL", "ATKW0", "ATIIA33", "ATSTFF"], True),
]
METHOD_NAMES = [
    "ISO 14230 fast init 10400 bd + 10 81",
    "ISO 14230 slow init 5 baud, endereço 0x11",
    "ISO 14230 slow init 5 baud, endereço 0x33",
]

KWP_NRC = {
    0x10: "generalReject",
    0x11: "serviceNotSupported",
    0x12: "subFunctionNotSupported/invalidFormat",
    0x21: "busyRepeatRequest",
    0x22: "conditionsNotCorrect",
    0x31: "requestOutOfRange",
    0x33: "securityAccessDenied",
    0x35: "invalidKey",
    0x78: "responsePending",
    0x80: "serviceNotSupportedInActiveSession",
}

# (serviço, característica de escrita, característica de notificação)
BLE_PROFILES = [
    ("0000fff0-0000-1000-8000-00805f9b34fb", "0000fff2-0000-1000-8000-00805f9b34fb", "0000fff1-0000-1000-8000-00805f9b34fb"),
    ("0000ffe0-0000-1000-8000-00805f9b34fb", "0000ffe1-0000-1000-8000-00805f9b34fb", "0000ffe1-0000-1000-8000-00805f9b34fb"),
    ("6e400001-b5a3-f393-e0a9-e50e24dcca9e", "6e400002-b5a3-f393-e0a9-e50e24dcca9e", "6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
    ("e7810a71-73ae-499d-8c15-faa9aef0c3f2", "bef8d6c9-9c21-4c9e-b632-bd58c1009f9f", "bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"),
]

STATE_FILE = Path.home() / ".config" / "troller_obd" / "method"


# ---------------------------------------------------------------- transportes

class TcpTransport:
    def __init__(self, host: str, port: int, timeout: float = 5.0):
        self.sock = socket.create_connection((host, port), timeout=timeout)
        self.sock.settimeout(0.05)

    def write(self, data: bytes) -> None:
        self.sock.sendall(data)

    def read(self) -> bytes:
        try:
            data = self.sock.recv(1024)
        except TimeoutError:
            return b""
        if not data:
            raise ConnectionError("o adaptador fechou a conexão")
        return data

    def clear(self) -> None:
        while self.read():
            pass

    def close(self) -> None:
        self.sock.close()


class SerialTransport:
    def __init__(self, port: str, baud: int):
        import serial  # pyserial

        self.ser = serial.Serial(port, baud, timeout=0.05)

    def write(self, data: bytes) -> None:
        self.ser.write(data)

    def read(self) -> bytes:
        return self.ser.read(self.ser.in_waiting or 1)

    def clear(self) -> None:
        self.ser.reset_input_buffer()

    def close(self) -> None:
        self.ser.close()


class BleTransport:
    """bleak é assíncrono; roda num event loop próprio para expor a mesma API síncrona."""

    def __init__(self, address: str, timeout: float = 10.0):
        import asyncio

        from bleak import BleakClient

        self._asyncio = asyncio
        self._rx: queue.Queue[bytes] = queue.Queue()
        self._loop = asyncio.new_event_loop()
        threading.Thread(target=self._loop.run_forever, daemon=True).start()
        self._client = BleakClient(address, timeout=timeout)
        self._run(self._setup(), timeout + 10)

    def _run(self, coro, timeout: float = 15.0):
        return self._asyncio.run_coroutine_threadsafe(coro, self._loop).result(timeout)

    async def _setup(self) -> None:
        await self._client.connect()
        for svc_uuid, wr_uuid, nt_uuid in BLE_PROFILES:
            svc = self._client.services.get_service(svc_uuid)
            if svc is None:
                continue
            self._wr = svc.get_characteristic(wr_uuid)
            notify = svc.get_characteristic(nt_uuid)
            if self._wr is None or notify is None:
                continue
            break
        else:
            await self._client.disconnect()
            raise ConnectionError("nenhum serviço OBD conhecido neste aparelho BLE")
        self._with_response = "write-without-response" not in self._wr.properties
        # Pedaços de MTU-3 bytes, nunca menos de 20.
        self._chunk = max(20, (self._client.mtu_size or 23) - 3)
        await self._client.start_notify(notify, lambda _c, data: self._rx.put(bytes(data)))

    async def _write(self, data: bytes) -> None:
        for i in range(0, len(data), self._chunk):
            await self._client.write_gatt_char(self._wr, data[i:i + self._chunk], response=self._with_response)
            if i + self._chunk < len(data):
                await self._asyncio.sleep(0.03)

    def write(self, data: bytes) -> None:
        self._run(self._write(data))

    def read(self) -> bytes:
        try:
            return self._rx.get(timeout=0.05)
        except queue.Empty:
            return b""

    def clear(self) -> None:
        while not self._rx.empty():
            self._rx.get_nowait()

    def close(self) -> None:
        try:
            self._run(self._client.disconnect(), 5)
        finally:
            self._loop.call_soon_threadsafe(self._loop.stop)


def ble_scan(seconds: float = 6.0) -> None:
    import asyncio

    from bleak import BleakScanner

    devices = asyncio.run(BleakScanner.discover(timeout=seconds))
    for dev in sorted(devices, key=lambda d: d.name or "~"):
        print(f"{dev.address}  {dev.name or '(sem nome)'}")


# ------------------------------------------------------------------- protocolo

_HEX_LINE = re.compile(r"^(?:[0-9A-F]{2})+$")


def parse_bytes(lines: list[str]) -> list[int]:
    """Junta os bytes de todas as linhas que são hex puro (descarta SEARCHING..., OK, BUS INIT etc.)."""
    out: list[int] = []
    for line in lines:
        s = line.replace(" ", "").upper()
        if _HEX_LINE.match(s):
            out += bytes.fromhex(s)
    return out


def ecu_answered(data: list[int]) -> bool:
    """Critério de sucesso do `10 81`: resposta positiva 0x50, ou 7F com NRC diferente de 0x78."""
    if not data:
        return False
    if 0x50 in data:
        return True
    try:
        i = data.index(0x7F)
    except ValueError:
        return False
    return i + 2 < len(data) and data[i + 2] != NRC_RESPONSE_PENDING


def describe_response(data: list[int]) -> str:
    if len(data) >= 3 and data[0] == 0x7F:
        return f"negativa: serviço 0x{data[1]:02X}, NRC 0x{data[2]:02X} {KWP_NRC.get(data[2], '')}".rstrip()
    if data:
        return f"positiva para o serviço 0x{(data[0] - 0x40) & 0xFF:02X}"
    return "sem dados"


class Elm327:
    def __init__(self, transport, log=None):
        self.t = transport
        self.log = log
        self.lock = threading.RLock()
        self.cancel = threading.Event()
        self.last_tx = 0.0

    def command(self, cmd: str, timeout: float = 2.0) -> list[str]:
        """Envia `cmd\\r` e lê até o prompt `>` ou o timeout. Devolve as linhas não vazias."""
        cmd = cmd.strip()
        with self.lock:
            self.t.clear()
            self.t.write((cmd + "\r").encode("ascii"))
            self.last_tx = time.monotonic()
            buf = bytearray()
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline and not self.cancel.is_set():
                buf += self.t.read()
                if buf.endswith(PROMPT):
                    break
        text = buf.decode("latin-1").replace(">", "").replace("\n", "\r")
        lines = [ln.strip() for ln in text.split("\r") if ln.strip()]
        if self.log:
            self.log(cmd, lines)
        return lines

    def request(self, hex_cmd: str, timeout: float = 2.0) -> list[int]:
        return parse_bytes(self.command(hex_cmd, timeout))

    def identify(self) -> str | None:
        lines = self.command("ATZ", 4.0)
        self.command("ATE0", 2.0)
        lines += self.command("ATI", 2.0)
        for ln in lines:
            if "ELM" in ln.upper() or "LINK" in ln.upper():
                return ln
        for ln in lines:
            if ln.upper() not in {"ATZ", "ATI", "OK", "?", "ATE0"}:
                return ln
        return None

    def voltage(self) -> float | None:
        m = re.search(r"(\d+(?:[.,]\d+)?)", " ".join(self.command("ATRV", 1.5)))
        return float(m.group(1).replace(",", ".")) if m else None

    def connect_ecu(self, preferred: int = 0, on_try=None) -> int:
        """Testa as 3 formas, começando pela preferida. Devolve o índice que funcionou ou -1."""
        start = min(max(preferred, 0), len(METHODS) - 1)
        for i in range(len(METHODS)):
            idx = (start + i) % len(METHODS)
            if self.cancel.is_set():
                return -1
            if on_try:
                on_try(idx)
            cmds, slow_init = METHODS[idx]
            self.command("ATPC", 1.5)
            for c in cmds + [HEADER_CMD]:
                self.command(c, 2.5)
            if slow_init:
                # Exige o "OK" do BUS INIT; só a ausência de ERROR/UNABLE não basta.
                resp = " ".join(self.command("ATSI", 8.0)).upper()
                if "OK" in resp and "ERROR" not in resp and "UNABLE" not in resp:
                    return idx
            else:
                for _ in range(2):
                    if ecu_answered(self.request(START_DIAG_SESSION, 6.0)):
                        return idx
        return -1

    def tester_present(self) -> bool:
        return 0x7E in self.request(TESTER_PRESENT, 2.0)

    def close(self) -> None:
        self.cancel.set()
        try:
            self.t.close()
        except Exception:
            pass


class KeepAlive(threading.Thread):
    """Manda `3E` sempre que o barramento ficar 2 s ocioso, para a ECU não fechar a sessão."""

    def __init__(self, elm: Elm327, period: float = 2.0):
        super().__init__(daemon=True)
        self.elm = elm
        self.period = period
        self.alive = True
        self._stop = threading.Event()

    def run(self) -> None:
        while not self._stop.wait(0.2):
            if time.monotonic() - self.elm.last_tx >= self.period:
                self.alive = self.elm.tester_present()

    def stop(self) -> None:
        self._stop.set()


# ------------------------------------------------------------------------- CLI

def load_method() -> int:
    try:
        return int(STATE_FILE.read_text().strip())
    except (OSError, ValueError):
        return 0


def save_method(idx: int) -> None:
    try:
        STATE_FILE.parent.mkdir(parents=True, exist_ok=True)
        STATE_FILE.write_text(str(idx))
    except OSError:
        pass


def open_transport(args):
    if args.tcp:
        host, _, port = args.tcp.partition(":")
        return TcpTransport(host or "192.168.0.10", int(port or 35000))
    if args.serial:
        return SerialTransport(args.serial, args.baud)
    return BleTransport(args.ble)


def run_monitor(elm: Elm327, ecu_ok: bool) -> None:
    print("Monitorando (Ctrl+C para parar)...")
    last_tp = 0.0
    while True:
        v = elm.voltage()
        if ecu_ok and time.monotonic() - last_tp > 2.0:
            ecu_ok = elm.tester_present()
            last_tp = time.monotonic()
        volts = f"{v:.1f} V" if v is not None else "-"
        print(f"\rTensão: {volts:>7}   Central: {'comunicando' if ecu_ok else 'sem resposta'}   ", end="", flush=True)
        time.sleep(0.8)


def run_shell(elm: Elm327) -> None:
    keepalive = KeepAlive(elm)
    keepalive.start()
    print("Shell: digite comandos AT ou requisições KWP em hex (ex.: 1A 80, 21 01). 'q' para sair.")
    try:
        while True:
            try:
                line = input("kwp> ").strip()
            except EOFError:
                break
            if not line:
                continue
            if line.lower() in {"q", "quit", "exit"}:
                break
            lines = elm.command(line, 6.0)
            print("  " + " | ".join(lines) if lines else "  (sem resposta)")
            if not line.upper().startswith("AT"):
                data = parse_bytes(lines)
                if data:
                    print("  bytes: " + " ".join(f"{b:02X}" for b in data))
                print("  " + describe_response(data))
            if not keepalive.alive:
                print("  aviso: o último 3E não teve resposta; a sessão pode ter caído")
    finally:
        keepalive.stop()


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description="Cliente KWP2000 (linha K) para a ECU SID901 do Troller 3.0 via ELM327")
    src = p.add_mutually_exclusive_group(required=True)
    src.add_argument("--tcp", metavar="HOST:PORTA", help="adaptador Wi-Fi (padrão 192.168.0.10:35000)")
    src.add_argument("--serial", metavar="PORTA", help="porta serial / rfcomm (ex.: /dev/rfcomm0, /dev/ttyUSB0)")
    src.add_argument("--ble", metavar="MAC", help="adaptador Bluetooth BLE")
    src.add_argument("--ble-scan", action="store_true", help="procura adaptadores BLE por 6 s e sai")
    p.add_argument("--baud", type=int, default=38400, help="baud da serial (padrão 38400)")
    p.add_argument("--method", type=int, choices=[1, 2, 3], help="forma de conexão a tentar primeiro (padrão: a última que funcionou)")
    p.add_argument("--shell", action="store_true", help="abre um shell interativo após conectar")
    p.add_argument("-v", "--verbose", action="store_true", help="mostra cada comando e resposta")
    args = p.parse_args(argv)

    if args.ble_scan:
        ble_scan()
        return 0

    log = (lambda cmd, lines: print(f"  >> {cmd}\n  << {lines}", file=sys.stderr)) if args.verbose else None
    try:
        elm = Elm327(open_transport(args), log)
    except Exception as e:
        print(f"Não consegui abrir a conexão: {e}", file=sys.stderr)
        return 1

    try:
        adapter = elm.identify()
        if adapter is None:
            print("Conectou, mas o aparelho não respondeu como um adaptador ELM327.", file=sys.stderr)
            return 2
        print(f"Adaptador: {adapter}")
        v = elm.voltage()
        print(f"Tensão: {v:.1f} V" if v is not None else "Tensão: o adaptador não informou")

        preferred = args.method - 1 if args.method else load_method()
        idx = elm.connect_ecu(preferred, on_try=lambda i: print(f"Tentando forma {i + 1}: {METHOD_NAMES[i]}..."))
        if idx < 0:
            print("A central não respondeu a nenhuma das 3 formas de conexão.", file=sys.stderr)
        else:
            save_method(idx)
            print(f"A central respondeu (forma {idx + 1} de 3).")

        if args.shell:
            if idx < 0:
                print("Abrindo o shell mesmo assim (só comandos AT devem funcionar).")
            run_shell(elm)
        else:
            run_monitor(elm, idx >= 0)
    except KeyboardInterrupt:
        print()
    except ConnectionError as e:
        print(f"A conexão caiu: {e}", file=sys.stderr)
        return 1
    finally:
        elm.close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
