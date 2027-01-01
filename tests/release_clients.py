"""Exercise the release boundary without credentials or network access."""
import sys
import tempfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
import clients


def reject(folder):
    try:
        clients.find_clients(folder, False)
    except SystemExit:
        return
    raise AssertionError("Incomplete or duplicated client passed the release boundary")


with tempfile.TemporaryDirectory() as tmp:
    folder = Path(tmp)
    for name in clients.ARTIFACTS.values():
        (folder / name).touch()
    for name in clients.ARTIFACTS.values():
        (folder / name).unlink()
        reject(folder)
        (folder / name).touch()
    (folder / "LocalScribe-second.apk").touch()
    reject(folder)
print("Missing client and duplicate Android release cases rejected")
