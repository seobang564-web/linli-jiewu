"""Small RFC 6455 text client for acceptance checks, Python standard library only."""
import base64
import hashlib
import json
import os
import socket
import ssl
import struct
import time
import urllib.parse


class Rejected(Exception):
    def __init__(self, status):
        self.status = status
        super().__init__(f"WebSocket handshake HTTP {status}")


class Client:
    def __init__(self, base_url, token=None, origin=None):
        self.socket = None
        self.buffer = b""
        self.fragments = b""
        url = urllib.parse.urlsplit(base_url)
        connection = socket.create_connection((url.hostname, url.port or (443 if url.scheme == "https" else 80)), timeout=10)
        self.socket = connection
        try:
            if url.scheme == "https":
                self.socket = ssl.create_default_context().wrap_socket(connection, server_hostname=url.hostname)
            key = base64.b64encode(os.urandom(16)).decode()
            path = url.path.removesuffix("/api/") + "/ws"
            if token is not None:
                path += "?token=" + urllib.parse.quote(token, safe="")
            headers = [f"GET {path} HTTP/1.1", f"Host: {url.netloc}", "Upgrade: websocket",
                       "Connection: Upgrade", "Sec-WebSocket-Version: 13", f"Sec-WebSocket-Key: {key}"]
            if origin:
                headers.append("Origin: " + origin)
            self.socket.sendall(("\r\n".join(headers) + "\r\n\r\n").encode("ascii"))
            while b"\r\n\r\n" not in self.buffer:
                if len(self.buffer) > 16384:
                    raise AssertionError("oversized WebSocket handshake response")
                self._read()
            raw, self.buffer = self.buffer.split(b"\r\n\r\n", 1)
            lines = raw.decode("iso-8859-1").split("\r\n")
            status = int(lines[0].split()[1])
            if status != 101:
                raise Rejected(status)
            response_headers = dict(line.split(":", 1) for line in lines[1:] if ":" in line)
            response_headers = {name.lower(): value.strip() for name, value in response_headers.items()}
            expected = base64.b64encode(hashlib.sha1((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encode()).digest()).decode()
            if response_headers.get("sec-websocket-accept") != expected:
                raise AssertionError("invalid WebSocket handshake accept")
            if response_headers.get("upgrade", "").lower() != "websocket":
                raise AssertionError("invalid WebSocket upgrade")
        except BaseException:
            self.socket.close()
            raise

    def _read(self):
        block = self.socket.recv(4096)
        if not block:
            raise ConnectionError("WebSocket connection closed")
        self.buffer += block

    def _ensure(self, size):
        while len(self.buffer) < size:
            self._read()

    def send(self, text, opcode=1):
        payload = text.encode("utf-8") if isinstance(text, str) else text
        mask = os.urandom(4)
        length = len(payload)
        if length < 126:
            header = bytes([0x80 | opcode, 0x80 | length])
        elif length <= 65535:
            header = bytes([0x80 | opcode, 0xFE]) + struct.pack("!H", length)
        else:
            header = bytes([0x80 | opcode, 0xFF]) + struct.pack("!Q", length)
        self.socket.sendall(header + mask + bytes(value ^ mask[index % 4] for index, value in enumerate(payload)))

    def receive(self, timeout=8):
        deadline = time.monotonic() + timeout
        while True:
            self.socket.settimeout(max(0.001, deadline - time.monotonic()))
            self._ensure(2)
            first, second = self.buffer[:2]
            final, opcode, length = bool(first & 0x80), first & 15, second & 127
            if first & 0x70 or second & 0x80:
                raise AssertionError("unexpected WebSocket extension or masked server frame")
            offset = 2
            if length == 126:
                self._ensure(4); length = struct.unpack("!H", self.buffer[2:4])[0]; offset = 4
            elif length == 127:
                self._ensure(10); length = struct.unpack("!Q", self.buffer[2:10])[0]; offset = 10
            if length > 65536:
                raise AssertionError("oversized WebSocket test frame")
            self._ensure(offset + length)
            payload, self.buffer = self.buffer[offset:offset + length], self.buffer[offset + length:]
            if opcode == 8:
                code = struct.unpack("!H", payload[:2])[0] if len(payload) >= 2 else 1005
                raise ConnectionError(f"WebSocket closed with code {code}")
            if opcode == 9:
                self.send(payload, 10); continue
            if opcode == 10:
                continue
            if opcode not in (0, 1):
                raise AssertionError("unexpected non-text WebSocket frame")
            self.fragments += payload
            if final:
                text = self.fragments.decode("utf-8"); self.fragments = b""
                return text

    def ready(self):
        self.send("ping")
        if self.receive() != "pong":
            raise AssertionError("WebSocket text heartbeat failed")
        return self

    def event(self, event_type, *, order=None, state=None, message=None, timeout=8):
        event = json.loads(self.receive(timeout))
        if event.get("type") != event_type:
            raise AssertionError("unexpected WebSocket event type")
        data = event.get("data", {})
        if order is not None and data.get("borrowId") != order:
            raise AssertionError("unexpected pushed order")
        if state is not None and data.get("status") != state:
            raise AssertionError("unexpected pushed status")
        if message is not None and data.get("id") != message:
            raise AssertionError("unexpected pushed message")
        return data

    def quiet(self):
        try:
            self.receive(0.2)
        except (socket.timeout, TimeoutError):
            return
        raise AssertionError("unexpected duplicate or unauthorized WebSocket delivery")

    def close(self):
        if self.socket:
            try:
                self.socket.settimeout(1)
                self.send(struct.pack("!H", 1000), 8)
            except (OSError, ValueError):
                pass
            self.socket.close()

    def __enter__(self):
        try:
            return self.ready()
        except BaseException:
            self.close()
            raise

    def __exit__(self, *args):
        self.close()
