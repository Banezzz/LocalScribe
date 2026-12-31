"""Standalone single-profile encrypted relay. Only the clients know the passphrase."""
from contextlib import closing
from hashlib import sha256
import hmac
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import os
from pathlib import Path
import re
import sqlite3
import threading

MAX_BODY = 96 * 1024
FORMAT = re.compile(rb"LS1\.(?:[0-9a-f]{2}){57,33337}")


def etag(payload):
    return '"' + sha256(payload).hexdigest() + '"'


class Profile:
    def __init__(self, path):
        self.path = path
        with closing(sqlite3.connect(path)) as db, db:
            db.execute("CREATE TABLE IF NOT EXISTS profile (id INTEGER PRIMARY KEY CHECK(id=1), body BLOB NOT NULL)")

    def get(self):
        with closing(sqlite3.connect(self.path)) as db:
            row = db.execute("SELECT body FROM profile WHERE id=1").fetchone()
        return row[0] if row else None

    def put(self, body, previous):
        # Serialize the comparison and write even if multiple workers share the database.
        with closing(sqlite3.connect(self.path, timeout=3)) as db, db:
            db.execute("BEGIN IMMEDIATE")
            row = db.execute("SELECT body FROM profile WHERE id=1").fetchone()
            if (etag(row[0]) if row else "*") != previous:
                return 412
            db.execute("INSERT INTO profile(id,body) VALUES(1,?) "
                       "ON CONFLICT(id) DO UPDATE SET body=excluded.body", (body,))
            return 200 if row else 201


class SyncRequest(BaseHTTPRequestHandler):
    server_version = "LocalScribe"
    sys_version = ""

    def log_message(self, *args):
        pass

    def respond(self, status, data=b"", revision=None):
        self.close_connection = True
        self.send_response(status)
        self.send_header("Content-Type", "text/plain")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("Connection", "close")
        if revision is not None:
            self.send_header("ETag", revision)
        self.end_headers()
        if data:
            self.wfile.write(data)

    def send_error(self, code, *args):
        self.respond(code)

    def allowed(self):
        headers = self.headers.get_all("Authorization", [])
        if len(headers) != 1 or not hmac.compare_digest(
                headers[0].encode("latin-1"), b"Bearer " + self.server.access):
            self.respond(401)
            return False
        if self.path != "/v1/sync":
            self.respond(404)
            return False
        return True

    def do_GET(self):
        if not self.allowed():
            return
        try:
            data = self.server.profile.get()
        except sqlite3.Error:
            return self.respond(503)
        if data is None:
            return self.respond(404)
        self.respond(200, data, etag(data))

    def do_PUT(self):
        if not self.allowed():
            return
        if self.headers.get_content_type() != "text/plain":
            return self.respond(415)
        if "Transfer-Encoding" in self.headers or "Content-Encoding" in self.headers:
            return self.respond(400)
        lengths = self.headers.get_all("Content-Length", [])
        if len(lengths) != 1 or not re.fullmatch(r"[0-9]{1,9}", lengths[0]):
            return self.respond(411)
        size = int(lengths[0])
        if size > MAX_BODY:
            return self.respond(413)
        new = self.headers.get_all("If-None-Match", [])
        old = self.headers.get_all("If-Match", [])
        if new == ["*"] and not old:
            previous = "*"
        elif not new and len(old) == 1 and re.fullmatch(r'"[0-9a-f]{64}"', old[0]):
            previous = old[0]
        else:
            return self.respond(428)
        body = self.rfile.read(size)
        if len(body) != size or not FORMAT.fullmatch(body):
            return self.respond(400)
        try:
            status = self.server.profile.put(body, previous)
        except sqlite3.Error:
            return self.respond(503)
        return self.respond(status, revision=etag(body) if status in (200, 201) else None)


class SyncServer(ThreadingHTTPServer):
    def __init__(self, endpoint, path, access):
        if not re.fullmatch(rb"[!-~]{16,4096}", access):
            raise ValueError("Invalid transport credential")
        self.access = access
        self.profile = Profile(path)
        self.capacity = threading.BoundedSemaphore(8)
        super().__init__(endpoint, SyncRequest)

    def process_request(self, request, address):
        if not self.capacity.acquire(blocking=False):
            return self.shutdown_request(request)
        try:
            request.settimeout(12)
            super().process_request(request, address)
        except Exception:
            self.capacity.release()
            raise

    def process_request_thread(self, request, address):
        try:
            super().process_request_thread(request, address)
        finally:
            self.capacity.release()

    def handle_error(self, request, client_address):
        pass


if __name__ == "__main__":
    os.umask(0o077)
    try:
        secret = Path(os.environ["LS_SYNC_TOKEN_FILE"]).read_bytes().rstrip(b"\r\n")
        bind = os.getenv("LS_SYNC_BIND", "127.0.0.1")
        port = int(os.getenv("LS_SYNC_PORT", "8788"))
        with SyncServer((bind, port), os.getenv("LS_SYNC_DB", "profile.sqlite3"), secret) as server:
            server.serve_forever()
    except KeyboardInterrupt:
        pass
    except (OSError, KeyError, ValueError, sqlite3.Error):
        raise SystemExit("Check sync credential file, data directory and listener settings.")
