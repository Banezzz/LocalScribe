import contextlib
import io
import json
import socket
import struct
import subprocess
import threading
import types
import unittest
from unittest.mock import patch
import wave

import localscribe as ls


class ServiceTests(unittest.TestCase):
    def setUp(self):
        self.api = types.SimpleNamespace(token=b"unit-test-only", model="localscribe",
                                         slot=threading.BoundedSemaphore(), inference_timeout=5)
        self.body = {"model": "localscribe", "messages": [
            {"role": "system", "content": "Shorten"}, {"role": "user", "content": "private text"}]}

    def call(self, body, auth=True, endpoint="/v1/chat/completions", length=None):
        raw = json.dumps(body).encode()
        headers = [f"POST {endpoint} HTTP/1.1", "Content-Type: application/json",
                   f"Content-Length: {length or len(raw)}"]
        if auth:
            headers.append("Authorization: Bearer " + self.api.token.decode())
        client, server = socket.socketpair()
        with client, server, contextlib.redirect_stderr(io.StringIO()) as logs:
            client.sendall(("\r\n".join(headers) + "\r\n\r\n").encode() + raw)
            client.shutdown(socket.SHUT_WR)
            ls.Handler(server, ("local", 1), self.api)
            server.shutdown(socket.SHUT_WR)
            response = client.recv(8192)
        self.assertEqual(logs.getvalue(), "")
        self.assertNotIn(b"private text", response)
        self.assertNotIn(self.api.token, response)
        return int(response.split()[1]), json.loads(response.split(b"\r\n\r\n")[1])

    @patch.object(ls, "run_worker", return_value="revised")
    def test_api_boundary(self, worker):
        self.assertEqual(self.call(self.body, auth=False)[0], 401)
        self.assertEqual(self.call(self.body, endpoint="/v1/audio/transcriptions")[0], 404)
        self.assertEqual(self.call(dict(self.body, stream=True))[0], 400)
        self.assertEqual(self.call(dict(self.body, model="../gguf"))[0], 400)
        self.assertEqual(self.call({}, length=ls.MAX_BODY + 1)[0], 413)
        with self.api.slot:
            self.assertEqual(self.call(self.body)[0], 429)
        worker.assert_not_called()
        status, response = self.call(self.body)
        self.assertEqual(status, 200)
        self.assertEqual(response["choices"][0]["message"]["content"], "revised")
        worker.assert_called_once_with("private text", "Shorten", 5)

    @patch.object(ls, "run_worker", side_effect=[subprocess.TimeoutExpired("private text", 5), "ok"])
    def test_timeout_releases_slot(self, worker):
        self.assertEqual(self.call(self.body)[0], 504)
        self.assertEqual(self.call(self.body)[0], 200)

    def test_pcm(self):
        for rate in (16000, 44100):
            buf = io.BytesIO()
            with wave.open(buf, "wb") as w:
                w.setparams((1, 2, rate, 0, "NONE", ""))
                w.writeframes(struct.pack("<hhh", -32768, 0, 16384))
            if rate == 16000:
                self.assertEqual(list(ls.pcm(buf.getvalue())), [-1, 0, 0.5])
            else:
                self.assertRaises(ValueError, ls.pcm, buf.getvalue())
