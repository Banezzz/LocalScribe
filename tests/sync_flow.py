"""Run a real Apple client and server on a short-lived loopback port."""
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import threading

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "server"))
from profile_sync import SyncServer

with tempfile.TemporaryDirectory() as work:
    path = Path(work) / "profile.sqlite3"
    access = secrets.token_urlsafe()
    phrase = secrets.token_urlsafe()
    with SyncServer(("127.0.0.1", 0), path, access.encode()) as relay:
        worker = threading.Thread(target=relay.serve_forever, args=(0.05,))
        worker.start()
        try:
            url = f"http://127.0.0.1:{relay.server_port}/v1/sync"
            subprocess.run([sys.argv[1]], input=f"{url}\n{access}\n{phrase}\n", text=True,
                           check=True, timeout=60)
            data = path.read_bytes()
            assert b"LS1." in data
            for label in ("示例词典", "GitHub", "短句", phrase, access):
                assert label.encode() not in data, "Unexpected cleartext"
        finally:
            relay.shutdown()
            worker.join()
