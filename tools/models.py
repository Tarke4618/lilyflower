"""Prepare the two TinyCLIP towers once at build time. No runtime network calls."""
import hashlib
from pathlib import Path
import shutil
import tempfile
import urllib.request
import zipfile
import zlib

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


def page_embeddings():
    """Replace the vocabulary Gather with its exact byte rows, supplied by the client.

    The full table is 24 MiB but a description uses at most 77 rows. Keep the
    original quantized bytes in independently compressed blocks of 64 tokens.
    """
    model = onnx.load(MODELS / "text.onnx")
    graph = model.graph
    table = next(x for x in graph.initializer if x.name == "text_model.embeddings.token_embedding.weight_quantized")
    gather, = [n for n in graph.node if table.name in n.input]
    if (gather.op_type != "Gather" or list(gather.input) != [table.name, "input_ids"]
            or list(table.dims) != [49408, 512] or table.data_type != onnx.TensorProto.UINT8):
        raise ValueError("Unexpected token embedding layout")
    raw = table.raw_data
    if len(raw) != 49408 * 512:
        raise ValueError("Incomplete token embeddings")
    block = 64 * 512
    with zipfile.ZipFile(MODELS / "tokens.zip", "w") as archive:
        for offset in range(0, len(raw), block):
            # Quantized weights have a small, skewed alphabet. RLE avoids the
            # cost of encoding short dictionary matches (about 2 MB saved).
            encoder = zlib.compressobj(strategy=zlib.Z_RLE)
            page = raw[offset:offset + block]
            compressed = encoder.compress(page) + encoder.flush()
            archive.writestr(zipfile.ZipInfo(f"{offset // block}.z"), compressed)
    with zipfile.ZipFile(MODELS / "tokens.zip") as archive:
        for offset in range(0, len(raw), block):
            if zlib.decompress(archive.read(f"{offset // block}.z")) != raw[offset:offset + block]:
                raise ValueError("Token page did not round-trip")
    for node in graph.node:
        for i, name in enumerate(node.input):
            if name == gather.output[0]:
                node.input[i] = "token_rows"
    graph.input.append(onnx.helper.make_tensor_value_info(
        "token_rows", onnx.TensorProto.UINT8, [1, "sequence_length", 512]
    ))
    graph.node.remove(gather)
    graph.initializer.remove(table)
    onnx.checker.check_model(model)
    onnx.save(model, MODELS / "text.onnx")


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
    page_embeddings()


if __name__ == "__main__":
    prepare()
