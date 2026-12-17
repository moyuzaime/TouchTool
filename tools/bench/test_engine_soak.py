"""只用合成协议样本核对 R15 采集器，不生成验收证据。"""
import gzip
import hashlib
import json
import tempfile
import unittest
from pathlib import Path

import engine_soak as runner


class SoakReportTest(unittest.TestCase):
    def packet(self, folder, phase="math", fault=None):
        name = "smoke-" + phase
        rows = [{"kind": "env", "model": "test"}]
        for i in range(3):
            stats = dict.fromkeys(runner.COUNTERS + runner.GAUGES, 0)
            stats.update(nativeRuns=5 * i, jniCalls=i * 10, steps=5 * 2049 * i, handles=1)
            rows.append(dict(kind="soak", phase=phase, elapsedMs=i * 5000, targetSec=i * 5, work=5 if i else 0,
                             cycles=5 * i, n=1024, terms=16, frames=i * 5, branches=i * 10, resources=stats))
        rows.append(dict(kind="finish", phase=phase, resources=dict(handles=0, activeRuns=0, cacheBytes=0)))
        if fault:
            fault(rows)
        blob = gzip.compress("\n".join(map(json.dumps, rows)).encode())
        (folder / (name + ".jsonl.gz")).write_bytes(blob)
        runner.r0.write_json(folder / (name + "-env.json"),
                             dict(serial="test", apk={}, phase=phase, period=5, duration=10, smoke=True,
                                  sha256=hashlib.sha256(blob).hexdigest()))
        return name

    def test_each_phase(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            for phase in runner.DURATION:
                name = self.packet(folder, phase)
                result, events, _ = runner.validate(folder, name)
                self.assertEqual(result["totals"]["work"], 10)
                self.assertEqual([row["rate"] for row in events], [1, 1])
            runner.report(folder)
            self.assertEqual(len(json.loads((folder / "soak.json").read_text())), 5)

    def test_invalid_counter_coverage_and_sha(self):
        with tempfile.TemporaryDirectory() as temp:
            folder = Path(temp)
            for fault in (lambda rows: rows[1].update(work=1), lambda rows: rows.pop(2),
                          lambda rows: rows[2]["resources"].update(fallbacks=1),
                          lambda rows: rows[2]["resources"].update(steps=0),
                          lambda rows: rows[-1]["resources"].update(handles=1)):
                with self.assertRaises(ValueError):
                    runner.validate(folder, self.packet(folder, fault=fault))
            name = self.packet(folder)
            (folder / (name + ".jsonl.gz")).write_bytes(b"bad")
            with self.assertRaises(ValueError):
                runner.validate(folder, name)


if __name__ == "__main__":
    unittest.main()
