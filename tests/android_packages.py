from pathlib import Path
import hashlib
import json
import sys
import zipfile

root = Path(__file__).resolve().parents[1]
folder = root / 'android/build/outputs/apk'
catalog = json.loads((root / 'models/catalog.json').read_text(encoding="utf-8"))
voice = json.loads((root / 'models/voice.json').read_text(encoding='utf-8'))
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
        for model in ("catalog.json", "onnx.json", "dual.json", "voice.json", "professional.txt"):
            require(pkg.read("assets/" + model) == (root / "models" / model).read_bytes(),
                    "Unexpected model manifest " + model)
        for lib in ("localscribe", "sherpa-onnx-c-api", "onnxruntime"):
            require("lib/arm64-v8a/lib" + lib + ".so" in files, "Missing " + lib)
        lexicon = pkg.getinfo("assets/mobile.lex")
        require(lexicon.compress_type == zipfile.ZIP_STORED, "Dictionary must support openFd")
        require(pkg.read(lexicon) == (root / "keyboard/mobile.lex").read_bytes(),
                "Wrong mobile dictionary")
        for attribution in ["Jieba", "Keyboard-words", "Pinyin-data", "Pinyin-phrases", "Unicode"]:
            filename = "licenses/" + attribution + ".txt"
            require(pkg.read("assets/" + filename) == (root / filename).read_bytes(),
                    "Wrong keyboard attribution " + attribution)
        lib = pkg.read("lib/arm64-v8a/liblocalscribe.so")
        for method in ["mapAsset", "candidates", "release"]:
            require(("Java_org_localscribe_KeyboardLexicon_" + method).encode() in lib,
                    "Missing keyboard binding " + method)
        model_files = {f for f in files if f.endswith(".onnx")}
        if "--voice" in sys.argv:
            require(model_files == {"assets/" + m["file"] for m in voice}, "Missing voice weights")
            for m in voice:
                digest = hashlib.sha256()
                with pkg.open("assets/" + m["file"]) as data:
                    for part in iter(lambda: data.read(1 << 20), b""):
                        digest.update(part)
                require(digest.hexdigest() == m["sha256"], "Unexpected voice model digest")
            require("assets/licenses/Voice-models.txt" in files, "Missing attribution")
            for method in ["open", "embed", "segments", "split", "close"]:
                require(("Java_org_localscribe_VoiceEngine_" + method).encode() in lib,
                        "Missing voice engine binding")
        else:
            require(not model_files, "Unexpected voice models in lightweight build")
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
