"""压测汇总必须区分预热、回退和异常退出，不能用缺失样本计算达标比例。"""
import json
from pathlib import Path
import tempfile
import unittest

from engine_report import read_status, summarize, validate


def sample(index, latency):
    return {"kind": "engine", "n": 1000, "case": "T13", "round": index,
            "nativeRuns": 1, "path": "RUST_VM", "steps": 1000, "actual": 1000,
            "sleeps": 1000, "cachedBytes": 512, "hits": int(index >= 0),
            "compiles": int(index < 0), "ns": latency}


class EngineReportTest(unittest.TestCase):
    def test_preheat_and_nearest_rank(self):
        rows = [sample(-1, 99999)] + [sample(i, i + 1) for i in range(100)]
        summary = summarize(rows)
        self.assertEqual({"p50": 50, "p95": 95, "max": 100}, summary["T13/1000"]["ns"])
        self.assertEqual(100, summary["T13/1000"]["rounds"])
        with self.assertRaises(KeyError):
            validate(summary)

    def test_missing_duplicate_or_fallback(self):
        for rows in ([sample(1, 1)], [sample(0, 1), sample(0, 1)], [sample(0, 1) | {"hits": 0}],
                     [sample(0, 1) | {"path": "JAVA_FALLBACK"}], [sample(0, 1) | {"sleeps": 0}]):
            with self.assertRaises(ValueError):
                summarize(rows)

    def test_windows_progress_and_truncation(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "status.txt"
            row = sample(0, 1)
            data = "INSTRUMENTATION_STATUS: r0=" + json.dumps(row)
            for encoding in ("utf-8", "utf-16"):
                for suffix in ("", "\nFAILURES!!!", "\nProcess crashed."):
                    path.write_text(data + suffix, encoding=encoding)
                    with self.assertRaises(ValueError):
                        read_status(path)
                path.write_text(data + "\nOK (1 test)\n", encoding=encoding)
                self.assertEqual([row], read_status(path))


if __name__ == "__main__":
    unittest.main()
