"""合成回放故障注入。使用设备日志时由 causal_events.py 独立解析。"""
import gzip
import hashlib
import json
from pathlib import Path
import unittest

from causal_events import PREFIX, expected, verify


def transcript(rows):
    """反序输出各分支，确认判据不依赖兄弟分支在文件中的位置。"""
    lines = []
    for names in (("parallel",), ("debug", "observer"), ("compute",)):
        lines.append("INSTRUMENTATION_STATUS_CODE: 1")
        for key, row in reversed(list(rows.items())):
            if key[0] in names:
                lines += [PREFIX + json.dumps(row), "INSTRUMENTATION_STATUS_CODE: 2"]
        lines.append("INSTRUMENTATION_STATUS_CODE: 0")
    return "\n".join(lines + ["OK (3 tests)", "INSTRUMENTATION_CODE: -1", ""])


class CausalEventsTest(unittest.TestCase):
    def test_archive(self):
        """绑定实际隔离 APK 指纹及原始输出，重算逐事件判据。"""
        archive = Path(__file__).resolve().parents[2] / "docs/reports/performance/R16/causal"
        raw = gzip.decompress((archive / "causal.log.gz").read_bytes())
        metadata = json.loads((archive / "manifest.json").read_bytes())
        self.assertEqual(metadata["model"], "23113RKC6C")
        self.assertEqual(metadata["serial"], "dae279cb")
        self.assertEqual(metadata["sha256"], {
            "top.bogey.touch_tool.r0": "3d39111188e6497a157ab54b7daadba62aedc32e6b99aa30bf9438950202e904",
            "top.bogey.touch_tool.r0.test": "059785884f2bef4d80521515cf425e4b0e276c53088f8792b66863a2444005b3",
        })
        self.assertEqual(hashlib.sha256(raw).hexdigest(),
                         "e9f6b2bc2ac85bebc8fc87b414b6e8a79feeb0af48b0f64434111dd76d77164a")
        self.assertEqual(verify(raw.decode("utf-8")), {"rows": 12, "events": 172})

    def test_independent_lane_order(self):
        self.assertEqual(verify(transcript(expected())), {"rows": 12, "events": 172})

    def test_truncated_or_skipped(self):
        text = transcript(expected())
        for bad in (text[:-13], text.replace("CODE: 0", "CODE: -3", 1),
                    text.replace("INSTRUMENTATION_STATUS_CODE: 2", "", 1),
                    text.replace("CODE: 0", "CODE: 2", 1)):
            with self.assertRaises(ValueError):
                verify(bad)

    def test_duplicate_or_missing(self):
        rows = expected()
        rows.pop(("parallel", "RUST_FRAMES", 2))
        with self.assertRaises(ValueError):
            verify(transcript(rows))
        rows = expected()
        rows["parallel", "RUST_FRAMES", 2] = rows["parallel", "RUST_FRAMES", 1]
        with self.assertRaises(ValueError):
            verify(transcript(rows))
        with self.assertRaises(ValueError):
            verify(transcript(expected()).replace('"kind":', '"kind":"wrong","kind":', 1))

    def test_any_mutated_lane_fails(self):
        for key in expected():
            rows = expected()
            rows[key]["events"][2] = "3/1/exit/77"
            with self.assertRaisesRegex(ValueError, "第 3 项"):
                verify(transcript(rows))

    def test_duplicate_notification_failure_or_wrong_path(self):
        for key, field, value in [
            (("compute", "RUST_COMPUTE", 0), "received", ["0=1"] * 6),
            (("debug", "JAVA", 0), "pauses", [1, 0]),
            (("observer", "RUST_VM", 0), "delivered", 7),
            (("parallel", "RUST_FRAMES", 0), "exits", [1, 2]),
            (("parallel", "JAVA", 0), "lost", 1),
        ]:
            rows = expected()
            rows[key]["evidence"][field] = value
            with self.assertRaises(ValueError):
                verify(transcript(rows))
        with self.assertRaises(ValueError):
            verify(transcript(expected()).replace("RUST_VM", "JAVA_FALLBACK", 1))


if __name__ == "__main__":
    unittest.main()
