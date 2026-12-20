"""R20 几何结果、P13 样本和路径证据的拒绝边界。"""
import gzip
from pathlib import Path
import tempfile
import unittest

if __package__:
    from . import r20_geometry as report
    from .test_r17_conditions import instrument
else:
    import r20_geometry as report
    from test_r17_conditions import instrument


def fixture():
    """填入不固定的诊断耗时。计数、坐标和反例由各测试单独给出。"""
    data = report._expected()
    for method, rows in data.items():
        for row in rows:
            if row["kind"] == "visionGeometry":
                row.update(referenceNs=110, standardNs=90)
            else:
                row["conditionNs"] = 0 if method == "croppedOffsets" else 5
    return data


def encode(data):
    raw = instrument("GeometryConditionsDeviceTest", data)
    return raw.replace(b".runtime.engine.", b".utils.")


class GeometryTest(unittest.TestCase):
    def test_complete_and_compressed(self):
        raw = encode(fixture())
        result = report.verify_geometry(raw)
        self.assertEqual((6, 142, 65, 144, 131, 404, 19952), tuple(
            result[key] for key in ("methods", "rows", "pairs", "steps", "evaluations", "frameJni", "frameBytes")))
        samples = result["vision"]
        boxes = ["137 89 185 137", "87 137 135 185", "135 87 183 135", "89 135 137 183"]
        self.assertEqual(boxes + ["miss"] * 4 + boxes, [sample["box"] for sample in samples])
        self.assertEqual(110, samples[1]["referenceNs"])
        self.assertEqual(5, samples[1]["RUST_FRAMES_conditionNs"])
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "geometry.log.gz"
            path.write_bytes(gzip.compress(raw))
            self.assertEqual(result, report.verify_geometry(path))
            self.assertEqual(result, report.verify_geometry(path.read_bytes()))

    def reject(self, method, index, key, value):
        data = fixture()
        data[method][index][key] = value
        with self.assertRaises(ValueError):
            report.verify_geometry(encode(data))

    def test_rejects_sign_edge_and_empty_intersection(self):
        self.reject("conversions", 0, "observed", "-52 -60 1 -19 26 18")
        self.reject("boundaries", 11, "answer", True)
        self.reject("intersections", -1, "observed", "2 0 0 0 0 0 0")
        self.reject("intersections", 1, "observed", "0 -11 -7 10 12 0 2")

    def test_rejects_color_and_crop_errors(self):
        self.reject("colorMetrics", 0, "answer", False)
        self.reject("colorMetrics", 3, "answer", True)
        self.reject("colorMetrics", -1, "observed", "3")
        self.reject("croppedOffsets", 1, "observed", "-7 8 13 24")
        self.reject("croppedOffsets", -1, "observed", "0 0 112 88")

    def test_rejects_wrong_rotation_or_eager_miss(self):
        self.reject("rotatedVision", 3, "frame", "0 0 320 224")
        self.reject("rotatedVision", 9, "box", "87 137 135 185")
        self.reject("rotatedVision", 14, "evaluations", 3)
        self.reject("rotatedVision", -1, "observed", "111 161")
        self.reject("rotatedVision", -2, "sample", "320x224-48-hit/270")

    def test_rejects_timing_path_or_jni_drift(self):
        self.reject("rotatedVision", 0, "referenceNs", False)
        self.reject("rotatedVision", 0, "standardNs", 0)
        self.reject("croppedOffsets", 0, "conditionNs", 123)
        self.reject("boundaries", 2, "conditionNs", -1)
        self.reject("intersections", 1, "path", "JAVA_FALLBACK")
        self.reject("conversions", 1, "jni", 7)
        self.reject("conversions", 1, "bytes", 296)
        self.reject("conversions", 0, "answer", 0)

    def test_rejects_truncated_or_misbound_rows(self):
        data = fixture()
        raw = encode(data)
        for invalid in (raw[:-1], raw + b"\n" + raw, raw.replace(b"CODE: 0", b"CODE: -2", 1),
                        instrument("GeometryConditionsDeviceTest", data)):
            with self.assertRaises(ValueError):
                report.verify_geometry(invalid)
        data["intersections"].append(data["boundaries"].pop())
        with self.assertRaises(ValueError):
            report.verify_geometry(encode(data))


if __name__ == "__main__":
    unittest.main()
