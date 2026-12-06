"""Exercise LAC Lite model reproduction and APK/AAB asset checks without Android tooling."""

import importlib.util
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest.mock import patch
import warnings
from zipfile import ZipFile

SPEC = importlib.util.spec_from_file_location("verify_lac", Path(__file__).with_name("verify-lac.py"))
LAC = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(LAC)


class LacAssetTest(unittest.TestCase):
    def test_rebuild_from_original_inputs_preserves_every_byte(self):
        with tempfile.TemporaryDirectory() as tmp:
            vendor = Path(tmp) / "lac"
            shutil.copytree(LAC.VENDOR, vendor)
            weights = vendor / LAC.WEIGHTS
            original = weights.read_bytes()
            weights.unlink()
            with patch.object(LAC, "VENDOR", vendor):
                LAC.verify_inputs(rebuild=True)
                self.assertEqual(weights.read_bytes(), original)
                for name in (LAC.SOURCE, "assets/lac/tag.dic", LAC.WEIGHTS):
                    with self.subTest(name=name):
                        target = vendor / name
                        saved = target.read_bytes()
                        target.write_bytes(b"changed")
                        with self.assertRaises(ValueError):
                            LAC.verify_inputs()
                        target.write_bytes(saved)

    def test_packaged_model_and_dictionaries_are_shared_and_exact(self):
        hashes = LAC.verify_inputs()
        payload = [(name, (LAC.VENDOR / name).read_bytes()) for name in hashes]
        weight_name, weights = payload[0]
        with tempfile.TemporaryDirectory() as tmp:
            for suffix, prefix in ((".apk", ""), (".aab", "base/")):
                for files, error in (
                    (payload, None),
                    (payload[:-1], "Missing"),
                    (payload + [(weight_name, weights)], "duplicated"),
                    (payload[1:] + [(weight_name, b"wrong weights")], "checksum mismatch"),
                    (payload + [("assets/lac/x86_64/model.nb", weights)], "unexpected"),
                ):
                    with self.subTest(suffix=suffix, error=error):
                        path = Path(tmp) / ("test" + suffix)
                        with warnings.catch_warnings(), ZipFile(path, "w") as archive:
                            warnings.simplefilter("ignore", UserWarning)
                            for name, data in files:
                                archive.writestr(prefix + name, data)
                        if error:
                            with self.assertRaisesRegex(ValueError, error):
                                LAC.verify_package(path, hashes)
                        else:
                            LAC.verify_package(path, hashes)


if __name__ == "__main__":
    unittest.main()
