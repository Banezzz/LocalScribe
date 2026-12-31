from pathlib import Path
import hashlib
import json
import zipfile

root = Path(__file__).resolve().parents[1]
folder = root / 'android/build/outputs/apk'
catalog = json.loads((root / 'models/catalog.json').read_text(encoding="utf-8"))
base = next(item for item in catalog if item["id"] == "base-q5_1")
streaming = json.loads((root / 'models/dual.json').read_text(encoding="utf-8"))
fast = next(item for item in streaming if item["id"] == "x-asr-160")


def require(ok, message):
    if not ok:
        raise SystemExit(message)


for flavor in ("offline", "connected", "trial"):
    apk, = (folder / flavor / "preview").glob("*.apk")
    with zipfile.ZipFile(apk) as pkg:
        files = set(pkg.namelist())
        require(len(files) == len(pkg.namelist()), "Duplicate package member")
        for model in ("catalog.json", "onnx.json", "dual.json", "professional.txt"):
            require(pkg.read("assets/" + model) == (root / "models" / model).read_bytes(),
                    "Unexpected model manifest " + model)
        for lib in ("localscribe", "sherpa-onnx-c-api", "onnxruntime"):
            require("lib/arm64-v8a/lib" + lib + ".so" in files, "Missing " + lib)
        assets = [s for s in files if s.startswith("assets/") and
                  s.lower().endswith((".bin",".lsasr",".gguf",".pcm",".wav",".p12",".jks",".key",".token"))]
        if flavor == "trial":
            require(len(assets) == 2, "Expected exactly two trial weights")
            for item in (base, fast):
                key = "assets/" + item["filename"]
                require(key in assets and pkg.getinfo(key).file_size == item["bytes"],
                        "Unexpected trial model size")
                digest = hashlib.sha256()
                with pkg.open(key) as data:
                    for block in iter(lambda: data.read(1 << 20), b""):
                        digest.update(block)
                require(digest.hexdigest() == item["sha256"], "Unexpected trial model digest")
            require("assets/licenses/X-ASR.txt" in files, "Missing model notice")
            require(pkg.read("assets/licenses/Whisper-weights.txt") ==
                    (root / 'licenses/Whisper-weights.txt').read_bytes(), "Missing upstream license")
        else:
            require(not assets, "Standard build must not bundle weights or sensitive content")
        print(flavor, apk.name, apk.stat().st_size, "bytes, models and libraries verified")
