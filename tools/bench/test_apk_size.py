"""使用合成 ZIP 与签名表，离线检查包体归属和契约差异。"""
import copy
from pathlib import Path
import tempfile
import unittest
import warnings
import zipfile

import apk_size as size


class ApkSizeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.path = Path(temp.name) / "app.apk"

    def package(self, method, body=b"a"*1024):
        with zipfile.ZipFile(self.path, "w") as z:
            z.writestr("classes.dex", b"dex")
            z.writestr("classes11.dex", b"dex")
            z.writestr("resources.arsc", b"table")
            z.writestr("res/a.xml", b"entry")
            z.writestr("AndroidManifest.xml", b"manifest")
            z.writestr("assets/mlkit_barcode_models/a.tflite", b"model")
            z.writestr(size.ABI + "libnative.so", body, compress_type=method)
        result = size.sizes(self.path)
        result["package"] = "sample"
        result["contracts"] = dict(actions=1, pins=1, modelFields={}, scriptMethods={}, nativeMethods={},
                                   generatedPublic=[], missing=[])
        return result

    def test_compressed_is_not_installed_size(self):
        base = self.package(zipfile.ZIP_STORED)
        small = self.package(zipfile.ZIP_DEFLATED)
        self.assertEqual(2, base["groups"]["dex"]["count"])
        self.assertEqual(1024, small["groups"]["native"]["unpacked"])
        self.assertEqual(5, small["groups"]["resources"]["packed"])
        self.assertEqual(small["bytes"], sum(g["packed"] for g in small["groups"].values()) + small["containerBytes"])
        delta = size.comparison(base, small)
        self.assertTrue(delta["sameLibrariesAndModels"])
        self.assertLess(delta["groups"]["native"], 0)
        self.assertEqual(delta["bytes"], sum(delta["groups"].values()) + delta["containerBytes"])
        changed = self.package(zipfile.ZIP_DEFLATED, b"b"*1024)
        self.assertFalse(size.comparison(base, changed)["sameLibrariesAndModels"])

    def test_duplicate_rejected(self):
        self.package(zipfile.ZIP_STORED)
        with warnings.catch_warnings(), zipfile.ZipFile(self.path, "a") as z:
            warnings.simplefilter("ignore", UserWarning)
            z.writestr("classes.dex", b"more")
        with self.assertRaises(ValueError):
            size.sizes(self.path)

    def test_methods_fields_and_duplicate_owner(self):
        owner = size.PREFIX + "Example;"
        lines = [f"  Class descriptor  : '{owner}'", "name  : 'value'", "type   : 'I'",
                 "access   : 0x0001 (PUBLIC)", "name    : '<init>'", "type   : '()V'",
                 "access   : 0x10001 (PUBLIC CONSTRUCTOR)"]
        parsed = size.signatures(lines)
        self.assertIn("PUBLIC", parsed[owner]["value", "I"])
        self.assertIn("CONSTRUCTOR", parsed[owner]["<init>", "()V"])
        with self.assertRaises(ValueError):
            size.signatures(lines * 2)

    def test_generated_and_declared_api_are_separate(self):
        base = self.package(zipfile.ZIP_STORED)
        other = copy.deepcopy(base)
        other["contracts"]["generatedPublic"].append("bridge")
        self.assertFalse(size.comparison(base, other)["sameGeneratedPublic"])
        self.assertTrue(size.comparison(base, other)["sameDeclaredContracts"])
        other["contracts"]["missing"].append("constructor")
        self.assertFalse(size.comparison(base, other)["sameDeclaredContracts"])
