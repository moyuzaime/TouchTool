"""R22 协议验收拒绝漏卡、错绑路径、错误终态、资源遗漏和重复执行。"""
import gzip
from pathlib import Path
import tempfile
import unittest

if __package__:
    from . import r22_adapters as report
    from .test_r17_conditions import instrument
else:
    import r22_adapters as report
    from test_r17_conditions import instrument


def fixture():
    return {method: [report._case(card, path, sample) for card in report.PINS for sample in report.CASES]
            for method, path in report.PATHS.items()}


def encode(data):
    return instrument("AdapterMatrixDeviceTest", data)


def regression():
    methods = {"EngineAdapterDeviceTest#registeredRequests": [], **dict.fromkeys(report.BUSINESS, [])}
    methods["PilotDeviceTest#file"] = [
        dict(kind="pilotFile", path=path, overwrites=1, appends=1, afterStop=0, ioFailure=1)
        for path in ("JAVA", "RUST_VM")]
    raw = instrument("Dummy", methods)
    for key in methods:
        cls, method = key.split("#")
        raw = raw.replace(f"Dummy\nINSTRUMENTATION_STATUS: test={key}\n".encode(),
                          f"{cls}\nINSTRUMENTATION_STATUS: test={method}\n".encode())
    return raw


class MatrixTest(unittest.TestCase):
    def test_all_cards_and_gzip(self):
        data = fixture()
        raw = encode(data)
        result = report.verify_matrix(raw)
        self.assertEqual(3, result["methods"])
        self.assertEqual(234, result["rows"])
        self.assertEqual(13, len(result["cards"]))
        self.assertEqual(dict(calls=234, consumed=39, failed=39, cancelled=39, unknown=117, applied=39,
                              cancelHooks=156, released=390, stopped=195, finished=234, progress=351,
                              actionLogs=585), result["totals"])
        for card, width in (("HTTP_REQUEST", 15), ("HTTP_SERVER_RESPONSE", 5), ("SEND_BROADCAST", 7)):
            row = result["cards"][card]
            self.assertEqual((width, 18, 30, 45), (row["pins"], row["calls"], row["released"], row["actionLogs"]))
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "matrix.log.gz"
            path.write_bytes(gzip.compress(raw))
            self.assertEqual(result, report.verify_matrix(path))
            self.assertEqual(result, report.verify_matrix(path.read_bytes()))

    def reject(self, sample, **fields):
        data = fixture()
        next(row for row in data["controlFrames"] if row["card"] == "HTTP_REQUEST"
             and row["sample"] == sample).update(fields)
        with self.assertRaises(ValueError):
            report.verify_matrix(encode(data))

    def test_rejects_replay_and_wrong_path(self):
        self.reject("SUCCESS", calls=2)
        self.reject("SUCCESS", path="JAVA_FALLBACK")
        self.reject("SUCCESS", backend="system")
        self.reject("SUCCESS", frame=1)
        self.reject("SUCCESS", pins=14)
        self.reject("FAILED", applied=1)
        self.reject("FAILED", stopped=1)

    def test_rejects_stopped_as_confirmed_and_leaks(self):
        self.reject("STOP_READY", cancelled=1, unknown=0)
        self.reject("STOP_READY", released=2)
        self.reject("CANCELLED", cancelHooks=0)
        self.reject("CANCELLED", handlesDelta=1)
        self.reject("TIMEOUT", progress=3)
        self.reject("DENIED", events="ENTER/REQUEST/RETURN/EXIT")
        self.reject("DENIED", actionLogs=2)
        self.reject("DENIED", payload="unexpected")

    def test_rejects_card_or_method_substitution(self):
        data = fixture()
        rows = data["javaDispatch"]
        rows[:6] = rows[-6:]
        with self.assertRaises(ValueError):
            report.verify_matrix(encode(data))
        data = fixture()
        data["controlFrames"], data["javaDispatch"] = data["javaDispatch"], data["controlFrames"]
        with self.assertRaises(ValueError):
            report.verify_matrix(encode(data))

    def test_rejects_truncated_and_replayed_output(self):
        data = fixture()
        raw = encode(data)
        for invalid in (raw[:-1], raw + b"\n" + raw, raw.replace(b"CODE: 0", b"CODE: -2", 1),
                        instrument("OtherDeviceTest", data)):
            with self.assertRaises(ValueError):
                report.verify_matrix(invalid)

    def test_engine_subset(self):
        raw = regression()
        result = report.verify_engine_samples(raw)
        self.assertEqual(9, len(result["samples"]))
        self.assertIn("未注入", result["samples"]["TOUCH"]["scope"])
        self.assertEqual(["HTTP_REQUEST", "HTTP_SERVER_RESPONSE", "SEND_BROADCAST", "SEND_TOAST"],
                         result["outsideSubset"])
        self.assertEqual(7, report.verify_engine_samples(raw.replace(b"\n", b"\r\n"))["methods"])
        for invalid in (raw.replace(b"fileAndLogExactlyOnce", b"other"), raw.replace(b"registeredRequests", b"other"),
                        raw.replace(b'"afterStop": 0', b'"afterStop": 1')):
            with self.assertRaises(ValueError):
                report.verify_engine_samples(invalid)


if __name__ == "__main__":
    unittest.main()
