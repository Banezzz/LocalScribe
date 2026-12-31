"""Benchmark public or synthetic speech. No microphone, uploads or transcript logs."""
import argparse
import ctypes as c
import json
from pathlib import Path
import statistics
import subprocess
import time
from array import array
import wave

ROOT = Path(__file__).resolve().parents[1]


def distance(ref, actual):
    row = list(range(len(actual) + 1))
    for i, char in enumerate(ref):
        prev, row = row, [i + 1]
        for j, other in enumerate(actual):
            row.append(min(row[j] + 1, prev[j+1] + 1, prev[j] + (char != other)))
    return row[-1]


def pcm(path):
    with wave.open(str(path), "rb") as f:
        assert (f.getnchannels(), f.getframerate(), f.getsampwidth()) == (1, 16000, 2)
        samples = array("h", f.readframes(f.getnframes()))
    return (c.c_float * len(samples))(*(v/32768 for v in samples))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("audio", type=Path)
    parser.add_argument("--synthesize", action="store_true")
    parser.add_argument("--library", type=Path)
    parser.add_argument("--models", nargs="+", type=Path)
    parser.add_argument("--verifier", type=Path, help="Local Qwen3-ASR package to pair with X-ASR")
    parser.add_argument("--voice", default="Tingting")
    args = parser.parse_args()
    cases = json.loads((ROOT / "tests/mandarin.json").read_text(encoding="utf-8"))
    if args.synthesize:
        args.audio.mkdir(parents=True, exist_ok=True)
        for i, (sentence, _) in enumerate(cases):
            src, dst = args.audio / f"{i:02}.aiff", args.audio / f"{i:02}.wav"
            if src.exists() or dst.exists():
                raise FileExistsError("Use an empty folder for synthetic audio")
            subprocess.run(["say", "-v", args.voice, "-o", src, sentence], check=True)
            subprocess.run(["afconvert", src, dst, "-f", "WAVE", "-d", "LEI16@16000", "-c", "1"], check=True)
            if not len(pcm(dst)):
                raise ValueError("Empty fixture")
        if not args.models:
            return

    if not args.library or not args.models:
        parser.error("--library and --models are required for evaluation")
    lib = c.CDLL(str(args.library.resolve()))
    p, i, out = c.c_char_p, c.c_int, c.POINTER(c.c_void_p)
    lib.ls_simplify.argtypes = [p, out]
    lib.ls_package_kind.argtypes = [p, i]
    lib.ls_stream_open_dual.argtypes = [p,p,p,i,p,out]
    lib.ls_stream_feed.argtypes = [c.c_void_p,c.POINTER(c.c_float),i,i,out]
    lib.ls_stream_close.argtypes, lib.ls_stream_close.restype = [c.c_void_p], None
    lib.ls_stream_review.argtypes = [c.c_void_p,out]
    lib.ls_transcribe.argtypes = [p, c.POINTER(c.c_float), i, p, i, p, out]
    lib.ls_free.argtypes, lib.ls_free.restype = [c.c_void_p], None
    lib.ls_set_acceleration.argtypes, lib.ls_set_acceleration.restype = [i], None
    lib.ls_set_acceleration(0)
    lib.ls_unload.restype = None

    def invoke(fn, *params):
        ptr = c.c_void_p()
        try:
            status = fn(*params, c.byref(ptr))
            if status == 3:
                return ""
            if status != 0:
                raise RuntimeError(f"Native status {status}")
            if not ptr:
                if fn is lib.ls_stream_feed and not params[-1]:
                    return ""
                raise RuntimeError("Missing final output")
            return c.string_at(ptr).decode()
        finally:
            lib.ls_free(ptr)

    def norm(text):
        txt = invoke(lib.ls_simplify, text.encode()) if text else ""
        return "".join(ch for ch in txt.casefold() if ch.isalnum())

    def streamed(model, data, terms):
        session = c.c_void_p()
        verifier = bytes(args.verifier) if args.verifier else b""
        status = lib.ls_stream_open_dual(bytes(model), verifier, b"zh", 1, terms, c.byref(session))
        if status:
            raise RuntimeError(f"Open failed: {status}")
        try:
            for offset in range(0, len(data), 2560):
                n = min(len(data)-offset, 2560)
                final = offset+n == len(data)
                chunk = (c.c_float*n).from_buffer(data, offset*4)
                value = invoke(lib.ls_stream_feed, session, chunk, n, final)
            original = c.c_void_p()
            flags = lib.ls_stream_review(session, c.byref(original))
            lib.ls_free(original)
            if flags & 16:
                raise RuntimeError("Verifier did not complete")
            return value, int(bool(flags))
        finally:
            lib.ls_stream_close(session)

    glossary = (ROOT / "models/professional.txt").read_bytes()
    for model in args.models:
        live = lib.ls_package_kind(bytes(model), 0) in (3,4)
        if args.verifier and not live:
            parser.error("--verifier requires X-ASR")
        for terms in (b"", glossary):
            held = 0
            errors = chars = hit = total = 0
            elapsed = []
            lib.ls_unload()
            for j, (reference, keywords) in enumerate(cases):
                data = pcm(args.audio / f"{j:02}.wav")
                start = time.monotonic()
                if live:
                    value, caution = streamed(model, data, terms)
                    held += caution
                else:
                    value = invoke(lib.ls_transcribe, bytes(model), data, len(data), b"zh", 1, terms)
                elapsed.append((time.monotonic() - start) * 1000)
                actual, target = norm(value), norm(reference)
                errors += distance(target, actual)
                chars += len(target)
                hit += sum(norm(k) in actual for k in keywords)
                total += len(keywords)
            print(json.dumps({"model": model.name, "dictionary": bool(terms), "cases": len(cases),
                              "verifier": args.verifier.name if args.verifier else None, "held": held,
                              "cer": round(errors / chars, 4), "term_hits": hit, "terms": total,
                              "median_ms": round(statistics.median(elapsed), 1)}), flush=True)
    lib.ls_unload()


if __name__ == "__main__":
    main()
