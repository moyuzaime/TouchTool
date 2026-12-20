"""R21 离线验收的代理字符、真实数值、异常和交错计时边界。"""
import gzip
from pathlib import Path
import tempfile
import unittest

if __package__:
    from . import r21_text as report
    from .test_r17_conditions import instrument
else:
    import r21_text as report
    from test_r17_conditions import instrument


def fixture():
    data = report._expected()
    for row in data["batches"]:
        row.update(elapsedNs=row["round"] * 1000, inputNs=80,
                   allocated=-1 if row["round"] == 4 and row["path"] == "JAVA" else 256)
    return data


def encode(data):
    return instrument("TextValuesDeviceTest", data)


class TextTest(unittest.TestCase):
    def test_complete_and_compressed(self):
        data = fixture()
        self.assertEqual("d83d", data["slices"][4]["observed"])
        self.assertEqual("de80", data["slices"][6]["observed"])
        self.assertEqual("4:0041,d83dde80,0065,0301", data["splitSnapshots"][0]["observed"])
        self.assertEqual("8000000000000000", data["numbers"][6]["observed"])
        raw = encode(data)
        result = report.verify_text(raw)
        self.assertEqual((8, 108, 54, 637, 1145, 3, 1130, 62480), tuple(result[key] for key in
            ("methods", "rows", "pairs", "steps", "evaluations", "expectedErrors", "frameJni", "frameBytes")))
        self.assertEqual(4, len(result["batches"]))
        last = result["batches"][-1]
        self.assertEqual((32768, 32), (last["utf16"], last["iterations"]))
        self.assertEqual(2500, last["JAVA"]["elapsedMedianNs"])
        self.assertIsNone(last["JAVA"]["allocationMedian"])
        self.assertEqual(1, last["JAVA"]["missingAllocations"])
        self.assertEqual(256, last["RUST_FRAMES"]["allocationMedian"])
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "text.log.gz"
            path.write_bytes(gzip.compress(raw))
            self.assertEqual(result, report.verify_text(path))
            self.assertEqual(result, report.verify_text(path.read_bytes()))

    def reject(self, method, index, key, value):
        data = fixture()
        data[method][index][key] = value
        with self.assertRaises(ValueError):
            report.verify_text(encode(data))

    def test_rejects_substitution_and_trailing_fields(self):
        self.reject("slices", 4, "observed", "fffd")
        self.reject("slices", -1, "evaluations", 5)
        self.reject("splitSnapshots", 5, "observed", "4:0061,,0062,")
        self.reject("replaceAndCompare", 4, "observed", "006100620063/0")
        self.reject("replaceAndCompare", 6, "observed", "/0")

    def test_rejects_number_precision_and_locale(self):
        self.reject("numbers", 0, "observed", "c0c86a0000000000,4014000000000000,8000000000000000")
        self.reject("numbers", 5, "observed", "4340000000000001,3fb999999999999a")
        self.reject("numbers", 6, "observed", "0")
        self.reject("numberLocales", -1, "observed", "-12.3457")

    def test_rejects_exception_replay_and_path_change(self):
        self.reject("failures", 0, "exit", "false")
        self.reject("failures", 1, "jni", 5)
        self.reject("failures", 3, "bytes", 232)
        self.reject("failures", -1, "path", "JAVA_FALLBACK")
        self.reject("failures", -1, "evaluations", 0)

    def test_rejects_wrong_round_traffic_and_invalid_timing(self):
        self.reject("batches", 1, "bytes", 536)
        self.reject("batches", 2, "path", "JAVA")
        self.reject("batches", -2, "round", 3)
        self.reject("batches", -2, "jni", 101)
        self.reject("batches", 0, "inputNs", 0)
        self.reject("batches", 0, "inputNs", 1001)
        self.reject("batches", 0, "elapsedNs", True)
        self.reject("batches", 0, "allocated", -2)

    def test_rejects_truncated_and_misbound_rows(self):
        data = fixture()
        raw = encode(data)
        for invalid in (raw[:-1], raw + b"\n" + raw, raw.replace(b"CODE: 0", b"CODE: -2", 1),
                        instrument("OtherDeviceTest", data)):
            with self.assertRaises(ValueError):
                report.verify_text(invalid)
        data["batches"].append(data["failures"].pop())
        with self.assertRaises(ValueError):
            report.verify_text(encode(data))


if __name__ == "__main__":
    unittest.main()
