"""Run with LS_LIBRARY, LS_MODEL_DIR and LS_GGUF pointing at a local build."""
import http.client
import json
import os
import pathlib
import secrets
import sys
import threading

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "server"))
from localscribe import Server

os.environ.pop("LS_TOKEN_FILE", None)
os.environ.update(LS_PORT="0", LS_BIND="127.0.0.1", LS_TOKEN=secrets.token_urlsafe(),
                  LS_MODEL_ID="localscribe")
request = {"model": "localscribe", "messages": [
    {"role": "system", "content": "Translate into English. Only return the translation."},
    {"role": "user", "content": "我们明天下午三点开会。"}
], "temperature": 0, "stream": False}

with Server() as api:
    worker = threading.Thread(target=api.serve_forever, kwargs={"poll_interval": 0.05})
    worker.start()
    try:
        for auth, expected in ((False, 401), (True, 200)):
            client = http.client.HTTPConnection(*api.server_address, timeout=100)
            headers = {"Content-Type": "application/json"}
            if auth:
                headers["Authorization"] = "Bearer " + os.environ["LS_TOKEN"]
            client.request("POST", "/v1/chat/completions", json.dumps(request).encode(), headers)
            reply = client.getresponse()
            assert reply.status == expected, reply.status
            assert reply.getheader("Cache-Control") == "no-store"
            body = json.loads(reply.read())
            client.close()
            if auth:
                content = body["choices"][0]["message"]["content"].lower()
                assert "tomorrow" in content and ("3" in content or "three" in content), content
            print(f"Self-hosted API: {expected} OK")
    finally:
        api.shutdown()
        worker.join()
