#!/usr/bin/env python3
"""Reproduce Baidu LAC Lite's FP32 weights and verify their offline packaging."""

import argparse
from collections import Counter
import hashlib
import math
from pathlib import Path
import struct
from zipfile import ZipFile


VENDOR = Path(__file__).resolve().parents[1] / "third_party" / "lac"
WEIGHTS = "assets/lac/lac-lite.f32.bin"
ASSETS = (WEIGHTS, "assets/lac/word.dic", "assets/lac/q2b.dic", "assets/lac/tag.dic")
SOURCE = "sources/model.nb"
NOTICES = ("notices/LAC-AUTHORS.txt", "notices/LAC-LICENSE.txt", "notices/LAC-NOTICE.txt")


def pack_weights(model):
    """Read the named FP32 tensors in the pinned Paddle Lite naive-buffer model."""
    names = ["word_emb"]
    for i in range(4):
        names.extend((f"fc_{i}.w_0", f"fc_{i}.b_0", f"gru_{i}.w_0", f"gru_{i}.b_0"))
    names.extend(("fc_4.w_0", "fc_4.b_0", "crfw"))

    packed = bytearray(b"LAC1")
    for name in names:
        # The graph references each name earlier; its final occurrence heads the tensor record.
        offset = model.rindex(name.encode("ascii")) + len(name)
        dtype, rank = struct.unpack_from("<IQ", model, offset + 24)
        if model[offset:offset + 24] != bytes(24) or dtype != 5 or rank not in (1, 2):
            raise ValueError(f"Expected a rank-1 or rank-2 FP32 tensor: {name}")
        shape = struct.unpack_from(f"<{rank}Q", model, offset + 36)
        offset += 36 + 8 * rank
        size, = struct.unpack_from("<Q", model, offset)
        start = offset + 8
        if not all(shape) or size != math.prod(shape) * 4 or start + size > len(model):
            raise ValueError(f"Invalid tensor size: {name}")
        rows = shape[0] if rank == 2 else 1
        packed.extend(struct.pack(">ii?", rows, shape[-1], False))
        # Reverse each 4-byte word, preserving every FP32 bit without host floating-point operations.
        raw = model[start:start + size]
        big_endian = bytearray(size)
        for byte in range(4):
            big_endian[byte::4] = raw[3 - byte::4]
        packed.extend(big_endian)
    return packed


def verify_inputs(rebuild=False):
    expected = {}
    for line in (VENDOR / "SHA256SUMS").read_text().splitlines():
        digest, name = line.split("  ", 1)
        if name in expected:
            raise ValueError(f"Duplicate LAC checksum: {name}")
        expected[name] = digest
    if set(expected) != {SOURCE, *ASSETS, *NOTICES}:
        raise ValueError("LAC checksum manifest must cover the source model, four assets and three notices")
    for name in (SOURCE, *ASSETS[1:], *NOTICES):
        if hashlib.sha256((VENDOR / name).read_bytes()).hexdigest() != expected[name]:
            raise ValueError(f"LAC checksum mismatch: {name}")

    packed = pack_weights((VENDOR / SOURCE).read_bytes())
    if hashlib.sha256(packed).hexdigest() != expected[WEIGHTS]:
        raise ValueError("Rebuilt LAC weights differ from the pinned FP32 model")
    if rebuild:
        (VENDOR / WEIGHTS).write_bytes(packed)
    elif (VENDOR / WEIGHTS).read_bytes() != packed:
        raise ValueError(f"Bundled LAC weights differ from {SOURCE}")
    return {name: expected[name] for name in ASSETS}


def verify_package(path, expected):
    if path.suffix not in (".apk", ".aab"):
        raise ValueError(f"Expected an APK or AAB: {path}")
    prefix = "base/" if path.suffix == ".aab" else ""
    members = {prefix + name: digest for name, digest in expected.items()}
    with ZipFile(path) as archive:
        packaged = Counter(name for name in archive.namelist()
                           if "/assets/lac/" in "/" + name and not name.endswith("/"))
        if packaged != Counter(members.keys()):
            raise ValueError(f"Missing, duplicated or unexpected LAC asset in {path}: {list(packaged.elements())}")
        for name, digest in members.items():
            if hashlib.sha256(archive.read(name)).hexdigest() != digest:
                raise ValueError(f"LAC checksum mismatch in {path}: {name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rebuild", action="store_true", help="write the reproduced weights into the asset directory")
    parser.add_argument("artifacts", nargs="*", type=Path, metavar="APK_OR_AAB")
    args = parser.parse_args()
    hashes = verify_inputs(args.rebuild)
    for artifact in args.artifacts:
        verify_package(artifact, hashes)
    print("Verified reproducible LAC Lite FP32 weights, dictionaries and notices"
          + (f", and shared assets in {len(args.artifacts)} artifact(s)." if args.artifacts else "."))
