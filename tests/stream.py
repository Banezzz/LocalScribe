"""Verify live partial/final semantics with real speech and bounded long audio."""
from array import array
import ctypes as c
import os
import sys
import wave

native = c.CDLL(os.path.abspath(sys.argv[1]))
model = os.fsencode(sys.argv[2])
with wave.open(sys.argv[3], "rb") as source:
    assert source.getframerate() == 16000 and source.getnchannels() == 1 and source.getsampwidth() == 2
    audio = array("f", (s / 32768 for s in array("h", source.readframes(source.getnframes()))))
p, i, v = c.c_char_p, c.c_int, c.c_void_p
native.ls_stream_open.argtypes = [p, p, i, p, c.POINTER(v)]
native.ls_stream_feed.argtypes = [v, c.POINTER(c.c_float), i, i, c.POINTER(v)]
native.ls_stream_close.argtypes, native.ls_stream_close.restype = [v], None
native.ls_free.argtypes, native.ls_free.restype = [v], None


def start(language):
    stream = v()
    assert native.ls_stream_open(model, language, 0, b"", c.byref(stream)) == 0
    return stream


def feed(stream, data, final=0, expected=0):
    result = v()
    ptr = (c.c_float * len(data)).from_buffer(data) if data else None
    status = native.ls_stream_feed(stream, ptr, len(data) if data is not None else 0, final, c.byref(result))
    try:
        assert status == expected, (status, expected)
        return c.string_at(result).decode() if result else ""
    finally:
        native.ls_free(result)


def main():
    stream = start(b"en")
    blank = array("f", [0.0]) * 16000
    try:
        previews = []
        for j in range(0, len(audio), 32000):
            previews.append(feed(stream, audio[j:j+32000]))
        assert any(previews[:-1]), "No partial until end of speech"
        first = feed(stream, None, final=1)
        assert "country" in first.lower()
        feed(stream, blank, expected=1)
    finally:
        native.ls_stream_close(stream)

    # Real speech separated by enough silence to exercise several segment boundaries.
    stream = start(b"en")
    try:
        for _ in range(2):
            feed(stream, audio)
            feed(stream, blank * 3)
        final = feed(stream, None, final=1)
        assert final.lower().count("country") >= 2, "A segment disappeared"
    finally:
        native.ls_stream_close(stream)

    stream = start(b"auto")
    try:
        for _ in range(60):
            assert not feed(stream, blank * 30)
        feed(stream, blank, expected=1)
        feed(stream, None, final=1, expected=3)
    finally:
        native.ls_stream_close(stream)
    print("Previews, finalization, repeated segments, silence and 30-minute cap passed")


if __name__ == "__main__":
    main()
