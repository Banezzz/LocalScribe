"""Private text rewrite service and offline dictation CLI."""

import argparse
import array
import ctypes as c
from contextlib import nullcontext
import hmac
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import io
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import sys
import threading
import wave

MAX_BODY = 64 * 1024
MAX_SAMPLES = 30 * 60 * 16_000


def model_path(name, extension):
    if not name or Path(name).name != name or not name.lower().endswith(extension):
        raise ValueError
    root = Path(os.getenv("LS_MODEL_DIR", "/models")).resolve(strict=True)
    file = (root / name).resolve(strict=True)
    if file.parent != root or not file.is_file():
        raise ValueError
    return bytes(file)


def load_token():
    file, token = os.getenv("LS_TOKEN_FILE"), os.getenv("LS_TOKEN")
    if bool(file) == bool(token):
        raise ValueError
    if file:
        with open(file, "r", encoding="ascii") as stream:
            token = stream.read(4099).rstrip("\r\n")
    if not re.fullmatch(r"[!-~]{16,4096}", token):
        raise ValueError
    return token.encode("ascii")


def blocks(reader):
    n = reader.getnframes()
    if (reader.getframerate(), reader.getnchannels(), reader.getsampwidth(),
            reader.getcomptype()) != (16000, 1, 2, "NONE") or not 1 <= n <= MAX_SAMPLES:
        raise ValueError
    while n:
        length = min(n, 16000 * 20)
        data = reader.readframes(length)
        if len(data) != 2 * length:
            raise ValueError
        samples = array.array("h", data)
        if sys.byteorder == "big":
            samples.byteswap()
        n -= length
        yield array.array("f", (sample / 32768.0 for sample in samples)), not n


def pcm(wav):
    with wave.open(io.BytesIO(wav), "rb") as reader:
        return array.array("f", (v for chunk, _ in blocks(reader) for v in chunk))


def string(value):
    if not isinstance(value, str) or not value.strip() or "\x00" in value:
        raise ValueError
    return value.encode("utf-8")


class NeedsReview(Exception):
    def __init__(self, flags, initial, candidate):
        super().__init__("Review required")
        self.output = {"review": flags, "initial": initial, "candidate": "" if flags & 16 else candidate}


class Engine:
    def __init__(self):
        self.lib = c.CDLL(os.getenv("LS_LIBRARY", "/app/liblocalscribe.so"))
        output = c.POINTER(c.c_char_p)
        self.lib.ls_rewrite.argtypes = [c.c_char_p, c.c_char_p, c.c_char_p, output]
        self.lib.ls_stream_open.argtypes = [c.c_char_p, c.c_char_p, c.c_int, c.c_char_p,
                                            c.POINTER(c.c_void_p)]
        self.lib.ls_package_kind.argtypes = [c.c_char_p, c.c_int]
        self.lib.ls_stream_open_dual.argtypes = [c.c_char_p, c.c_char_p, c.c_char_p, c.c_int,
                                                 c.c_char_p, c.POINTER(c.c_void_p)]
        self.lib.ls_stream_review.argtypes = [c.c_void_p, output]
        self.lib.ls_stream_feed.argtypes = [c.c_void_p, c.POINTER(c.c_float), c.c_int, c.c_int, output]
        self.lib.ls_stream_close.argtypes = [c.c_void_p]
        self.lib.ls_stream_close.restype = None
        self.lib.ls_free.argtypes = [c.c_char_p]
        self.lib.ls_free.restype = None

    def _invoke(self, fn, *args):
        result = c.c_char_p()
        try:
            status = fn(*args, c.byref(result))
            if status == 1:
                raise ValueError
            if status or not result.value:
                raise RuntimeError
            return result.value.decode("utf-8")
        finally:
            if result:
                self.lib.ls_free(result)

    def rewrite(self, gguf, text, instruction):
        return self._invoke(self.lib.ls_rewrite, model_path(gguf, ".gguf"),
                            string(text), string(instruction))

    def transcribe(self, args):
        path = model_path(args.asr, (".bin", ".lsasr"))
        state = c.c_void_p()
        kind = self.lib.ls_package_kind(path, 0)
        verifier = getattr(args, "verifier", None)
        config = string(args.language), args.mode, b"", c.byref(state)
        if kind in (3, 4):
            check = model_path(verifier, ".lsasr") if verifier else b""
            code = self.lib.ls_stream_open_dual(path, check, *config)
        elif kind in (0, 1, 2) and not verifier:
            code = self.lib.ls_stream_open(path, *config)
        else:
            raise ValueError
        if code:
            raise ValueError
        try:
            src = nullcontext(sys.stdin.buffer) if args.wav == "-" else open(args.wav, "rb")
            with src as f, wave.open(f, "rb") as reader:
                for samples, last in blocks(reader):
                    buffer = (c.c_float * len(samples)).from_buffer(samples)
                    if last:
                        text = self._invoke(self.lib.ls_stream_feed, state, buffer, len(samples), 1)
                    else:
                        value = c.c_char_p()
                        code = self.lib.ls_stream_feed(state, buffer, len(samples), 0, c.byref(value))
                        self.lib.ls_free(value)
                        if code:
                            raise RuntimeError
            initial = c.c_char_p()
            try:
                flags = self.lib.ls_stream_review(state, c.byref(initial))
                if flags:
                    # An unaudited second pass must never flow to an editor or
                    # be mistaken for an automatically accepted transcript.
                    raise NeedsReview(flags, initial.value.decode() if initial.value else "", text)
            finally:
                self.lib.ls_free(initial)
        finally:
            self.lib.ls_stream_close(state)
        if args.gguf:
            text = self.rewrite(args.gguf, text, args.instruction)
        return text


def parse_chat(raw, model):
    data = json.loads(raw.decode("utf-8"))
    fields = {"model", "messages", "stream", "temperature"}
    if (not isinstance(data, dict) or data.keys() - fields or data.get("model") != model
            or data.get("stream", False) is not False
            or type(data.get("temperature", 0)) not in (int, float)
            or data.get("temperature", 0) != 0):
        raise ValueError
    messages = data.get("messages")
    if not isinstance(messages, list) or len(messages) != 2:
        raise ValueError
    for message, role in zip(messages, ("system", "user")):
        if (not isinstance(message, dict) or message.keys() != {"role", "content"}
                or message["role"] != role):
            raise ValueError
        string(message["content"])
    return messages[1]["content"], messages[0]["content"]


def run_worker(text, instruction, timeout):
    # A disposable process bounds native execution time and drops model state.
    # No user text on the command line, no inherited API token or native logs.
    env = {k: os.environ[k] for k in ("LS_MODEL_DIR", "LS_LIBRARY", "LS_GGUF", "PATH")
           if k in os.environ}
    child = subprocess.run(
        [sys.executable, "-I", "-B", __file__, "_rewrite"],
        input=json.dumps([text, instruction], ensure_ascii=False).encode(),
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, env=env, timeout=timeout)
    if child.returncode == 2:
        raise ValueError
    if child.returncode != 0 or not child.stdout:
        raise RuntimeError
    return child.stdout.decode("utf-8")


class Handler(BaseHTTPRequestHandler):
    server_version = "LocalScribe"
    sys_version = ""

    def log_message(self, *args):
        pass

    def send_error(self, code, *args):
        self.reply(code, "invalid_request")

    def reply(self, code, body):
        self.close_connection = True
        if isinstance(body, str):
            body = {"error": {"message": body}}
        payload = json.dumps(body, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(payload)

    def authorized(self):
        headers = self.headers.get_all("Authorization", [])
        return len(headers) == 1 and hmac.compare_digest(
            headers[0].encode("latin-1"), b"Bearer " + self.server.token)

    def do_GET(self):
        if not self.authorized():
            return self.reply(401, "unauthorized")
        if self.path == "/health":
            return self.reply(200, {"status": "ok"})
        if self.path == "/v1/models":
            return self.reply(200, {"object": "list", "data": [
                {"id": self.server.model, "object": "model", "owned_by": "local"}]})
        return self.reply(404, "not_found")

    def do_POST(self):
        if not self.authorized():
            return self.reply(401, "unauthorized")
        if self.path != "/v1/chat/completions":
            return self.reply(404, "not_found")
        lengths = self.headers.get_all("Content-Length", [])
        if ("Transfer-Encoding" in self.headers or "Content-Encoding" in self.headers
                or len(lengths) != 1 or not re.fullmatch(r"[0-9]{1,9}", lengths[0])):
            return self.reply(400, "invalid_body")
        if self.headers.get_content_type() != "application/json":
            return self.reply(415, "json_required")
        n = int(lengths[0])
        if n > MAX_BODY:
            return self.reply(413, "body_too_large")
        raw = self.rfile.read(n)
        if len(raw) != n:
            return self.reply(400, "incomplete_body")
        if not self.server.slot.acquire(blocking=False):
            return self.reply(429, "busy")
        try:
            text, instruction = parse_chat(raw, self.server.model)
            result = run_worker(text, instruction, self.server.inference_timeout)
        except (ValueError, RecursionError):
            return self.reply(400, "invalid_request")
        except subprocess.TimeoutExpired:
            return self.reply(504, "timeout")
        except (RuntimeError, OSError):
            return self.reply(503, "inference_failed")
        finally:
            self.server.slot.release()
        self.reply(200, {"object": "chat.completion", "model": self.server.model,
                         "choices": [{"index": 0, "finish_reason": "stop",
                                      "message": {"role": "assistant", "content": result}}]})


class Server(ThreadingHTTPServer):
    def __init__(self):
        self.token = load_token()
        self.model = os.getenv("LS_MODEL_ID", "localscribe")
        self.inference_timeout = int(os.getenv("LS_TIMEOUT", "90"))
        if not re.fullmatch(r"[A-Za-z0-9_.-]{1,100}", self.model) or not 1 <= self.inference_timeout <= 600:
            raise ValueError
        model_path(os.getenv("LS_GGUF", "model.gguf"), ".gguf")
        Engine()
        self.capacity = threading.BoundedSemaphore(8)
        self.slot = threading.BoundedSemaphore(1)
        super().__init__((os.getenv("LS_BIND", "127.0.0.1"), int(os.getenv("LS_PORT", "8787"))), Handler)

    def process_request(self, request, address):
        if not self.capacity.acquire(blocking=False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, address)
        except Exception:
            self.capacity.release()
            raise

    def process_request_thread(self, request, address):
        request.settimeout(10)
        deadline = threading.Timer(self.inference_timeout + 15, self.expire, args=[request])
        deadline.start()
        try:
            super().process_request_thread(request, address)
        finally:
            deadline.cancel()
            self.capacity.release()

    @staticmethod
    def expire(request):
        try:
            request.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass

    def handle_error(self, request, client_address):
        pass


def main():
    if sys.argv[1:] == ["_rewrite"]:
        text, instruction = json.loads(sys.stdin.buffer.read())
        result = Engine().rewrite(os.getenv("LS_GGUF", "model.gguf"), text, instruction)
        sys.stdout.buffer.write(result.encode())
        return
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("serve")
    cli = commands.add_parser("transcribe")
    cli.add_argument("wav", help="WAV path or - for stdin")
    cli.add_argument("--asr", required=True)
    cli.add_argument("--verifier", help="Optional Qwen3-ASR pack for X-ASR only")
    cli.add_argument("--language", default="auto")
    cli.add_argument("--mode", type=int, choices=range(4), default=1)
    cli.add_argument("--gguf")
    cli.add_argument("--instruction", default="Fix punctuation and remove fillers. Return only the revised text.")
    args = parser.parse_args()
    if args.command == "serve":
        with Server() as server:
            server.serve_forever()
    else:
        sys.stdout.buffer.write(Engine().transcribe(args).encode() + b"\n")


if __name__ == "__main__":
    try:
        main()
    except NeedsReview as review:
        sys.stdout.buffer.write(json.dumps(review.output, ensure_ascii=False).encode() + b"\n")
        sys.exit(3)
    except KeyboardInterrupt:
        pass
    except Exception as error:
        print("LocalScribe: check configuration, input and model compatibility.", file=sys.stderr)
        sys.exit(2 if isinstance(error, ValueError) else 1)
