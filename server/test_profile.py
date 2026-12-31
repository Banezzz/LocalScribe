from concurrent.futures import ThreadPoolExecutor
import http.client
import json
from pathlib import Path
import secrets
import socket
import tempfile
import types
import unittest

from profile_sync import Profile, SyncRequest, etag


class ProfileTests(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.store = Profile(Path(directory.name) / "profile.sqlite3")
        self.api = types.SimpleNamespace(access=secrets.token_urlsafe().encode(), profile=self.store)
        self.a = b"LS1." + secrets.token_hex(80).encode()
        self.b = b"LS1." + secrets.token_hex(80).encode()

    def send(self, method, data=b"", condition="", auth=True):
        headers = [f"{method} /v1/sync HTTP/1.1", "Content-Type: text/plain",
                   f"Content-Length: {len(data)}"]
        if condition:
            headers.append(condition)
        if auth:
            headers.append("Authorization: Bearer " + self.api.access.decode())
        client, server = socket.socketpair()
        with client, server:
            client.sendall(("\r\n".join(headers) + "\r\n\r\n").encode() + data)
            client.shutdown(socket.SHUT_WR)
            SyncRequest(server, ("local", 1), self.api)
            server.shutdown(socket.SHUT_WR)
            response = http.client.HTTPResponse(client)
            response.begin()
            result = response.status, response.getheader("ETag"), response.read()
            self.assertEqual(response.getheader("Cache-Control"), "no-store")
            response.close()
            return result

    def test_require_auth_and_reject_plaintext(self):
        self.assertEqual(self.send("GET", auth=False)[0], 401)
        self.assertEqual(self.send("GET")[0], 404)
        self.assertEqual(self.send("PUT", self.a)[0], 428)
        raw = json.dumps({"dictionary": "unprotected"}).encode()
        self.assertEqual(self.send("PUT", raw, "If-None-Match: *")[0], 400)
        self.assertIsNone(self.store.get())

    def test_sync_and_stale_clients(self):
        self.assertEqual(self.send("PUT", self.a, "If-None-Match: *"), (201, etag(self.a), b""))
        self.assertEqual(self.send("GET"), (200, etag(self.a), self.a))
        self.assertEqual(self.send("PUT", self.b, "If-None-Match: *")[0], 412)
        condition = "If-Match: " + etag(self.a)
        self.assertEqual(self.send("PUT", self.b, condition), (200, etag(self.b), b""))
        self.assertEqual(self.send("PUT", self.a, condition)[0], 412)
        self.assertEqual(self.send("GET"), (200, etag(self.b), self.b))

    def test_one_concurrent_writer_wins(self):
        with ThreadPoolExecutor(2) as pool:
            codes = list(pool.map(lambda body: self.store.put(body, "*"), (self.a, self.b)))
        self.assertEqual(sorted(codes), [201, 412])
        self.assertEqual(self.store.get(), (self.a, self.b)[codes.index(201)])
