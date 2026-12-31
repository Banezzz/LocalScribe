"""Build versioned, deterministic speech packs from checksummed upstream assets."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import struct
import tarfile
import tempfile
import urllib.parse

BLOCK = 1024 * 1024


def chunks(stream):
    return iter(lambda: stream.read(BLOCK), b"")


def catalog(root):
    entries = json.loads((root / "dual.json").read_text(encoding="utf-8"))
    seen = set()
    for item in entries:
        tag = item["tag"]
        if tag in seen or tag not in range(3, 7) or item["filename"] != item["id"]+".lsasr":
            raise ValueError("Invalid engine choice")
        seen.add(tag)
        for name in item["files"] + [item["filename"]]:
            if "\\" in name or ":" in name or name.startswith("/") or ".." in name.split("/"):
                raise ValueError("Unexpected member path")
        for component in item.get("parts", [item.get("archive")]):
            url = urllib.parse.urlsplit(component["url"])
            if (url.scheme != "https" or url.netloc not in ("github.com", "huggingface.co")
                    or len(bytes.fromhex(component["sha256"])) != 32):
                raise ValueError("Invalid download")
    return entries


def fetch(opener, source, path):
    expected = source.get("size", source.get("bytes"))
    digest = hashlib.sha256()
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("xb") as target, opener.open(source["url"], timeout=180) as remote:
        for chunk in chunks(remote):
            if target.tell()+len(chunk) > expected:
                raise ValueError("Unexpected download length")
            target.write(chunk)
            digest.update(chunk)
    if path.stat().st_size != expected or digest.hexdigest() != source["sha256"]:
        raise ValueError("Source length or SHA-256 mismatch")


def extract(archive, item, folder):
    # Read just the data files. Never unpack links, scripts or caller-selected paths.
    pending = set(item["files"])
    base = item["archive"]["url"].split("/")[-1][:-8]
    with tarfile.open(archive, mode="r|bz2") as package:
        for member in package:
            name = member.name
            if name.startswith("./"):
                name = name[2:]
            if not name.startswith(base + "/"):
                continue
            name = name[len(base)+1:]
            if name not in pending:
                continue
            if not member.isfile() or not 0 < member.size <= 2**31:
                raise ValueError("Invalid ASR archive member")
            path = folder / name
            path.parent.mkdir(parents=True, exist_ok=True)
            with package.extractfile(member) as src, path.open("xb") as dst:
                shutil.copyfileobj(src, dst, BLOCK)
            pending.remove(name)
    if pending:
        raise ValueError("Missing model components: " + ", ".join(sorted(pending)))


def assemble(folder, item, dest):
    with dest.open("xb") as out:
        out.write(struct.pack("<4sB", b"LSA2", item["tag"]))
        for name in item["files"]:
            src = folder / name
            out.write(struct.pack("<Q", src.stat().st_size))
            with src.open("rb") as stream:
                shutil.copyfileobj(stream, out, BLOCK)


def fingerprint(path):
    checksum = hashlib.blake2b(digest_size=32)
    with path.open("rb") as stream:
        for data in chunks(stream):
            checksum.update(data)
    return checksum.hexdigest()


def verify(path, item):
    if path.stat().st_size != item["bytes"] or fingerprint(path) != item["blake2b"]:
        raise ValueError("Model package verification failed")


def install(opener, item, root, check):
    target = root / item["filename"]
    if check or target.exists():
        verify(target, item)
        print(f"Verified {target}")
        return
    root.mkdir(exist_ok=True, parents=True)
    print(f"Preparing {item['name']} ({item['bytes']/1e6:.1f} MB)", flush=True)
    with tempfile.TemporaryDirectory(dir=root) as work:
        folder = Path(work)
        staged = folder / item["filename"]
        if "archive" in item:
            archive = folder / "upstream.tar.bz2"
            fetch(opener, item["archive"], archive)
            extract(archive, item, folder)
            archive.unlink()
        else:
            for component in item["parts"]:
                if component["name"] not in item["files"]:
                    raise ValueError("Unexpected component name")
                fetch(opener, component, folder / component["name"])
        assemble(folder, item, staged)
        verify(staged, item)
        os.link(staged, target)
        target.chmod(0o644)
    print(f"Installed {target}")
