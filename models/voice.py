"""Fetch only the opt-in Android voice models. Never read or upload recordings."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import tempfile
import urllib.request

from download import HTTPSRedirects
from dual_models import chunks, fetch

ROOT = Path(__file__).resolve().parent


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dest", type=Path, default=ROOT.parent / "server" / "models")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    items = json.loads((ROOT / "voice.json").read_text(encoding="utf-8"))
    if sorted(row["file"] for row in items) != ["separate.onnx", "speaker.onnx"]:
        parser.error("Unexpected voice catalog")
    for row in items:
        if not row["url"].startswith("https://huggingface.co/"):
            parser.error("Invalid model source")
        target = args.dest / row["file"]
        if args.check or target.exists():
            if not target.is_file() or target.stat().st_size != row["bytes"]:
                parser.error(f"Missing or incomplete model: {target.name}")
            digest = hashlib.sha256()
            with target.open("rb") as stream:
                for block in chunks(stream):
                    digest.update(block)
            if digest.hexdigest() != row["sha256"]:
                parser.error(f"Checksum mismatch: {target.name}")
        else:
            args.dest.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(dir=args.dest) as temp:
                staged = Path(temp) / row["file"]
                fetch(urllib.request.build_opener(HTTPSRedirects), row, staged)
                os.link(staged, target)
        print(f"Verified {target}")


if __name__ == "__main__":
    main()
