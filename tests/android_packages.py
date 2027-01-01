"""Check the single APK and optional output of the real Android X160 importer."""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import zipfile

root = Path(__file__).resolve().parents[1]
folder = root / "android/build/outputs/apk"
voice = json.loads((root / "models/voice.json").read_text(encoding="utf-8"))
streaming = json.loads((root / "models/dual.json").read_text(encoding="utf-8"))
fast = next(item for item in streaming if item["id"] == "x-asr-160")


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def verify_weight(stream, record):
    sha = hashlib.sha256()
    blake = hashlib.blake2b(digest_size=32)
    size = 0
    for part in iter(lambda: stream.read(1 << 20), b""):
        size += len(part)
        sha.update(part)
        if "blake2b" in record:
            blake.update(part)
    require(size == record["bytes"], "Wrong model size")
    require(sha.hexdigest() == record["sha256"], "Wrong model SHA-256")
    if "blake2b" in record:
        require(blake.hexdigest() == record["blake2b"], "Wrong converted model BLAKE2b")


def verify_elf(data, name):
    # zipalign alone cannot validate the ELF segments of compressed libraries.
    require(data[:6] == b"\x7fELF\x02\x01" and struct.unpack_from("<H", data, 18)[0] == 183,
            "Not a little-endian arm64 library: " + name)
    offset, = struct.unpack_from("<Q", data, 32)
    stride, count = struct.unpack_from("<HH", data, 54)
    require(stride >= 56 and offset + count * stride <= len(data), "Invalid ELF header: " + name)
    loads = 0
    for index in range(count):
        kind, _, pos, address, _, _, _, alignment = struct.unpack_from("<II6Q", data, offset + index * stride)
        if kind == 1:
            loads += 1
            require(alignment >= 16384 and (address - pos) % 16384 == 0,
                    "ELF segment incompatible with 16 KiB pages: " + name)
    require(loads > 0, "No ELF load segments: " + name)


def verify_resources(pkg):
    lexicon = pkg.getinfo("assets/mobile.lex")
    require(lexicon.compress_type == zipfile.ZIP_DEFLATED, "Uncompressed mobile dictionary")
    data = pkg.read(lexicon)
    require(data == (root / "keyboard/mobile.lex").read_bytes(), "Wrong mobile dictionary")
    digest = hashlib.sha256(data).hexdigest().encode("ascii")
    require(pkg.read("assets/mobile.lex.sha256") in (digest, digest + b"\n"),
            "Wrong dictionary SHA-256")
    for attribution in (root / "licenses").rglob("*"):
        if attribution.is_file():
            name = attribution.relative_to(root).as_posix()
            require(pkg.read("assets/" + name) == attribution.read_bytes(), "Wrong attribution " + name)


def verify_apk(apk):
    with zipfile.ZipFile(apk) as pkg:
        files = set(pkg.namelist())
        require(len(files) == len(pkg.namelist()), "Duplicate package member")
        for model in ("catalog.json", "onnx.json", "dual.json", "voice.json", "professional.txt"):
            require(pkg.read("assets/" + model) == (root / "models" / model).read_bytes(),
                    "Unexpected model manifest " + model)
        verify_resources(pkg)

        weights = {"assets/x-asr-160.lsasr": fast}
        for filename in ("speaker.onnx", "segment.onnx"):
            weights["assets/" + filename] = next(row for row in voice if row["file"] == filename)
        extensions = (".onnx", ".onnx.data", ".bz2", ".bin", ".lsasr", ".gguf", ".pcm", ".wav",
                      ".p12", ".jks", ".keystore", ".key", ".token")
        require({f for f in files if f.lower().endswith(extensions)} == set(weights),
                "Unexpected or missing weights or sensitive content")
        for name, record in weights.items():
            require(pkg.getinfo(name).compress_type == zipfile.ZIP_DEFLATED, "Uncompressed model: " + name)
            with pkg.open(name) as stream:
                verify_weight(stream, record)
        prefix = "lib/arm64-v8a/lib"
        for name in ("localscribe", "sherpa-onnx-c-api", "onnxruntime"):
            require(prefix + name + ".so" in files, "Missing " + name)
        for name in files:
            if not name.endswith(".so"):
                continue
            require(name.startswith(prefix), "Unexpected native library: " + name)
            require(pkg.getinfo(name).compress_type == zipfile.ZIP_DEFLATED, "Uncompressed library: " + name)
            data = pkg.read(name)
            verify_elf(data, name)
            if name == prefix + "localscribe.so":
                for owner, methods in (("KeyboardLexicon", ("mapAsset", "candidates", "release")),
                                       ("VoiceEngine", ("open", "embed", "segments", "split", "close")),
                                       ("Session", ("packageKind",))):
                    for method in methods:
                        symbol = "Java_org_localscribe_" + owner + "_" + method
                        require(symbol.encode() in data, "Missing JNI binding " + symbol)
        size = apk.stat().st_size
        print(apk.name, size, "bytes, models and libraries verified")
        require(size <= 210_000_000, "APK exceeds 210 MB")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--release", action="store_true")
    parser.add_argument("--x160", type=Path, help="Verify the Java conversion result")
    args = parser.parse_args()
    if args.x160:
        with args.x160.open("rb") as result:
            verify_weight(result, fast)
    variant = "release" if args.release else "preview"
    apks = list((folder / variant).glob("*.apk"))
    require(len(apks) == 1, "Expected a single " + variant + " APK")
    verify_apk(apks[0])
