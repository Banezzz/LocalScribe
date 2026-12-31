"""Selection and staging policy for desktop releases."""
import sys
from pathlib import Path
import tempfile
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "tools"))
from managed_update import candidate, unpack

asset = {"name": "LocalScribe-notarized.zip", "digest": "sha256:" + "a"*64, "state": "uploaded", "size": 20}
stable = {"tag_name": "v0.3.0", "assets": [asset]}
assert candidate([stable, dict(stable, tag_name="v0.10.0")], "Darwin")[0] == "v0.10.0"
assert candidate([stable], "Windows") is None
for release in (dict(stable, draft=True), dict(stable, prerelease=True),
                dict(stable, tag_name="v1.0.0-preview.1"),
                dict(stable, assets=[dict(asset, digest=None)]),
                dict(stable, assets=[dict(asset, name="LocalScribe-macOS-arm64.zip")])):
    assert candidate([release], "Darwin") is None
with tempfile.TemporaryDirectory() as work:
    package = Path(work)/"release.zip"
    with zipfile.ZipFile(package, "w") as archive:
        archive.writestr("App/a.txt", "one")
        archive.writestr("App/A.txt", "two")
    try:
        unpack(package, Path(work)/"staging")
    except ValueError:
        pass
    else:
        raise AssertionError("Ambiguous names were admitted")
print("Version ordering, release restrictions and archive validation passed")
