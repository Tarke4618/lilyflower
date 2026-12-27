"""Compare the offline search assets in the extracted Linux app and both APKs."""
import hashlib
from pathlib import Path
import sys
import zipfile


def checksum(stream):
    with stream:
        h = hashlib.sha256()
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(block)
        return h.digest()


def verify(models, apks):
    towers = {name: checksum((models / name).open("rb")) for name in ("image.onnx", "text.onnx")}
    with zipfile.ZipFile(models / "tokens.zip") as archive:
        pages = {f"tokens/{name}": checksum(archive.open(name)) for name in archive.namelist()}
    if set(pages) != {f"tokens/{i}.z" for i in range(49408 // 64)}:
        raise ValueError("Incomplete TinyCLIP vocabulary")
    for apk in apks:
        with zipfile.ZipFile(apk) as package:
            if "assets/tokens.zip" in package.namelist():
                raise ValueError(f"{apk}: redundant vocabulary archive")
            for name, expected in (towers | pages).items():
                entry = package.getinfo(f"assets/{name}")
                if name in pages and entry.compress_type != zipfile.ZIP_STORED:
                    raise ValueError(f"{apk}: {name} was compressed twice")
                if checksum(package.open(entry)) != expected:
                    raise ValueError(f"{apk}: different model data in {name}")
        print(f"{apk}: both encoders and {len(pages)} token pages match the Linux distribution")


if __name__ == "__main__":
    if len(sys.argv) < 3:
        raise SystemExit("Usage: check_models.py <extracted-linux-app>/models <apk> [<apk> ...]")
    verify(Path(sys.argv[1]), sys.argv[2:])
