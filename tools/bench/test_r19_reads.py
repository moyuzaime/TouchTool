"""R19 集合读取核对工具的配对、类型和跨语言开销边界。"""
import gzip
from pathlib import Path
import tempfile
import unittest

if __package__:
    from .r19_reads import verify_read
    from .test_r17_conditions import instrument
else:
    from r19_reads import verify_read
    from test_r17_conditions import instrument


def fixture():
    """独立固定设备输出的预期计数，不调用工具中的控制帧计算公式。"""
    def pair(case, n, steps, events, calls, size):
        return [dict(kind="collectionRead", case=case, path=path, n=n, steps=steps, events=events,
                     jni=jni, bytes=count, sampledHeapGrowth=heap)
                for path, jni, count, heap in (("JAVA", 0, 0, 0), ("RUST_FRAMES", calls, size, 8192))]

    sizes = (0, 7, 1000, 10000)
    return {
        "listQueries": [x for n in sizes for x in pair("list", n, 27, 81, 31, 2440)],
        "mapQueries": [x for n in sizes for x in pair("map", n, 13, 39, 17, 1208)],
        "constructors": pair("make", 1, 5, 15, 9, 504),
        "nestedAliases": pair("list-map", 1, 5, 15, 9, 504) + pair("map-list", 1, 5, 15, 9, 504),
        "nullMembers": pair("null-map", 1, 6, 18, 10, 592) + pair("null-list", 2, 4, 12, 8, 416),
        "childQueries": [
            dict(kind="collectionChild", map=is_map, path=path, steps=4, reads=8, aliases=4, jni=calls, bytes=size)
            for is_map in (False, True) for path, calls, size in (("JAVA", 0, 0), ("RUST_FRAMES", 8, 408))
        ],
    }


def encode(data):
    return instrument("CollectionReadDeviceTest", data)


class ReadTest(unittest.TestCase):
    def test_complete_and_compressed(self):
        raw = encode(fixture())
        result = verify_read(raw)
        self.assertEqual((6, 30, 15, 193, 386, 253, 17928), tuple(
            result[key] for key in ("methods", "rows", "pairs", "steps", "evaluations", "frameJni", "frameBytes")))
        self.assertEqual({"list": [2440] * 4, "map": [1208] * 4}, result["bytesBySize"])
        self.assertEqual(13, len(result["sampledHeapGrowth"]))
        self.assertIn({"case": "map", "n": 10000, "JAVA": 0, "RUST_FRAMES": 8192}, result["sampledHeapGrowth"])
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "read.log.gz"
            path.write_bytes(gzip.compress(raw))
            self.assertEqual(result, verify_read(path))
            self.assertEqual(result, verify_read(path.read_bytes()))

    def test_rejects_pin_jni_and_transfer_drift(self):
        for key, value in (("jni", 30), ("jni", 85), ("bytes", 2448), ("path", "JAVA_FALLBACK"),
                           ("events", 80), ("steps", 27.0), ("n", 1000), ("extra", True)):
            data = fixture()
            data["listQueries"][-1][key] = value
            with self.assertRaises(ValueError):
                verify_read(encode(data))
        data = fixture()
        data["mapQueries"][-2]["bytes"] = 1208
        with self.assertRaises(ValueError):
            verify_read(encode(data))

    def test_rejects_missing_or_invalid_heap_sample(self):
        for value in (None, False, -1, 1.0, 2 ** 63):
            data = fixture()
            data["nullMembers"][0]["sampledHeapGrowth"] = value
            with self.assertRaises(ValueError):
                verify_read(encode(data))
        del data["nullMembers"][0]["sampledHeapGrowth"]
        with self.assertRaises(ValueError):
            verify_read(encode(data))

    def test_rejects_changed_child(self):
        for key, value in (("map", 1), ("map", False), ("reads", 7), ("aliases", 3), ("bytes", 416), ("jni", 7)):
            data = fixture()
            data["childQueries"][-1][key] = value
            with self.assertRaises(ValueError):
                verify_read(encode(data))

    def test_rejects_bad_pairing_and_wrong_method(self):
        data = fixture()
        data["nestedAliases"].reverse()
        with self.assertRaises(ValueError):
            verify_read(encode(data))
        data = fixture()
        data["nestedAliases"].append(data["constructors"].pop())
        with self.assertRaises(ValueError):
            verify_read(encode(data))
        with self.assertRaises(ValueError):
            verify_read(instrument("OtherDeviceTest", fixture()))

    def test_rejects_truncated_or_failed_method(self):
        raw = encode(fixture())
        for invalid in (raw[:-1], raw + b"\n" + raw, raw.replace(b"CODE: 0", b"CODE: -2", 1)):
            with self.assertRaises(ValueError):
                verify_read(invalid)


if __name__ == "__main__":
    unittest.main()
