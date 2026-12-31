"""Time complete on-device dictation cycles without printing or persisting content."""
import argparse
from array import array
import ctypes as c
import json
import os
from statistics import median
import time
import wave


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("library")
    parser.add_argument("speech")
    parser.add_argument("editor")
    parser.add_argument("sample")
    parser.add_argument("--rounds", type=int, default=6)
    parser.add_argument("--memory-saver", action="store_true")
    args = parser.parse_args()
    if args.rounds < 2:
        parser.error("Use at least two iterations to distinguish first and repeated use")
    with wave.open(args.sample, "rb") as f:
        if (f.getnchannels(), f.getframerate(), f.getsampwidth()) != (1, 16000, 2):
            parser.error("Specify a mono, 16 kHz, 16 bit PCM WAV")
        pcm = array("h", f.readframes(f.getnframes()))
    audio = (c.c_float * len(pcm))(*(s / 32768 for s in pcm))
    lib = c.CDLL(os.path.abspath(args.library))
    p, i, out = c.c_char_p, c.c_int, c.POINTER(c.c_void_p)
    lib.ls_transcribe.argtypes = [p, c.POINTER(c.c_float), i, p, i, p, out]
    lib.ls_rewrite.argtypes = [p, p, p, out]
    lib.ls_free.argtypes, lib.ls_free.restype = [c.c_void_p], None
    lib.ls_unload.argtypes, lib.ls_unload.restype = [], None
    if hasattr(lib, "ls_set_warm"):
        lib.ls_set_warm.argtypes, lib.ls_set_warm.restype = [i], None
        lib.ls_set_warm(int(not args.memory_saver))
    elif args.memory_saver:
        parser.error("This build has no cache policy control")

    def read(fn, *values):
        value = c.c_void_p()
        try:
            code = fn(*values, c.byref(value))
            if code or not value:
                raise RuntimeError(f"{fn.__name__} failed with status {code}")
            return c.string_at(value)
        finally:
            lib.ls_free(value)

    # Keep the prompt and the work identical across compared builds.
    command = b"Fix punctuation. Preserve all facts, language and numbers. Return the corrected text only."
    times = []
    sizes = []
    try:
        for _ in range(args.rounds):
            start = time.perf_counter()
            words = read(lib.ls_transcribe, os.fsencode(args.speech), audio, len(pcm), b"auto", 1, b"")
            recognized = time.perf_counter()
            edited = read(lib.ls_rewrite, os.fsencode(args.editor), words, command)
            end = time.perf_counter()
            times.append([round(1000 * duration, 1)
                          for duration in (recognized - start, end - recognized, end - start)])
            sizes.append([len(words), len(edited)])
    finally:
        lib.ls_unload()

    print(json.dumps({"audio_s": round(len(pcm)/16000, 3), "rounds": args.rounds,
                      "output_bytes": sizes, "columns_ms": ["asr", "editing", "total"],
                      "first": times[0], "repeated_median": [median(col) for col in zip(*times[1:])]}))


if __name__ == "__main__":
    main()
