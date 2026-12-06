# Baidu LAC Lite 2.0.0

Natsuko ships Baidu's Android lexical analysis model from `models_android/laclite_model/`.
The original `model.nb` is preserved under `sources/`. The three original UTF-8 dictionaries and the repacked FP32 weights are in `assets/lac/`. Android's `AssetManager.open("lac/" + filename)` reads the same files on `arm64-v8a` and `x86_64`. All four assets reside in the base module. [Upstream release](https://github.com/baidu/lac/releases/tag/v2.0.0)

## Reproduce and verify

Run these commands from the root of the checkout or the extracted release source package. Python 3.8+ and its standard library suffice. The first command writes the model after matching its pinned digest. The second also verifies the checked-in copy, dictionaries and notices.

```sh
python3 scripts/verify-lac.py --rebuild
python3 scripts/verify-lac.py
```

To audit a built APK or AAB, pass its path as an argument. Each artifact must contain exactly one copy of all four assets under `assets/lac/` (under `base/` in an AAB). Gradle checks their SHA-256 values at `preBuild`. Release packaging also reproduces the FP32 file and checks all three artifacts.

```sh
python3 scripts/verify-lac.py app/build/outputs/apk/debug/app-debug.apk
```

The following check compares the vendored inputs with a fresh copy of the upstream release. Run it from the same root with `curl`, `shasum`, `unzip` and `cmp` installed.

```sh
(
  set -eu
  work=$(mktemp -d)
  trap 'rm -rf "$work"' EXIT
  curl -fL -o "$work/models_android.zip" https://github.com/baidu/lac/releases/download/v2.0.0/models_android.zip
  (cd "$work" && echo '4974a09b99ed854ace5c6544883dd5d8e5b79314d86b04cad31cae32d34bd415  models_android.zip' | shasum -a 256 -c -)
  unzip -q "$work/models_android.zip" 'models_android/laclite_model/*' -d "$work"
  src="$work/models_android/laclite_model"
  cmp "$src/model.nb" third_party/lac/sources/model.nb
  for dic in word.dic q2b.dic tag.dic; do
    cmp "$src/$dic" "third_party/lac/assets/lac/$dic"
  done
)
```

The tag commit, release URL, archive hash and upstream notice URLs are in [provenance.json](provenance.json). The individual input, output and notice digests are in [SHA256SUMS](SHA256SUMS).

## Java stream format

`lac-lite.f32.bin` starts with the four ASCII bytes `LAC1`. The 20 tensor records follow in this order.

1. `word_emb`.
2. For each `i` from 0 through 3, `fc_i.w_0`, `fc_i.b_0`, `gru_i.w_0`, `gru_i.b_0`.
3. `fc_4.w_0`, `fc_4.b_0`, `crfw`.

Each record contains two big-endian signed 32-bit integers (rows and columns), a single zero byte (unquantized), then `rows × columns` big-endian IEEE 754 binary32 values in row-major order. A rank-one bias uses a single row. Repacking changes byte order while preserving every weight bit. Java can read the stream with `DataInputStream`.

## Attribution

The upstream Apache-2.0 license and credits are retained verbatim. The offline About entry also includes Natsuko's notice describing the model format change. The release source archive carries these files, the source model, dictionaries, packed weights and rebuild script. [License](notices/LAC-LICENSE.txt) · [Authors](notices/LAC-AUTHORS.txt) · [Repackaging notice](notices/LAC-NOTICE.txt)
