"""Exercise the production streaming API using a real X-ASR pack and local WAV."""
from array import array
import ctypes as c
from pathlib import Path
import sys
import tempfile
import wave

base = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(base/"models"))
import dual_models

catalog = dual_models.catalog(base/"models")
contract = (base/"core/dual_data.inc").read_text(encoding="utf-8")
for record in catalog:
    row = next(line for line in contract.splitlines() if line.startswith("{%d," % record["tag"]))
    assert record["blake2b"] in row and str(record["bytes"])+"ULL" in row
    positions = [row.index('"' + name + '"') for name in record["files"]]
    assert positions == sorted(positions)

lib = c.CDLL(str(Path(sys.argv[1]).resolve()))
p, v, i = c.c_char_p, c.c_void_p, c.c_int
out = c.POINTER(v)
lib.ls_package_kind.argtypes = [p,i]
lib.ls_stream_open_dual.argtypes = [p,p,p,i,p,out]
lib.ls_stream_feed.argtypes = [v,c.POINTER(c.c_float),i,i,out]
lib.ls_stream_review.argtypes = [v,out]
lib.ls_stream_close.argtypes, lib.ls_stream_close.restype = [v], None
lib.ls_free.argtypes, lib.ls_free.restype = [v], None
model = bytes(Path(sys.argv[2]))
assert lib.ls_package_kind(model,1) in (3,4)
with wave.open(sys.argv[3],"rb") as f:
    assert f.getframerate() == 16000 and f.getsampwidth() == 2 and f.getnchannels() == 1
    frames = array("f",(n/32768 for n in array("h",f.readframes(f.getnframes()))))


def run(verifier=None, cancel=False, silent=False):
    handle = v()
    code = lib.ls_stream_open_dual(model,verifier or b"",b"auto",1,b"",c.byref(handle))
    assert code == 0 and handle
    updates = []
    data = array("f",[0])*16000 if silent else frames
    try:
        for j in range(0,len(data),2560):
            count = min(2560,len(data)-j)
            samples = (c.c_float*count).from_buffer(data,4*j)
            value = v()
            assert lib.ls_stream_feed(handle,samples,count,0,c.byref(value)) == 0
            if value:
                updates.append(c.string_at(value))
                lib.ls_free(value)
                if cancel:
                    return
        final = v()
        status = lib.ls_stream_feed(handle,None,0,1,c.byref(final))
        if silent:
            assert status == 3 and not final and not updates
            return
        assert status == 0 and final and len(set(updates)) > 1
        original = v()
        flags = lib.ls_stream_review(handle,c.byref(original))
        try:
            if flags:
                assert original and c.string_at(original)
            assert c.string_at(final).decode().strip()
            if flags & 16:
                assert c.string_at(final) == c.string_at(original)
            return flags
        finally:
            lib.ls_free(original)
            lib.ls_free(final)
            extra = v()
            assert lib.ls_stream_feed(handle,None,0,1,c.byref(extra)) == 1 and not extra
    finally:
        lib.ls_stream_close(handle)


bad = v()
assert lib.ls_stream_open_dual(model, model, b"auto", 1, b"", c.byref(bad)) == 2 and not bad
assert lib.ls_stream_open_dual(model, b"", b"ja", 1, b"", c.byref(bad)) == 4 and not bad
assert lib.ls_stream_open_dual(model, b"", b"zh", 3, b"", c.byref(bad)) == 4 and not bad
run(cancel=True)
run(silent=True)
assert run() == 0
with tempfile.TemporaryDirectory() as work:
    # A same-size damaged verifier must fail before model loading. It must not
    # cause a silently accepted transcript or erase the first-pass text.
    damaged = Path(work)/"damaged.lsasr"
    with damaged.open("wb") as file:
        file.write(b"LSA2\x05")
        file.truncate(next(r["bytes"] for r in catalog if r["tag"] == 5))
    assert lib.ls_package_kind(bytes(damaged), 1) < 0
    assert run(bytes(damaged)) & 16

for path in sys.argv[4:]:
    assert not run(bytes(Path(path))) & 16
# Leave the final weights warm to test normal library shutdown.
print("Live preview, cancellation, silence, invalid modes, fallback and final delivery passed")
