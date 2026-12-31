#!/usr/bin/env python3
"""Contortionist PC helper: lets your paired phone control this computer.

Protocol (version 1), over TCP:
  helper -> phone   b"CTP1" + 32 random bytes
  phone  -> helper  32 random bytes
  Each direction then has its own AES-256-GCM key:
      HMAC-SHA256(pairing code, label + helper random + phone random)
      with label b"c2s" (phone to helper) or b"s2c" (helper to phone).
  Frame: 4-byte big-endian length, then the ciphertext. The nonce is a 12-byte
  big-endian counter that starts at 0 for each direction.
  Plaintext: b"J" + JSON message, or b"B" + a piece of the current file.
"""

import argparse
import hashlib
import hmac
import ipaddress
import json
import os
import platform
import re
import secrets
import shutil
import socket
import struct
import subprocess
import sys
import threading
import time
from pathlib import Path

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

MAGIC = b"CTP1"
PORT = 47810
MAX_FRAME = 1024 * 1024 + 64
CODE_ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ23456789"
CODE_LENGTH = 16
HANDSHAKE_TIMEOUT = 5
IDLE_TIMEOUT = 60
MAX_CONNECTIONS = 8


class ProtocolError(Exception):
    pass


def normalise_code(code):
    return re.sub(r"[^A-Z0-9]", "", code.upper())


def new_code():
    return "".join(secrets.choice(CODE_ALPHABET) for _ in range(CODE_LENGTH))


def pretty_code(code):
    return "-".join(code[i:i + 4] for i in range(0, len(code), 4))


def derive_key(code, label, server_random, client_random):
    return hmac.new(normalise_code(code).encode(), label + server_random + client_random,
                    hashlib.sha256).digest()


class SecureChannel:
    """Encrypted frames over a connected socket, seen from the helper's side."""

    def __init__(self, sock, code):
        self.sock = sock
        server_random = secrets.token_bytes(32)
        sock.sendall(MAGIC + server_random)
        client_random = self._read_exact(32)
        self._open = AESGCM(derive_key(code, b"c2s", server_random, client_random))
        self._seal = AESGCM(derive_key(code, b"s2c", server_random, client_random))
        self._received = 0
        self._sent = 0

    def _read_exact(self, count):
        data = bytearray()
        while len(data) < count:
            piece = self.sock.recv(count - len(data))
            if not piece:
                raise ConnectionError("closed")
            data += piece
        return bytes(data)

    def receive(self):
        """Return ("J", dict) or ("B", bytes)."""
        (length,) = struct.unpack(">I", self._read_exact(4))
        if not 17 <= length <= MAX_FRAME:
            raise ProtocolError("bad frame length")
        plain = self._open.decrypt(self._received.to_bytes(12, "big"), self._read_exact(length), None)
        self._received += 1
        if plain[:1] == b"B":
            return "B", plain[1:]
        if plain[:1] != b"J":
            raise ProtocolError("unknown frame type")
        try:
            message = json.loads(plain[1:].decode("utf-8"))
        except ValueError as error:
            raise ProtocolError("bad JSON") from error
        if not isinstance(message, dict):
            raise ProtocolError("message is not an object")
        return "J", message

    def send(self, message):
        plain = b"J" + json.dumps(message).encode()
        sealed = self._seal.encrypt(self._sent.to_bytes(12, "big"), plain, None)
        self._sent += 1
        self.sock.sendall(struct.pack(">I", len(sealed)) + sealed)


class LogBackend:
    """Prints each action instead of doing it (--dry-run)."""

    def _log(self, *parts):
        print("  would do:", *parts, flush=True)

    def move(self, dx, dy): self._log("move", dx, dy)
    def button(self, name, action): self._log("button", name, action)
    def scroll(self, steps): self._log("scroll", steps)
    def text(self, value): self._log("text", f"({len(value)} characters)")
    def key(self, name, mods): self._log("key", "+".join([*mods, name]))
    def lock(self): self._log("lock")
    def shutdown(self): self._log("shutdown")


class RealBackend:
    KEYS = {
        "enter": "enter", "backspace": "backspace", "tab": "tab", "esc": "esc", "space": "space",
        "delete": "delete", "home": "home", "end": "end", "pageup": "page_up", "pagedown": "page_down",
        "up": "up", "down": "down", "left": "left", "right": "right", "win": "cmd", "f4": "f4", "f5": "f5", "f11": "f11",
        "play": "media_play_pause", "next": "media_next", "previous": "media_previous",
        "volup": "media_volume_up", "voldown": "media_volume_down", "mute": "media_volume_mute",
    }
    MODS = {"ctrl": "ctrl", "alt": "alt", "shift": "shift", "win": "cmd"}

    def __init__(self):
        from pynput import keyboard, mouse  # needs a desktop session, so not imported at the top
        self._keyboard, self._mouse = keyboard, mouse
        self.keys, self.pointer = keyboard.Controller(), mouse.Controller()

    def move(self, dx, dy):
        self.pointer.move(dx, dy)

    def button(self, name, action):
        button = {"left": self._mouse.Button.left, "right": self._mouse.Button.right,
                  "middle": self._mouse.Button.middle}[name]
        {"click": self.pointer.click, "down": self.pointer.press, "up": self.pointer.release}[action](button)

    def scroll(self, steps):
        self.pointer.scroll(0, steps)

    def text(self, value):
        self.keys.type(value)

    def key(self, name, mods):
        key = getattr(self._keyboard.Key, self.KEYS[name]) if name in self.KEYS else name
        held = [getattr(self._keyboard.Key, self.MODS[mod]) for mod in mods]
        with self.keys.pressed(*held):
            self.keys.tap(key)

    def lock(self):
        if sys.platform == "win32":
            import ctypes
            if not ctypes.windll.user32.LockWorkStation():
                raise OSError("Windows refused to lock")
        elif sys.platform == "darwin":
            subprocess.run(["pmset", "displaysleepnow"], check=True)
        else:
            subprocess.run(["loginctl", "lock-session"], check=True)

    def shutdown(self):
        if sys.platform == "win32":
            command = ["shutdown", "/s", "/t", "5"]
        elif sys.platform == "darwin":
            command = ["osascript", "-e", 'tell application "System Events" to shut down']
        else:
            command = ["systemctl", "poweroff"]
        subprocess.run(command, check=True)


WINDOWS_RESERVED = re.compile(r"^(con|prn|aux|nul|com[0-9]|lpt[0-9])(\..*)?$", re.IGNORECASE)


def safe_name(name):
    """Turn a name from the phone into a plain file name with no path in it."""
    name = str(name).replace("\\", "/").rsplit("/", 1)[-1]
    name = re.sub(r'[\x00-\x1f\x7f<>:"|?*]', "_", name).strip(" .")
    if not name:
        name = "file"
    if WINDOWS_RESERVED.match(name):
        name = "_" + name
    stem, suffix = os.path.splitext(name)
    return stem[:120] + suffix[:20]


class IncomingFile:
    def __init__(self, folder, name, size):
        if not isinstance(size, int) or isinstance(size, bool) or size < 0:
            raise ValueError("bad file size")
        folder.mkdir(parents=True, exist_ok=True)
        if size > shutil.disk_usage(folder).free:
            raise ValueError("not enough disk space")
        self.folder, self.name, self.size, self.received = folder, safe_name(name), size, 0
        self.part = folder / f".{secrets.token_hex(8)}.part"
        self.handle = open(self.part, "xb")

    def write(self, data):
        self.received += len(data)
        if self.received > self.size:
            raise ValueError("file is larger than announced")
        self.handle.write(data)

    def finish(self):
        if self.received != self.size:
            raise ValueError("file is incomplete")
        self.handle.close()
        stem, suffix = os.path.splitext(self.name)
        number = 1
        target = self.folder / self.name
        while True:
            try:
                os.close(os.open(target, os.O_CREAT | os.O_EXCL))  # reserve: never overwrite
                break
            except FileExistsError:
                number += 1
                target = self.folder / f"{stem} ({number}){suffix}"
        os.replace(self.part, target)
        return target

    def discard(self):
        self.handle.close()
        self.part.unlink(missing_ok=True)


def clamp(value, limit):
    return max(-limit, min(limit, int(value)))


class Session:
    """Carries out the messages of one authenticated phone."""

    def __init__(self, backend, folder):
        self.backend, self.folder, self.file = backend, folder, None

    def handle(self, kind, body):
        """Return a reply, or None. Raises if it cannot be done."""
        if kind == "B":
            if self.file:  # pieces of a refused file are ignored
                self.file.write(body)
            return None
        action = body.get("t")
        if action == "ping":
            return {"t": "pong"}
        if action == "move":
            self.backend.move(clamp(body["dx"], 4000), clamp(body["dy"], 4000))
        elif action == "button":
            self.backend.button(body["b"], body["a"])
        elif action == "scroll":
            self.backend.scroll(clamp(body["dy"], 50))
        elif action == "text":
            self.backend.text(str(body["s"])[:4096])
        elif action == "key":
            name, mods = str(body["k"]), list(body.get("mods", []))
            if (name not in RealBackend.KEYS and len(name) != 1) or any(m not in RealBackend.MODS for m in mods):
                raise ValueError("unknown key")
            self.backend.key(name, mods)
        elif action == "lock":
            self.backend.lock()
            return {"t": "done", "m": "PC locked"}
        elif action == "shutdown":
            self.backend.shutdown()
            return {"t": "done", "m": "PC is shutting down"}
        elif action == "file":
            self.close()
            self.file = IncomingFile(self.folder, body["name"], body["size"])
        elif action == "file_end":
            if not self.file:
                return None
            target = self.file.finish()
            self.file = None
            print(f"  received {target}", flush=True)
            return {"t": "file_ok", "name": target.name}
        else:
            raise ValueError("unknown command")
        return None

    def close(self):
        if self.file:
            self.file.discard()
            self.file = None


def is_local(address):
    ip = ipaddress.ip_address(address)
    return ip.is_private or ip.is_loopback or ip.is_link_local


class Helper:
    def __init__(self, code, backend, folder, host="0.0.0.0", port=PORT):
        self.code, self.backend, self.folder = code, backend, folder
        self.slots = threading.BoundedSemaphore(MAX_CONNECTIONS)
        self.input_lock = threading.Lock()
        self.listener = socket.create_server((host, port))
        self.port = self.listener.getsockname()[1]

    def serve_forever(self):
        while True:
            try:
                sock, peer = self.listener.accept()
            except OSError:
                return  # closed
            if not is_local(peer[0]) or not self.slots.acquire(blocking=False):
                sock.close()
                continue
            threading.Thread(target=self._run, args=(sock, peer[0]), daemon=True).start()

    def close(self):
        self.listener.close()

    def _run(self, sock, address):
        session = Session(self.backend, self.folder)
        paired = False
        try:
            with sock:
                sock.settimeout(HANDSHAKE_TIMEOUT)
                sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                channel = SecureChannel(sock, self.code)
                kind, hello = channel.receive()
                if kind != "J" or hello.get("t") != "hello":
                    raise ProtocolError("expected hello")
                paired = True
                channel.send({"t": "hello", "name": socket.gethostname(), "os": platform.system()})
                print(f"Phone connected from {address}", flush=True)
                sock.settimeout(IDLE_TIMEOUT)
                while True:
                    kind, body = channel.receive()
                    try:
                        with self.input_lock:
                            reply = session.handle(kind, body)
                    except Exception as error:  # one bad command must not drop the phone
                        during_file = session.file is not None or (kind == "J" and body.get("t") == "file")
                        session.close()
                        reply = {"t": "file_error" if during_file else "error", "m": str(error)}
                    if reply:
                        channel.send(reply)
        except InvalidTag:
            print(f"Refused {address}: wrong pairing code", flush=True)
            time.sleep(1)
        except (OSError, ProtocolError):
            pass
        finally:
            session.close()
            self.slots.release()
            if paired:
                print(f"Phone disconnected from {address}", flush=True)


def load_code(path, renew=False):
    if not renew and path.exists():
        code = normalise_code(path.read_text(encoding="utf-8"))
        if len(code) == CODE_LENGTH:
            return code
    code = new_code()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.unlink(missing_ok=True)
    with os.fdopen(os.open(path, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600), "w", encoding="utf-8") as handle:
        handle.write(code)
    return code


def local_addresses():
    found = []
    probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        probe.connect(("192.168.255.254", 9))  # UDP connect sends nothing: it only picks a route
        found.append(probe.getsockname()[0])
    except OSError:
        pass
    finally:
        probe.close()
    try:
        found += [info[4][0] for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)]
    except OSError:
        pass
    return [a for a in dict.fromkeys(found) if not a.startswith("127.")]


def main():
    parser = argparse.ArgumentParser(description="Let your paired phone control this computer.")
    parser.add_argument("--port", type=int, default=PORT)
    parser.add_argument("--folder", type=Path, default=Path.home() / "Downloads" / "Contortionist",
                        help="where files from the phone are saved")
    parser.add_argument("--new-code", action="store_true", help="replace the pairing code, which unpairs all phones")
    parser.add_argument("--dry-run", action="store_true", help="print actions instead of doing them")
    args = parser.parse_args()

    code = load_code(Path.home() / ".contortionist" / "code", args.new_code)
    backend = LogBackend() if args.dry_run else RealBackend()
    helper = Helper(code, backend, args.folder, port=args.port)
    print("Contortionist helper is running. Enter this in the app, on the PC tab:\n")
    print(f"  Address  {' or '.join(local_addresses()) or 'unknown: check your network settings'}")
    if args.port != PORT:
        print(f"  Port     {args.port}")
    print(f"  Code     {pretty_code(code)}\n")
    print(f"Files are saved in {args.folder}\nPress Ctrl+C to stop.", flush=True)
    threading.Thread(target=helper.serve_forever, daemon=True).start()
    try:
        while True:
            time.sleep(3600)
    except KeyboardInterrupt:
        helper.close()


if __name__ == "__main__":
    main()
