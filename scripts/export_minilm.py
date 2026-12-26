"""Export all-MiniLM-L6-v2 for the Java brain (2026-11-08): weights, vocabulary and test vectors.

Reads fastembed's ONNX file without the onnx package (a small protobuf reader), maps each weight
to its BERT layer by the graph's node names, checks the mapping with a numpy forward pass against
onnxruntime, and writes:
  game/LLMNPC/42/media/llmnpc/minilm/weights.bin   float32 tensors in a fixed order (see ORDER)
  game/LLMNPC/42/media/llmnpc/minilm/vocab.txt     WordPiece vocabulary, one token per line
  tests/data/minilm_vectors.json                   reference vectors for the Java test

Usage: python scripts/export_minilm.py [--peek]
"""
from __future__ import annotations

import json
import struct
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "game" / "LLMNPC" / "42" / "media" / "llmnpc" / "minilm"
LAYERS, HIDDEN, HEADS, FFN = 6, 384, 12, 1536


def model_dir() -> Path:
    from fastembed import TextEmbedding
    return Path(TextEmbedding("sentence-transformers/all-MiniLM-L6-v2").model._model_dir)


# ----------------------------------------------------------------------------- protobuf

def varint(buf: bytes, i: int) -> tuple[int, int]:
    shift = result = 0
    while True:
        b = buf[i]
        i += 1
        result |= (b & 0x7F) << shift
        if not b & 0x80:
            return result, i
        shift += 7


def fields(buf: bytes):
    """(field number, wire type, value) for each field of a message."""
    i = 0
    while i < len(buf):
        key, i = varint(buf, i)
        number, wire = key >> 3, key & 7
        if wire == 0:
            value, i = varint(buf, i)
        elif wire == 1:
            value, i = buf[i:i + 8], i + 8
        elif wire == 2:
            length, i = varint(buf, i)
            value, i = buf[i:i + length], i + length
        elif wire == 5:
            value, i = buf[i:i + 4], i + 4
        else:
            raise ValueError(f"wire type {wire}")
        yield number, wire, value


def tensor(buf: bytes):
    dims, name, raw, floats, dtype = [], "", b"", [], 1
    for number, wire, value in fields(buf):
        if number == 1:
            if wire == 2:   # packed
                j = 0
                while j < len(value):
                    d, j = varint(value, j)
                    dims.append(d)
            else:
                dims.append(value)
        elif number == 2:
            dtype = value
        elif number == 8:
            name = value.decode()
        elif number == 9:
            raw = value
        elif number == 4 and wire == 2:
            floats = list(struct.unpack(f"<{len(value) // 4}f", value))
    if dtype == 1:
        data = np.frombuffer(raw, dtype="<f4") if raw else np.array(floats, dtype=np.float32)
    elif dtype == 7:
        data = np.frombuffer(raw, dtype="<i8")
    else:
        data = np.frombuffer(raw, dtype=np.uint8)
    return name, data.reshape(dims) if dims else data


def read_graph(path: Path):
    model = path.read_bytes()
    graph = next(value for number, wire, value in fields(model) if number == 7)
    inits, nodes = {}, []
    for number, wire, value in fields(graph):
        if number == 5:
            name, data = tensor(value)
            inits[name] = data
        elif number == 1:
            node = {"in": [], "out": [], "name": "", "op": ""}
            for n, w, v in fields(value):
                if n == 1:
                    node["in"].append(v.decode())
                elif n == 2:
                    node["out"].append(v.decode())
                elif n == 3:
                    node["name"] = v.decode()
                elif n == 4:
                    node["op"] = v.decode()
            nodes.append(node)
    return inits, nodes


# ----------------------------------------------------------------------------- mapping

def weights(inits, nodes) -> dict[str, np.ndarray]:
    """Name each initializer by the node that uses it: ".../layer.0/attention/self/query/MatMul"."""
    out = {}
    for name, data in inits.items():
        if not name.startswith("onnx::") and "." in name:
            out[name] = data   # already named ("embeddings.word_embeddings.weight", "...LayerNorm.weight")
    for node in nodes:
        for inp in node["in"]:
            if inp in inits and inp.startswith("onnx::"):
                path = node["name"].strip("/").replace("/", ".")
                key = path.rsplit(".", 1)[0] + (".weight" if node["op"] == "MatMul" else ".bias")
                out.setdefault(key, inits[inp])
    return out


ORDER = ["embeddings.word_embeddings.weight", "embeddings.position_embeddings.weight",
         "embeddings.token_type_embeddings.weight", "embeddings.LayerNorm.weight", "embeddings.LayerNorm.bias"]
for layer in range(LAYERS):
    p = f"encoder.layer.{layer}."
    ORDER += [p + "attention.self.query.weight", p + "attention.self.query.bias",
              p + "attention.self.key.weight", p + "attention.self.key.bias",
              p + "attention.self.value.weight", p + "attention.self.value.bias",
              p + "attention.output.dense.weight", p + "attention.output.dense.bias",
              p + "attention.output.LayerNorm.weight", p + "attention.output.LayerNorm.bias",
              p + "intermediate.dense.weight", p + "intermediate.dense.bias",
              p + "output.dense.weight", p + "output.dense.bias",
              p + "output.LayerNorm.weight", p + "output.LayerNorm.bias"]


def normalise_names(w: dict) -> dict:
    """Match the exporter's spellings to ORDER's ("encoder.layer.0.attention.self.query.weight")."""
    out = {}
    for key, value in w.items():
        k = key.replace("layer.", "layer.").replace("/", ".")
        for prefix in ("bert.", "model."):
            if k.startswith(prefix):
                k = k[len(prefix):]
        out[k] = value
    return out


# ----------------------------------------------------------------------------- numpy check

def erf(x):
    from math import erf as e
    return np.vectorize(e)(x).astype(np.float32)


def layer_norm(x, g, b, eps=1e-12):
    mean = x.mean(-1, keepdims=True)
    var = ((x - mean) ** 2).mean(-1, keepdims=True)
    return (x - mean) / np.sqrt(var + eps) * g + b


def forward(W: dict, ids: list[int]) -> np.ndarray:
    n = len(ids)
    x = W["embeddings.word_embeddings.weight"][ids] + W["embeddings.position_embeddings.weight"][:n] \
        + W["embeddings.token_type_embeddings.weight"][0]
    x = layer_norm(x, W["embeddings.LayerNorm.weight"], W["embeddings.LayerNorm.bias"])
    d = HIDDEN // HEADS
    for layer in range(LAYERS):
        p = f"encoder.layer.{layer}."
        lin = lambda v, name: v @ W[p + name + ".weight"] + W[p + name + ".bias"]  # noqa: E731
        q = lin(x, "attention.self.query").reshape(n, HEADS, d).transpose(1, 0, 2)
        k = lin(x, "attention.self.key").reshape(n, HEADS, d).transpose(1, 0, 2)
        v = lin(x, "attention.self.value").reshape(n, HEADS, d).transpose(1, 0, 2)
        s = q @ k.transpose(0, 2, 1) / np.sqrt(d)
        s = np.exp(s - s.max(-1, keepdims=True))
        s = s / s.sum(-1, keepdims=True)
        c = (s @ v).transpose(1, 0, 2).reshape(n, HIDDEN)
        x = layer_norm(lin(c, "attention.output.dense") + x, W[p + "attention.output.LayerNorm.weight"],
                       W[p + "attention.output.LayerNorm.bias"])
        h = lin(x, "intermediate.dense")
        h = h * 0.5 * (1 + erf(h / np.sqrt(2)))
        x = layer_norm(lin(h, "output.dense") + x, W[p + "output.LayerNorm.weight"], W[p + "output.LayerNorm.bias"])
    v = x.mean(0)
    return v / np.linalg.norm(v)


SAMPLES = ["anything to cook on?", "where can I sleep tonight", "the furthest car", "Maple Double Bed",
           "building house kitchen, bedroom, bathroom rooms 2 floors", "is there water around here?",
           "a red Chevalier Nyala", "container metal shelves holds Canned Beans, Bandage x2",
           "zombie zombies came from the north", "C'est très bien! Ünïcødé ok?", "",
           "find food, something to eat, snacks, groceries", "sleep, a bed, rest, lie down, crash for the night"]


def main() -> None:
    folder = model_dir()
    inits, nodes = read_graph(folder / "model.onnx")
    if "--peek" in sys.argv:
        for name, data in list(inits.items())[:12]:
            print("init", name, data.shape)
        for node in nodes[:40]:
            print("node", node["op"], node["name"], node["in"][:3])
        return
    W = normalise_names(weights(inits, nodes))
    missing = [k for k in ORDER if k not in W]
    if missing:
        print("missing:", missing[:10])
        print("have:", sorted(W)[:40])
        raise SystemExit(1)
    from tokenizers import Tokenizer
    tokenizer = Tokenizer.from_file(str(folder / "tokenizer.json"))
    from fastembed import TextEmbedding
    reference = TextEmbedding("sentence-transformers/all-MiniLM-L6-v2")
    worst = 0.0
    vectors = []
    for text in SAMPLES:
        ids = tokenizer.encode(text).ids
        mine = forward(W, ids)
        theirs = next(iter(reference.embed([text])))
        theirs = theirs / np.linalg.norm(theirs)
        worst = max(worst, float(np.abs(mine - theirs).max()))
        vectors.append({"text": text, "ids": ids, "vector": [float(v) for v in theirs]})
    print(f"numpy forward vs onnxruntime: worst difference {worst:.2e} over {len(SAMPLES)} texts")
    if worst > 1e-4:
        raise SystemExit("mapping is wrong")
    OUT.mkdir(parents=True, exist_ok=True)
    with open(OUT / "weights.bin", "wb") as out:
        out.write(b"MLM6")
        out.write(struct.pack("<i", len(ORDER)))
        for key in ORDER:
            data = np.ascontiguousarray(W[key], dtype="<f4")
            out.write(struct.pack("<i", data.ndim))
            for d in data.shape:
                out.write(struct.pack("<i", d))
            out.write(data.tobytes())
    vocab = json.loads((folder / "tokenizer.json").read_text(encoding="utf-8"))["model"]["vocab"]
    tokens = [None] * len(vocab)
    for token, index in vocab.items():
        tokens[index] = token
    (OUT / "vocab.txt").write_text("\n".join(tokens) + "\n", encoding="utf-8")
    (ROOT / "tests" / "data").mkdir(parents=True, exist_ok=True)
    (ROOT / "tests" / "data" / "minilm_vectors.json").write_text(json.dumps(vectors), encoding="utf-8")
    size = (OUT / "weights.bin").stat().st_size / 1e6
    print(f"wrote {OUT / 'weights.bin'} ({size:.1f} MB), vocab.txt ({len(tokens)} tokens), tests/data/minilm_vectors.json")


if __name__ == "__main__":
    main()
