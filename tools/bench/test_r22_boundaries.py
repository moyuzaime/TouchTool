"""核实边界事件身份、样本顺序、授权缺口及资源释放。"""
import gzip
import unittest

if __package__:
    from . import r22_boundaries as report
    from .test_r17_conditions import instrument
else:
    import r22_boundaries as report
    from test_r17_conditions import instrument


def fixture(permitted=False):
    return report._expected([1024, 2048, 4096], permitted)


def encode(rows):
    raw = instrument("Fixture", rows)
    for key in rows:
        name, method = key.split("#")
        start = report.BASE + "runtime.engine.Fixture"
        raw = raw.replace(f"{start}\nINSTRUMENTATION_STATUS: test={key}\n".encode(),
                          f"{name}\nINSTRUMENTATION_STATUS: test={method}\n".encode())
    return raw


class BoundaryTest(unittest.TestCase):
    def test_combined_and_independent(self):
        for permitted in (False, True):
            rows = fixture(permitted)
            combined = report.verify(encode(rows))
            system = encode({k: v for k, v in rows.items() if k.startswith(report.SYSTEM)})
            windows = encode({k: v for k, v in rows.items() if k.startswith(report.WINDOW)})
            separated = report.verify(gzip.compress(system), windows)
            self.assertEqual(1, len(combined.pop("sha256")))
            self.assertEqual(2, len(separated.pop("sha256")))
            self.assertEqual(combined, separated)
            self.assertFalse(combined["processDeathTested"])
            self.assertEqual("detached" if permitted else "notAuthorized", combined["systemOverlay"])
            self.assertEqual(2 if permitted else 0, combined["systemMessages"])
            self.assertEqual((6, 17, 2), (combined["methods"], combined["rows"], combined["activityMessages"]))
            with self.assertRaises(ValueError):
                report.verify(windows, system)

    def reject(self, name, pos=0, **edits):
        rows = fixture()
        rows[name][pos].update(edits)
        with self.assertRaises(ValueError):
            report.verify(encode(rows))

    def test_overlay_proof(self):
        self.reject(report.WINDOW + "overlayAvailability", visible=2)
        self.reject(report.WINDOW + "overlayAvailability", state="detached")
        self.reject(report.WINDOW + "overlayAvailability", permitted=0)
        self.reject(report.WINDOW + "deniedRetry", appAttempts=8)
        self.reject(report.WINDOW + "deniedRetry", cleanup=7)
        self.reject(report.WINDOW + "activityContent", detached=False)

    def test_controlled_responses(self):
        self.reject(report.SYSTEM + "screenStateTransitions", 6, pin=0)
        self.reject(report.SYSTEM + "screenStateTransitions", 7, path="RUST_VM")
        self.reject(report.SYSTEM + "revokeAfterRegistration", 2, consumed=1)
        self.reject(report.SYSTEM + "revokeAfterRegistration", 1, calls=2)
        self.reject(report.SYSTEM + "revokeAfterRegistration", 0, stopped=1)

    def test_release_and_missing_rows(self):
        self.reject(report.SYSTEM + "trimDuringLease", 1, level=20)
        self.reject(report.SYSTEM + "trimDuringLease", 2, evictedBytes=0)
        self.reject(report.SYSTEM + "trimDuringLease", 0, evictedBytes=True)
        self.reject(report.SYSTEM + "trimDuringLease", 0, leasedAfter=16)
        raw = encode(fixture())
        for bad in (raw[:-1], raw + b"\n" + raw, raw.replace(b"CODE: 0", b"CODE: -2", 1)):
            with self.assertRaises(ValueError):
                report.verify(bad)


if __name__ == "__main__":
    unittest.main()
