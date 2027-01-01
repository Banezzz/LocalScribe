"""Fetch verified voice models or prepare the offline Android bundle. Never read or upload recordings."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import tempfile
import tarfile
import shutil
import urllib.request

from download import HTTPSRedirects, read_catalog
from dual_models import assemble, chunks, extract, fetch, verify

ROOT = Path(__file__).resolve().parent


def data_hash(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in chunks(stream):
            digest.update(block)
    return digest.hexdigest()


def stage(opener, row, staged):
    if "archive" not in row:
        prefix = ("https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
                  if row["file"] == "x160.tar.bz2" else "https://huggingface.co/")
        if not row["url"].startswith(prefix):
            raise ValueError("Invalid voice model source")
        fetch(opener, row, staged)
        return
    item = row["archive"]
    if not item["url"].startswith("https://github.com/k2-fsa/sherpa-onnx/releases/download/"):
        raise ValueError("Unexpected segmentation source")
    archive = staged.with_suffix(".tar.bz2")
    fetch(opener, item, archive)
    with tarfile.open(archive, mode="r|bz2") as package:
        for member in package:
            if member.name != item["member"]:
                continue
            if not member.isfile() or member.size != row["bytes"]:
                raise ValueError("Unexpected segmentation model size")
            with package.extractfile(member) as src, staged.open("xb") as out:
                shutil.copyfileobj(src, out, 1 << 20)
            break
    if not staged.is_file() or data_hash(staged) != row["sha256"]:
        raise ValueError("Missing or damaged segmentation model")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dest", type=Path)
    parser.add_argument("--android", action="store_true",
                        help="Prepare assembled X160, speaker and segmentation for the APK")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    items = json.loads((ROOT / "voice.json").read_text(encoding="utf-8"))
    if sorted(row["file"] for row in items) != ["segment.onnx", "separate.onnx", "speaker.onnx"]:
        parser.error("Unexpected voice catalog")
    if args.android:
        args.dest = args.dest or ROOT.parent / "android" / ".gradle" / "offline-models"
        fast = read_catalog()["x-asr-160"]
        items = [dict(fast, file=fast["filename"])] + [
            row for row in items if row["file"] != "separate.onnx"]
        # Verify or fetch the archive once, keeping it for the Java importer regression.
        if not args.check and not (args.dest / fast["filename"]).exists():
            items.insert(0, dict(fast["archive"], file="x160.tar.bz2"))
    else:
        args.dest = args.dest or ROOT.parent / "server" / "models"
    for row in items:
        target = args.dest / row["file"]
        if args.check or target.exists():
            if not target.is_file() or target.stat().st_size != row["bytes"]:
                parser.error(f"Missing or incomplete model: {target.name}")
            if data_hash(target) != row["sha256"]:
                parser.error(f"Checksum mismatch: {target.name}")
        else:
            args.dest.mkdir(parents=True, exist_ok=True)
            with tempfile.TemporaryDirectory(dir=args.dest) as temp:
                staged = Path(temp) / row["file"]
                if row["file"] == "x-asr-160.lsasr":
                    extract(args.dest / "x160.tar.bz2", row, staged.parent)
                    assemble(staged.parent, row, staged)
                    verify(staged, row)
                    if data_hash(staged) != row["sha256"]:
                        parser.error("X160 SHA-256 mismatch")
                else:
                    stage(urllib.request.build_opener(HTTPSRedirects), row, staged)
                os.link(staged, target)
        print(f"Verified {target}")


if __name__ == "__main__":
    main()
