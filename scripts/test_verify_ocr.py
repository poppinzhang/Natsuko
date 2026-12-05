"""Exercise OCR artifact checks without Android tooling."""
import hashlib
import importlib.util
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

SPEC = importlib.util.spec_from_file_location("verify_ocr", Path(__file__).with_name("verify-ocr.py"))
OCR = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(OCR)


class OcrArtifactTest(unittest.TestCase):
    def test_apk_and_bundle_cannot_omit_replace_or_add_an_abi_or_model(self):
        model = "assets/ocr/eng.traineddata"
        library = "lib/x86_64/libtesseract.so"
        payload = {model: b"ocr model", library: b"ocr library"}
        expected = {key: hashlib.sha256(value).hexdigest() for key, value in payload.items()}
        with tempfile.TemporaryDirectory() as temp:
            for suffix, prefix in ((".apk", ""), (".aab", "base/")):
                for files, error in (
                    (payload, None),
                    ({library: payload[library]}, "Missing"),
                    ({**payload, library: b"replaced"}, "Changed"),
                    ({**payload, "lib/x86/libtesseract.so": b"unexpected"}, "Unexpected"),
                ):
                    with self.subTest(suffix=suffix, error=error):
                        artifact = Path(temp) / ("sample" + suffix)
                        with ZipFile(artifact, "w") as archive:
                            for name, data in files.items():
                                archive.writestr(prefix + name, data)
                        if error:
                            with self.assertRaisesRegex(ValueError, error):
                                OCR.verify_package(artifact, expected)
                        else:
                            OCR.verify_package(artifact, expected)


if __name__ == "__main__":
    unittest.main()
