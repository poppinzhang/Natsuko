#!/usr/bin/env python3
"""Verify the pinned offline OCR inputs and the actual models/libraries in APKs and AABs."""

from collections import Counter
import argparse
import hashlib
from pathlib import Path
import struct
from zipfile import ZipFile

VENDOR = Path(__file__).resolve().parents[1] / "third_party" / "ocr"
MODULE = "maven/cz/adaptech/tesseract4android/tesseract4android/4.9.0/tesseract4android-4.9.0"
ABIS = {"arm64-v8a": 183, "x86_64": 62}
LIBRARIES = {"libtesseract.so", "libleptonica.so", "libjpeg.so", "libpngx.so"}
MODELS = {"assets/ocr/eng.traineddata", "assets/ocr/chi_sim.traineddata"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def verify_elf(data, abi, name):
    require(data[:6] == b"\x7fELF\x02\x01", f"Expected little-endian ELF64: {name}")
    elf_type, machine = struct.unpack_from("<HH", data, 16)
    require(elf_type == 3 and machine == ABIS[abi], f"Incorrect shared library ABI: {name}")
    table = struct.unpack_from("<Q", data, 32)[0]
    size, count = struct.unpack_from("<HH", data, 54)
    segments = [struct.unpack_from("<IIQQQQQQ", data, table + i * size) for i in range(count)]
    loads = [segment for segment in segments if segment[0] == 1]  # PT_LOAD
    require(loads and all(segment[7] >= 16384 and (segment[2] - segment[3]) % 16384 == 0
                          for segment in loads), f"16 KiB page alignment required: {name}")


def expected_payload():
    hashes = dict()
    for line in (VENDOR / "SHA256SUMS").read_text().splitlines():
        digest, path = line.split("  ", 1)
        require(path not in hashes, f"Duplicate OCR checksum: {path}")
        hashes[path] = digest
    required = MODELS | {MODULE + ".pom", MODULE + ".aar", "sources/tesseract4android-4.9.0.tar.gz"}
    require(required <= hashes.keys(), "Missing pinned OCR input")
    for path, digest in hashes.items():
        require(hashlib.sha256((VENDOR / path).read_bytes()).hexdigest() == digest, f"Checksum mismatch: {path}")
    result = {model: hashes[model] for model in MODELS}
    with ZipFile(VENDOR / (MODULE + ".aar")) as aar:
        for abi in ABIS:
            native = {n for n in aar.namelist() if n.startswith(f"jni/{abi}/") and not n.endswith("/")}
            require(native == {f"jni/{abi}/{lib}" for lib in LIBRARIES}, f"Unexpected OCR library set: {abi}")
            for name in native:
                data = aar.read(name)
                verify_elf(data, abi, name)
                result[name.replace("jni/", "lib/", 1)] = hashlib.sha256(data).hexdigest()
    return result


def verify_package(path, expected):
    require(path.suffix in {".apk", ".aab"}, f"Expected an APK or AAB: {path}")
    prefix = "base/" if path.suffix == ".aab" else ""
    with ZipFile(path) as archive:
        packaged = Counter(name[len(prefix):] for name in archive.namelist() if name.startswith(prefix))
        for name, digest in expected.items():
            require(packaged[name] == 1, f"Missing or duplicated OCR payload in {path.name}: {name}")
            require(hashlib.sha256(archive.read(prefix + name)).hexdigest() == digest, f"Changed OCR payload: {name}")
        for name in packaged:
            if name.endswith(".traineddata") or name.split("/")[-1] in LIBRARIES:
                require(name in expected, f"Unexpected model or OCR ABI in {path.name}: {name}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("artifacts", nargs="*", type=Path)
    args = parser.parse_args()
    expected = expected_payload()
    for artifact in args.artifacts:
        verify_package(artifact, expected)
    print("Verified bundled OCR library, 16 KiB alignment for both ABIs and offline models"
          + (f" in {len(args.artifacts)} artifact(s)." if args.artifacts else "."))
