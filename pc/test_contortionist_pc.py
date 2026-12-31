import json
import secrets
import socket
import struct
import tempfile
import threading
import unittest
from pathlib import Path

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

import contortionist_pc as pc


class Recorder:
    def __init__(self):
        self.calls = []

    def __getattr__(self, name):
        return lambda *args: self.calls.append((name, *args))


class Phone:
    def __init__(self, port, code):
        self.sock = socket.create_connection(("127.0.0.1", port), timeout=5)
        greeting = self.read(36)
        assert greeting[:4] == b"CTP1"
        mine = secrets.token_bytes(32)
        self.sock.sendall(mine)
        self.seal = AESGCM(pc.derive_key(code, b"c2s", greeting[4:], mine))
        self.open = AESGCM(pc.derive_key(code, b"s2c", greeting[4:], mine))
        self.sent = self.got = 0

    def read(self, count):
        data = b""
        while len(data) < count:
            piece = self.sock.recv(count - len(data))
            if not piece:
                raise ConnectionError
            data += piece
        return data

    def raw(self, plain):
        sealed = self.seal.encrypt(self.sent.to_bytes(12, "big"), plain, None)
        self.sent += 1
        self.last = struct.pack(">I", len(sealed)) + sealed
        self.sock.sendall(self.last)

    def send(self, **message):
        self.raw(b"J" + json.dumps(message).encode())

    def reply(self):
        (length,) = struct.unpack(">I", self.read(4))
        plain = self.open.decrypt(self.got.to_bytes(12, "big"), self.read(length), None)
        self.got += 1
        return json.loads(plain[1:])


class HelperTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.folder = Path(self.temp.name)
        self.code, self.backend = pc.new_code(), Recorder()
        self.helper = pc.Helper(self.code, self.backend, self.folder, "127.0.0.1", 0)
        threading.Thread(target=self.helper.serve_forever, daemon=True).start()
        self.phones = []

    def tearDown(self):
        for phone in self.phones:
            phone.sock.close()
        self.helper.close()
        self.temp.cleanup()

    def phone(self, code=None):
        phone = Phone(self.helper.port, code or self.code)
        self.phones.append(phone)
        phone.send(t="hello", name="test")
        return phone

    def paired(self):
        phone = self.phone()
        self.assertEqual(phone.reply()["t"], "hello")
        return phone

    def test_commands_reach_the_backend(self):
        phone = self.paired()
        phone.send(t="move", dx=5, dy=-3)
        phone.send(t="button", b="left", a="click")
        phone.send(t="key", k="c", mods=["ctrl"])
        phone.send(t="lock")
        self.assertEqual(phone.reply(), {"t": "done", "m": "PC locked"})
        self.assertEqual(self.backend.calls,
                         [("move", 5, -3), ("button", "left", "click"), ("key", "c", ["ctrl"]), ("lock",)])

    def test_wrong_code_does_nothing(self):
        phone = self.phone(pc.new_code())
        with self.assertRaises(ConnectionError):
            phone.reply()
        self.assertEqual(self.backend.calls, [])

    def test_replayed_frame_is_refused(self):
        phone = self.paired()
        phone.send(t="lock")
        phone.reply()
        phone.sock.sendall(phone.last)
        with self.assertRaises(ConnectionError):
            phone.reply()
        self.assertEqual(self.backend.calls, [("lock",)])

    def test_bad_command_keeps_the_connection(self):
        phone = self.paired()
        for bad in ({"t": "nope"}, {"t": "move"}, {"t": "key", "k": "format"}, {"t": "move", "dx": [], "dy": 1}):
            phone.send(**bad)
            self.assertEqual(phone.reply()["t"], "error")
        phone.send(t="ping")
        self.assertEqual(phone.reply()["t"], "pong")

    def send_file(self, phone, name, data, size=None):
        phone.send(t="file", name=name, size=len(data) if size is None else size)
        for start in range(0, len(data), 1000):
            phone.raw(b"B" + data[start:start + 1000])
        phone.send(t="file_end")
        return phone.reply()

    def test_file_is_saved_and_never_overwrites(self):
        phone, data = self.paired(), secrets.token_bytes(4500)
        self.assertEqual(self.send_file(phone, "a.bin", data)["name"], "a.bin")
        self.assertEqual(self.send_file(phone, "a.bin", b"other")["name"], "a (2).bin")
        self.assertEqual((self.folder / "a.bin").read_bytes(), data)

    def test_file_cannot_leave_the_folder(self):
        phone = self.paired()
        self.send_file(phone, "../../evil.txt", b"x")
        self.send_file(phone, "..\\..\\evil2.txt", b"x")
        self.assertEqual(sorted(p.name for p in self.folder.iterdir()), ["evil.txt", "evil2.txt"])

    def test_wrong_sizes_are_refused_and_cleaned_up(self):
        phone = self.paired()
        self.assertEqual(self.send_file(phone, "a", b"12345", size=9)["t"], "file_error")
        self.assertEqual(self.send_file(phone, "a", b"12345", size=2)["t"], "file_error")
        phone.send(t="ping")
        self.assertEqual(phone.reply()["t"], "pong")
        self.assertEqual(list(self.folder.iterdir()), [])

    def test_names(self):
        self.assertEqual(pc.safe_name("CON.txt"), "_CON.txt")
        self.assertEqual(pc.safe_name(".."), "file")
        self.assertEqual(pc.safe_name("a:b?.txt"), "a_b_.txt")

    def test_local_only(self):
        self.assertTrue(pc.is_local("192.168.1.4"))
        self.assertFalse(pc.is_local("8.8.8.8"))

    def test_code_is_kept(self):
        path = self.folder / "x" / "code"
        first = pc.load_code(path)
        self.assertEqual(first, pc.load_code(path))
        self.assertNotEqual(first, pc.load_code(path, renew=True))


if __name__ == "__main__":
    unittest.main()
