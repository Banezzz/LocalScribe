"""Replay a mono WAV at its actual frame cadence; run each model in a new process.

The process peak includes Python, native libraries and models, not the UI.
No user audio or transcript is printed. Omit --live for legacy 0.3 profiling.
"""
import argparse
from array import array
import ctypes as c
import json
import os
from pathlib import Path
import resource
import sys
import time
import wave


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("library", type=Path)
    parser.add_argument("model", type=Path)
    parser.add_argument("wav", type=Path)
    parser.add_argument("--verifier", type=Path)
    parser.add_argument("--live", action="store_true")
    parser.add_argument("--language", default="auto")
    parser.add_argument("--terms", type=Path)
    parser.add_argument("--rounds", default=2, type=int)
    args = parser.parse_args()
    if args.verifier and not args.live:
        parser.error("Use --live with a verifier")
    if args.rounds < 1:
        parser.error("Set rounds to at least 1")
    with wave.open(str(args.wav), "rb") as wav:
        if (wav.getframerate(), wav.getnchannels(), wav.getsampwidth()) != (16000,1,2):
            parser.error("Use a mono 16 kHz 16-bit PCM WAV")
        samples = array("f", (s / 32768 for s in array("h", wav.readframes(wav.getnframes()))))
    terms = args.terms.read_bytes() if args.terms else b""
    lib = c.CDLL(str(args.library.resolve()))
    ptr, i, p = c.c_void_p, c.c_int, c.c_char_p
    out = c.POINTER(ptr)
    lib.ls_stream_open.argtypes = [p, p, i, p, out]
    lib.ls_stream_feed.argtypes = [ptr, c.POINTER(c.c_float), i, i, out]
    if args.live:
        lib.ls_stream_open_dual.argtypes = [p, p, p, i, p, out]
        lib.ls_stream_review.argtypes = [ptr, out]
    lib.ls_set_acceleration.argtypes, lib.ls_set_acceleration.restype = [i], None
    lib.ls_set_acceleration(0)
    lib.ls_stream_close.argtypes, lib.ls_stream_close.restype = [ptr], None
    lib.ls_free.argtypes, lib.ls_free.restype = [ptr], None
    lib.ls_unload.restype = None
    rounds = []
    step = 2560 if args.live else 32000
    for _ in range(args.rounds):
        state = ptr()
        start = time.perf_counter()
        params = [bytes(args.model), args.language.encode(), 1, terms, c.byref(state)]
        if args.live:
            params.insert(1, bytes(args.verifier) if args.verifier else b"")
            status = lib.ls_stream_open_dual(*params)
        else:
            status = lib.ls_stream_open(*params)
        if status:
            raise RuntimeError(f"Open failed: {status}")
        first = None
        updates = 0
        try:
            for j in range(0,len(samples),step):
                n = min(len(samples)-j, step)
                next_frame = start + (j+n) / 16000
                # Playback pacing belongs only to this benchmark, never a pass/fail deadline.
                delay = next_frame - time.perf_counter()
                if delay > 0:
                    time.sleep(delay)
                final = j+n == len(samples)
                value = ptr()
                data = (c.c_float*n).from_buffer(samples, j*4)
                status = lib.ls_stream_feed(state,data,n,final,c.byref(value))
                stop = time.perf_counter()
                if status:
                    raise RuntimeError(f"Feed failed: {status}")
                if not final and value:
                    if first is None:
                        first = round(1000*(stop-start))
                    updates += 1
                if final and not value:
                    raise RuntimeError("Missing final text")
                lib.ls_free(value)
            raw = ptr()
            review = lib.ls_stream_review(state,c.byref(raw)) if args.live else 0
            lib.ls_free(raw)
            rounds.append({"first_ms": first, "updates": updates,
                           "stop_ms": round(1000*(stop-next_frame)), "review": review})
        finally:
            lib.ls_stream_close(state)
    lib.ls_unload()
    scale = 1 if sys.platform=="darwin" else 1024
    peak = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss * scale
    print(json.dumps({"asr": args.model.name, "verifier": args.verifier.name if args.verifier else None,
                      "duration": round(len(samples)/16000,3), "cpu_peak_mb": round(peak/1e6), "runs": rounds}))


if __name__ == "__main__":
    main()
