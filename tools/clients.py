"""Validate the same client archives in CI and in the final release folder."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import plistlib
import re
import shutil
import struct
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
MAC_INFO = plistlib.loads((ROOT / "apple/Mac/Info.plist").read_bytes())
VERSION = MAC_INFO["LSReleaseVersion"]
BUILD = MAC_INFO["CFBundleVersion"]
TAG = "v" + VERSION
ANDROID = "LocalScribe-Android-arm64.apk"
MAC = "LocalScribe-macOS-arm64.zip"
WIN = "LocalScribe-windows-x64.zip"
PHONE = "LocalScribe-iOS-arm64-unsigned.ipa"
SIM = "LocalScribe-iOS-Simulator-arm64.zip"
ARTIFACTS = {
    "Android-arm64-preview": ANDROID,
    "macOS-arm64": MAC,
    "Windows-x64": WIN,
    "iOS-arm64-unsigned": PHONE,
    "iOS-Simulator-arm64": SIM,
}


def require(test, message):
    if not test:
        raise SystemExit(message)


def sha(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for data in iter(lambda: stream.read(1 << 20), b""):
            digest.update(data)
    return digest.hexdigest()


def binary(bundle, path, magic):
    with bundle.open(path) as item:
        require(item.read(len(magic)) == magic, "Wrong executable format: " + path)


def apple(bundle, name):
    mobile = name != MAC
    prefix = ("Payload/" if name == PHONE else "") + "LocalScribe.app/"
    head = prefix if mobile else prefix + "Contents/"
    platform = "iphoneos" if name == PHONE else "iphonesimulator"
    identifier = "org.localscribe.mobile" if mobile else "org.localscribe.desktop"

    def verify(base, app_id, executable):
        info = plistlib.loads(bundle.read(base + "Info.plist"))
        require(info["CFBundleIdentifier"] == app_id and info["CFBundleExecutable"] == executable,
                "Wrong app identity in " + name)
        require(info["LSReleaseVersion"] == VERSION and info["CFBundleVersion"] == BUILD
                and info["CFBundleShortVersionString"] == VERSION.split("-")[0], "Wrong version in " + name)
        path = base + ("" if mobile else "MacOS/") + executable
        require(bundle.getinfo(path).external_attr >> 16 & 0o111, "Not executable: " + path)
        with bundle.open(path) as item:
            magic, cpu = struct.unpack("<II", item.read(8))
            require(magic == 0xfeedfacf and cpu == 0x100000c, "Expected arm64: " + path)
        if mobile:
            require(info["DTPlatformName"] == platform and info["LocalScribeGroup"] == "group." + identifier,
                    "Wrong iOS environment in " + name)

    verify(head, identifier, "LocalScribe")
    if mobile:
        ext = head + "PlugIns/ScribeKeyboard.appex/"
        verify(ext, identifier + ".keyboard", "ScribeKeyboard")
        require(bundle.read(ext + "mobile.lex") == (ROOT / "keyboard/mobile.lex").read_bytes(),
                "Wrong packaged keyboard dictionary in " + name)
    else:
        for lib in ["liblocalscribe", "libonnxruntime", "libsherpa-onnx-c-api"]:
            require(bundle.getinfo(head + "Frameworks/" + lib + ".dylib").file_size > 0, "Missing " + lib)
    for resource in ["catalog.json", "professional.txt"]:
        path = head + ("" if mobile else "Resources/") + resource
        require(bundle.read(path) == (ROOT / "models" / resource).read_bytes(), "Wrong " + resource)


def windows(bundle):
    for filename in ["LocalScribe.Windows.exe", "LocalScribe.Windows.dll", "localscribe.dll",
                     "sherpa-onnx-c-api.dll", "onnxruntime.dll", "coreclr.dll"]:
        binary(bundle, filename, b"MZ")
    content = json.loads(bundle.read("LocalScribe.Windows.deps.json"))
    require("LocalScribe.Windows/" + VERSION in content["libraries"]
            and content["runtimeTarget"]["name"].endswith("/win-x64"), "Wrong Windows version or runtime")


def tool(name):
    sdk = Path(os.environ.get("ANDROID_HOME", "")) / "build-tools" / "35.0.0"
    if (sdk / name).is_file():
        return str(sdk / name)
    if shutil.which(name):
        return name
    raise SystemExit("Missing Android build tool: " + name)


def android(path, bundle, release):
    def report(*args):
        return subprocess.check_output([tool(args[0]), *args[1:], path], text=True)

    badge = report("aapt", "dump", "badging")
    require(badge.startswith("package: name='org.localscribe.keyboard' versionCode='" + BUILD +
                             "' versionName='" + VERSION + "'") and "application-debuggable" not in badge,
            "Wrong APK identity or debuggable build")
    permissions = report("aapt", "dump", "permissions")
    require("android.permission.RECORD_AUDIO" in permissions and "android.permission.INTERNET" not in permissions,
            "Unexpected APK permissions")
    require(bundle.read("assets/mobile.lex") == (ROOT / "keyboard/mobile.lex").read_bytes(), "Wrong APK lexicon")
    require(path.stat().st_size <= 210_000_000, "Oversize APK")
    report("zipalign", "-c", "-P", "16", "4")
    cert = report("apksigner", "verify", "--print-certs")
    if release:
        expected = (ROOT / "android/preview-certificate.sha256").read_text().strip()
        actual = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)$", cert, re.M)
        require(actual == [expected], "Unexpected Android preview identity")


def find_clients(folder, ci):
    if ci:
        require({p.name for p in folder.iterdir()} == set(ARTIFACTS), "Unexpected or missing CI artifacts")
        found = {}
        for artifact, name in ARTIFACTS.items():
            items = list((folder / artifact).iterdir())
            require(len(items) == 1 and items[0].name == ("LocalScribe-preview.apk" if name == ANDROID else name),
                    "Missing, extra or misnamed build in " + artifact)
            found[name] = items[0]
        return found
    entries = {p.name for p in folder.iterdir()} - {"SHA256SUMS"}
    require(entries == set(ARTIFACTS.values()), "Wrong release set: " + str(entries ^ set(ARTIFACTS.values())))
    return {name: folder / name for name in ARTIFACTS.values()}


def check(folder, ci):
    require(re.fullmatch(r"\d+\.\d+\.\d+-preview\.\d+", VERSION), "Scope is preview builds only")
    checksums = []
    for name, path in sorted(find_clients(folder, ci).items()):
        require(path.is_file() and not path.is_symlink(), "Expected regular archive: " + name)
        with zipfile.ZipFile(path) as bundle:
            members = bundle.namelist()
            require(len(set(members)) == len(members) and not bundle.testzip(), "Corrupt archive: " + name)
            require(not any(n.lower().endswith((".jks", ".p12", ".keystore", ".mobileprovision", ".pfx"))
                            for n in members), "Unexpected signing material: " + name)
            if name == ANDROID:
                android(path, bundle, not ci)
            elif name == WIN:
                windows(bundle)
            else:
                apple(bundle, name)
        checksums.append(sha(path) + "  " + name + "\n")
        print(name, path.stat().st_size, VERSION, "OK")
    return "".join(checksums)


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("action", choices=("check-ci", "manifest", "release"))
    cli.add_argument("folder", type=Path)
    cli.add_argument("--notes", type=Path)
    cli.add_argument("--commit")
    args = cli.parse_args()
    sums = check(args.folder, args.action == "check-ci")
    if args.action == "check-ci":
        return
    manifest = args.folder / "SHA256SUMS"
    if args.action == "manifest":
        with manifest.open("x", encoding="ascii") as dest:
            dest.write(sums)
        return
    require(not manifest.is_symlink() and manifest.read_bytes() == sums.encode("ascii"), "Checksum mismatch")
    require(args.notes and args.notes.is_file(), "Missing release notes")
    require(args.commit and re.fullmatch("[0-9a-f]{40}", args.commit), "Supply the full verified merge SHA")
    head = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
    repo = "Banezzz/LocalScribe"
    live = subprocess.check_output(["gh", "api", "repos/" + repo + "/branches/main",
                                    "--jq", ".commit.sha"], text=True).strip()
    require(head == live == args.commit, "Local or remote main moved")
    subprocess.run(["gh", "release", "create", TAG, "--repo", repo, "--prerelease",
                    "--target", args.commit, "--title", "LocalScribe " + VERSION + " · 四端预览版",
                    "--notes-file", args.notes, *[args.folder / n for n in ARTIFACTS.values()], manifest],
                   check=True)


if __name__ == "__main__":
    main()
