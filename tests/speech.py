"""Exercise the shipped ABI on a public speech sample. No microphone or networking."""
import ctypes as c
import pathlib
import sys
import time
import wave
from array import array

lib = c.CDLL(sys.argv[1])
model = bytes(pathlib.Path(sys.argv[2]))
with wave.open(sys.argv[3], "rb") as f:
    assert (f.getnchannels(), f.getframerate(), f.getsampwidth()) == (1, 16000, 2)
    pcm = array("h", f.readframes(f.getnframes()))
audio = (c.c_float * len(pcm))(*(s / 32768 for s in pcm))
p, i = c.c_char_p, c.c_int
lib.ls_transcribe.argtypes = [p, c.POINTER(c.c_float), i, p, i, p, c.POINTER(c.c_void_p)]
lib.ls_free.argtypes, lib.ls_free.restype = [c.c_void_p], None
lib.ls_prepare.argtypes = [p]
lib.ls_rewrite.argtypes = [p, p, p, c.POINTER(c.c_void_p)]


def run(fn, *args):
    result = c.c_void_p()
    status = fn(*args, c.byref(result))
    if status or not result.value:
        raise RuntimeError(f"Native status {status}")
    try:
        return c.string_at(result).decode("utf-8").strip()
    finally:
        lib.ls_free(result)


for kind in ("cold", "warm"):
    start = time.monotonic()
    value = run(lib.ls_transcribe, model, audio, len(pcm), b"en", 0, b"")
    assert "country" in value.lower() and "ask" in value.lower(), "Unexpected public sample"
    print(f"{kind}: {len(pcm) / 16000:.1f}s input / {time.monotonic() - start:.2f}s inference")
if len(sys.argv) > 4:
    text = run(lib.ls_rewrite, bytes(pathlib.Path(sys.argv[4])), b"This is a local test.",
               b"Translate to French.")
    assert text and text != "This is a local test."
    print("Editor sample:", text[:120])
