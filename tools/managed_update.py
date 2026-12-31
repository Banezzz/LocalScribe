"""Opt-in desktop launcher for publisher-signed stable builds only (Python 3.10+)."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import plistlib
import re
import stat
import subprocess
import sys
import tempfile
import urllib.parse
import urllib.request
import zipfile

API = "https://api.github.com/repos/Banezzz/LocalScribe/releases?per_page=50"
VERSION = re.compile(r"v([0-9]{1,6})\.([0-9]{1,6})\.([0-9]{1,6})")
LIMIT = 384 * 1024 * 1024


def version(tag):
    match = VERSION.fullmatch(tag)
    return tuple(map(int, match.groups())) if match else None


def candidate(releases, system):
    pattern = {"Darwin": r"LocalScribe-notarized\.zip",
               "Windows": r"LocalScribe-windows-x64-[0-9a-f]{40}\.zip"}[system]
    options = []
    for item in releases:
        tag = item.get("tag_name", "")
        if item.get("draft") or item.get("prerelease") or not version(tag):
            continue
        for asset in item["assets"]:
            if (re.fullmatch(pattern, asset["name"]) and asset["state"] == "uploaded"
                    and re.fullmatch(r"sha256:[0-9a-f]{64}", asset.get("digest") or "")
                    and 0 < asset["size"] < LIMIT):
                options.append((tag, asset))
    return max(options, key=lambda x: version(x[0]), default=None)


class Redirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        dest = urllib.parse.urlsplit(newurl)
        if dest.scheme != "https" or dest.hostname not in (
                "github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com"):
            raise ValueError("Unexpected release host")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def download(opener, path, tag, asset):
    url = f"https://github.com/Banezzz/LocalScribe/releases/download/{tag}/{asset['name']}"
    digest = hashlib.sha256()
    with opener.open(url, timeout=90) as response, path.open("xb") as file:
        for chunk in iter(lambda: response.read(1024 * 1024), b""):
            if file.tell() + len(chunk) > asset["size"]:
                raise ValueError("Unexpected release size")
            digest.update(chunk)
            file.write(chunk)
    if path.stat().st_size != asset["size"] or "sha256:" + digest.hexdigest() != asset["digest"]:
        raise ValueError("Release digest mismatch")


def unpack(archive, dest):
    seen = set()
    with zipfile.ZipFile(archive) as package:
        members = package.infolist()
        if len(members) > 5000 or sum(m.file_size for m in members) > 1024**3:
            raise ValueError("Release is too large")
        for entry in members:
            name = entry.filename.rstrip("/")
            parts = name.split("/")
            if (not name or ":" in name or "\\" in name or name.casefold() in seen or
                    any(p in ("", ".", "..") or p.endswith((" ", ".")) for p in parts)
                    or stat.S_ISLNK(entry.external_attr >> 16)):
                raise ValueError("Unexpected archive member")
            seen.add(name.casefold())
        if platform.system() == "Darwin":
            subprocess.run(["/usr/bin/ditto", "-x", "-k", archive, dest], check=True)
        else:
            package.extractall(dest)


def verify(folder, tag, publisher, system):
    if system == "Darwin":
        app = folder / "LocalScribe.app"
        with (app / "Contents/Info.plist").open("rb") as file:
            info = plistlib.load(file)
        if (info["CFBundleIdentifier"] != "org.localscribe.desktop"
                or "v" + info["CFBundleShortVersionString"] != tag):
            raise ValueError("Unexpected application or version")
        subprocess.run(["/usr/bin/codesign", "--verify", "--deep", "--strict", app], check=True)
        details = subprocess.run(["/usr/bin/codesign", "-dv", "--verbose=4", app],
                                 check=True, capture_output=True, text=True)
        if not re.fullmatch(r"[A-Z0-9]{10}", publisher) or "TeamIdentifier=" + publisher not in details.stderr.splitlines():
            raise ValueError("Unexpected Apple team")
        subprocess.run(["/usr/sbin/spctl", "--assess", "--type", "execute", app], check=True)
        return app
    script = r"""
$ErrorActionPreference = 'Stop'
foreach ($name in 'LocalScribe.Windows.exe','LocalScribe.Windows.dll','localscribe.dll') {
    $file = Join-Path $env:LS_PACKAGE $name
    $s = Get-AuthenticodeSignature -LiteralPath $file
    if ($s.Status -ne 'Valid' -or !$s.TimeStamperCertificate -or
        $s.SignerCertificate.Subject -cne $env:LS_PUBLISHER) { throw 'Untrusted publisher' }
}
$binary = Join-Path $env:LS_PACKAGE 'LocalScribe.Windows.exe'
$v = [Diagnostics.FileVersionInfo]::GetVersionInfo($binary).ProductVersion.Split('+')[0]
if ($v -ne $env:LS_VERSION) { throw 'Wrong version' }
"""
    shell = Path(os.environ["SystemRoot"]) / "System32/WindowsPowerShell/v1.0/powershell.exe"
    subprocess.run([shell, "-NoProfile", "-NonInteractive", "-Command", script], check=True,
                   env={**os.environ, "LS_PACKAGE": str(folder), "LS_PUBLISHER": publisher, "LS_VERSION": tag[1:]})
    return folder / "LocalScribe.Windows.exe"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--publisher", required=True, help="Trusted Apple Team ID or exact Windows signer Subject")
    parser.add_argument("--launch", action="store_true", help="Launch the verified installed version after checking")
    options = parser.parse_args()
    system = platform.system()
    if system not in ("Windows", "Darwin"):
        parser.error("Use this launcher on Windows or macOS")
    root = Path.home() / ".localscribe" / "releases"
    root.mkdir(exist_ok=True, parents=True, mode=0o700)
    current = max((p.name for p in root.iterdir() if p.is_dir() and not p.is_symlink() and version(p.name)),
                  key=version, default=None)
    opener = urllib.request.build_opener(Redirect)
    try:
        with opener.open(API, timeout=15) as response:
            update = candidate(json.loads(response.read(2*1024*1024)), system)
        if update and (not current or version(update[0]) > version(current)):
            tag, asset = update
            with tempfile.TemporaryDirectory(dir=root) as stage:
                archive, app = Path(stage)/"package.zip", Path(stage)/"app"
                download(opener, archive, tag, asset)
                unpack(archive, app)
                verify(app, tag, options.publisher, system)
                app.rename(root / tag)
                current = tag
    except (OSError, ValueError, KeyError, subprocess.CalledProcessError, zipfile.BadZipFile):
        if not current:
            raise SystemExit("Cannot install a verified stable version.")
        print("Update unavailable. Checking previously installed copy.", file=sys.stderr)
    if not current:
        raise SystemExit("No signed stable package is available. Preview packages are not installed automatically.")
    application = verify(root / current, current, options.publisher, system)
    print(application)
    if options.launch:
        if system == "Darwin":
            subprocess.run(["/usr/bin/open", application], check=True)
        else:
            subprocess.Popen([str(application)], cwd=application.parent)


if __name__ == "__main__":
    main()
