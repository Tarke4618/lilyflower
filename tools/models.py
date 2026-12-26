"""Prepare the two TinyCLIP towers once at build time. No runtime network calls."""
import hashlib
from pathlib import Path
import shutil
import tempfile
import urllib.request

import onnx

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / "build"
MODELS = BUILD / "models"
REVISION = "737108a175dc6c043d9e64cf738baa91a272f7cb"
URL = (
    "https://huggingface.co/onnx-community/TinyCLIP-ViT-40M-32-Text-19M-LAION400M-ONNX"
    f"/resolve/{REVISION}/onnx/model_quantized.onnx"
)
SHA256 = "5e9390262b0eb80caec3eb878acc8b77e116570a2d3b8ea4a59d13029d6f3329"
MERGES = "9fd691f7c8039210e0fced15865466c65820d09b63988b0174bfe25de299051a"


def digest(path):
    checksum = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            checksum.update(chunk)
    return checksum.hexdigest()


def prepare():
    if digest(ROOT / "core-engine/assets/merges.txt") != MERGES:
        raise ValueError("CLIP tokenizer data does not match the pinned model")
    MODELS.mkdir(parents=True, exist_ok=True)
    full = BUILD / "tinyclip.onnx"
    if not full.exists() or digest(full) != SHA256:
        with tempfile.TemporaryDirectory(dir=BUILD) as temp:
            path = Path(temp) / "model.onnx"
            with urllib.request.urlopen(URL, timeout=120) as src, path.open("wb") as dst:
                shutil.copyfileobj(src, dst)
            if digest(path) != SHA256:
                raise ValueError("Unexpected TinyCLIP model checksum")
            path.replace(full)

    # Keeping the towers independent avoids running the full transformer twice
    # per query, and allows the image tower to be freed once indexing finishes.
    for tower, names in (("image", ["pixel_values"]), ("text", ["input_ids", "attention_mask"])):
        onnx.utils.extract_model(
            str(full), str(MODELS / f"{tower}.onnx"), names, [f"{tower}_embeds"]
        )


if __name__ == "__main__":
    prepare()
