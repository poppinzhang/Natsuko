# Bundled OCR

The sensitive-text detector runs Tesseract4Android standard 4.9.0 with the
English and Simplified Chinese LSTM models from tessdata_fast 4.1.0. All
recognition takes place in the application process. The OCR code takes a bitmap,
reads installed assets and returns bounding rectangles. It never opens a
network connection, writes OCR results to disk or records recognized text in
diagnostics. It uses neither Play Services nor an external OCR app.

## Inputs and licensing

The unmodified published AAR and POM live under `maven/`. Gradle resolves
the exact coordinate `cz.adaptech.tesseract4android:tesseract4android:4.9.0`
exclusively from this directory. The Android packaging filters select
`arm64-v8a` and `x86_64` from the AAR. Each ABI includes Tesseract 5.5.1,
Leptonica 1.85.0, IJG libjpeg 9f and libpng 1.6.48. The upstream build uses
NDK 27.2.12479018 and enables 16 KiB load segment alignment. This software is
based in part on the work of the Independent JPEG Group.

The wrapper and Tesseract use Apache-2.0, Leptonica uses BSD-2-Clause, libjpeg
uses the IJG license, and libpng uses the PNG Reference Library License
version 2. `notices/` includes the upstream texts and the NDK r27c toolchain
and sysroot notices. The runtime source archive contains the upstream build
project and the exact bundled C/C++ sources for all four libraries.

Both traineddata files are Apache-2.0. The detector copies them once from the
signed application assets to its versioned private no-backup directory.
Installation uses a temporary file and atomic rename for each model.
`eng.traineddata` is 4,113,088 bytes, and `chi_sim.traineddata` is 2,469,156
bytes. The upstream commit and retrieval locations are recorded in
[provenance.json](provenance.json). [SHA256SUMS](SHA256SUMS) pins the AAR,
POM, models, source archive and notices.

## Detector bounds and tests

The detector processes one OCR request at a time and scans overlapping
horizontal strips up to 2400 × 1440 OCR pixels. Symbols retain the coordinates
of their strip. A line match yields the union of its symbol boxes, padded by
12% of the text height (at least two OCR pixels) and mapped outward to actual
bitmap pixels. Line and column boundaries prevent joining unrelated text.
Cancellation is checked while extracting models, between strips, in Tesseract’s
recognition progress callback and during symbol iteration. The detector
releases its native iterator, engine and owned bitmaps on exit.

Run the checks from the project root with the repository Android toolchain:

```sh
./gradlew testDebugUnitTest --tests '*SensitiveTextMatcherTest'
./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.poppinzhang.natsuko.processing.SensitiveInfoDetectorTest
python3 scripts/verify-ocr.py app/build/outputs/apk/debug/app-debug.apk
python3 scripts/test_verify_ocr.py
```

The Android fixture renders synthetic contact, ID and payment information over a
wide image, including the overlap between two strips. It checks the native
recognition results against original glyph locations. The packaging audit
compares every installed OCR library and model against the reviewed input,
including in release APKs and bundles.

## Rebuilding and updating

Extract `sources/tesseract4android-4.9.0.tar.gz`. In the extracted upstream
project, install Android SDK platform 35, NDK 27.2.12479018 and CMake 3.22.1.
Use JDK 17 and run the upstream wrapper:

```sh
./gradlew :tesseract4android:assembleStandardRelease
```

The result is under `tesseract4android/build/outputs/aar/`. Normal Natsuko
builds use the reviewed upstream binary. An intentional backend upgrade must
review the rebuilt or published AAR and POM, copied notice files, underlying
native code and both ABIs again. Match the assets to their exact upstream
revisions, update the Gradle dependency, model cache directory and expected
sizes as applicable, and refresh checksums and the offline catalog. Preserve
the matching source archive, model files and notices in the release source package.

Pinned upstream releases: [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android/tree/4.9.0)
and [tessdata_fast](https://github.com/tesseract-ocr/tessdata_fast/tree/4.1.0).
