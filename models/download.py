"""List, verify or install local models. No third-party Python packages needed."""
import argparse
import hashlib
import json
from pathlib import Path
import tempfile
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parent


def read_catalog():
    records = json.loads((ROOT / "catalog.json").read_text(encoding="utf-8"))
    catalog = {}
    for entry in records:
        name = entry["filename"]
        url = urllib.parse.urlsplit(entry["url"])
        if (url.scheme != "https" or url.netloc != "huggingface.co" or
                name != Path(name).name or not name.endswith((".bin", ".gguf")) or
                not url.path.endswith("/" + name) or entry["id"] in catalog or
                len(bytes.fromhex(entry["sha256"])) != 32 or entry["bytes"] <= 0):
            raise ValueError("Invalid catalog")
        catalog[entry["id"]] = entry
    return catalog


def verify(file, record):
    if file.stat().st_size != record["bytes"]:
        raise ValueError(f"{file.name}: unexpected file size")
    digest = hashlib.sha256()
    with file.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    if digest.hexdigest() != record["sha256"]:
        raise ValueError(f"{file.name}: SHA-256 mismatch")


class HTTPSRedirects(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        if urllib.parse.urlsplit(newurl).scheme != "https":
            raise ValueError("Insecure redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def install(record, root, check):
    path = root / record["filename"]
    if path.exists() or check:
        verify(path, record)
        print(f"Verified {path}")
        return
    root.mkdir(exist_ok=True, parents=True)
    opener = urllib.request.build_opener(HTTPSRedirects)
    print(f"Fetching {record['name']} ({record['bytes'] / 1e6:.1f} MB)", flush=True)
    with tempfile.TemporaryDirectory(dir=root) as tmp:
        staged = Path(tmp) / path.name
        with opener.open(record["url"], timeout=90) as response, staged.open("xb") as stream:
            for chunk in iter(lambda: response.read(1024 * 1024), b""):
                if stream.tell() + len(chunk) > record["bytes"]:
                    raise ValueError("Download exceeded expected length")
                stream.write(chunk)
        verify(staged, record)
        # Publish only a verified file. Do not overwrite an existing or concurrent install.
        import os
        os.link(staged, path)
        path.chmod(0o644)
    print(f"Installed {path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("models", nargs="*", help="Catalog IDs. Omit to list.")
    parser.add_argument("--dest", type=Path, default=ROOT.parent / "server" / "models")
    parser.add_argument("--check", action="store_true", help="Verify existing files without network access")
    args = parser.parse_args()
    catalog = read_catalog()
    if not args.models:
        for key, entry in catalog.items():
            print(f"{key:24} {entry['bytes'] / 1e6:7.1f} MB  {entry['note']}")
    for key in args.models:
        if key not in catalog:
            parser.error(f"Unknown model: {key}")
        try:
            install(catalog[key], args.dest, args.check)
        except (ValueError, OSError) as exc:
            parser.exit(1, f"{key}: {exc}\n")


if __name__ == "__main__":
    main()
