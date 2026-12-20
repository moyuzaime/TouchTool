"""以 V3.1 归档在临时目录生成测试副本，命令、安装与设备状态全部模拟。"""
from contextlib import nullcontext
from datetime import datetime, timedelta, timezone
import gzip
import json
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest import mock

import r23_pair as p


def junit(suite, count):
    """模拟每条 JSON 行拆出后保留的 instrumentation 诊断流。"""
    fields = dict(current="1", numtests="1", id="AndroidJUnitRunner", test=suite)
    fields["class"] = "top.bogey.touch_tool." + p.r0.SUITES[suite]
    entry = "".join(f"INSTRUMENTATION_STATUS: {k}={v}\n" for k, v in fields.items())
    return (entry + "INSTRUMENTATION_STATUS_CODE: 1\n" + "INSTRUMENTATION_STATUS_CODE: 2\n" * count
            + entry + "INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n").encode()


def rewrite(folder, suite, edit):
    """同步更新两处摘要，检查验证器能否识别内容错误。"""
    file = folder / (suite + ".jsonl.gz")
    rows = [json.loads(line) for line in gzip.decompress(file.read_bytes()).splitlines()]
    edit(rows)
    data = b"".join(p.canonical(r) + b"\n" for r in rows)
    file.write_bytes(gzip.compress(data))
    for key in ("env", "boundary"):
        path = folder / f"{suite}-{key}.json"
        p.r0.write_json(path, dict(p.read(path), sha256=p.sha(data)))


def evidence(root):
    """构建有独立时序与摘要的四轮模拟样本。"""
    old = p.read(p.REFERENCE / "frozen.json")["candidate"]
    apks = dict(v31={p.r0.PKG: old["apk"]["sha256"], p.r0.PKG + ".test": old["testSha256"]},
                candidate={p.r0.PKG: "a" * 64, p.r0.PKG + ".test": "b" * 64})
    info = dict(order=list(p.ORDER), serial=p.DEVICE[0], model=p.DEVICE[1], rounds=10, group="E", apk=apks,
                revisions={"v31": old["revision"], "candidate": "c" * 40})
    p.r0.write_json(root / "manifest.json", info)
    source = p.REFERENCE / "matrix/0/E"
    start = datetime(2026, 12, 20, 9, tzinfo=timezone.utc)
    for key in p.ORDER:
        version = key[1:]
        apk = apks[version]
        dest = root / key[0] / version
        dest.mkdir(parents=True)
        for suite in p.matrix.SUITES:
            env = p.read(source / (suite + "-env.json"))
            stop = start + timedelta(seconds=45)
            env.update(started=start.isoformat(), finished=stop.isoformat(), apk=apk)
            start = stop + timedelta(seconds=7)
            file = suite + ".jsonl.gz"
            shutil.copy(source / file, dest / file)
            count = len(gzip.decompress((dest / file).read_bytes()).splitlines())
            log = junit(suite, count)
            (dest / (suite + ".log")).write_bytes(log)
            proof = dict(before=apk, after=apk, beforeKHz=[950000], afterKHz=None, logSha256=p.sha(log))
            p.r0.write_json(dest / (suite + "-env.json"), env)
            p.r0.write_json(dest / (suite + "-boundary.json"), proof)
            rewrite(dest, suite, lambda rows: rows[1]["resources"].update(elapsedMs=int(start.timestamp())))
    return info


class PairTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.temp = tempfile.TemporaryDirectory()
        cls.source = Path(cls.temp.name)
        cls.info = evidence(cls.source)

    @classmethod
    def tearDownClass(cls):
        cls.temp.cleanup()

    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.base = Path(temp.name)
        self.root = self.base / "test"
        shutil.copytree(self.source, self.root)
        self.folder = self.root / "0/v31"

    def test_full(self):
        result = p.analyze(self.root)
        self.assertEqual(list(p.ORDER), list(result["samples"]))
        for sample in result["samples"].values():
            self.assertEqual(720, sum(r["total"] for r in sample["groups"].values()))
            self.assertEqual(120, sample["windows"]["T10/1000"]["frames"]["pan"]["count"])
        for delta in result["comparisons"].values():
            self.assertEqual(42, len(delta))
            self.assertTrue(all(r["state"] == "comparable" for r in delta.values()))
        json.dumps(result, allow_nan=False)

    def test_partial(self):
        (self.folder / "runtime.partial").touch()
        with self.assertRaises(ValueError):
            p.analyze(self.root)

    def test_flags(self):
        file = self.folder / "runtime-env.json"
        env = p.read(file)
        env["flags"] += ["-e", "only", "T01"]
        p.r0.write_json(file, env)
        with self.assertRaisesRegex(ValueError, "套件"):
            p.analyze(self.root)

    def test_post_install_swap(self):
        file = self.folder / "runtime-boundary.json"
        p.r0.write_json(file, dict(p.read(file), after=self.info["apk"]["candidate"]))
        with self.assertRaisesRegex(ValueError, "套件"):
            p.analyze(self.root)

    def test_schedule(self):
        rewrite(self.folder, "blueprint", lambda rows: rows[2].update(cards=99))
        with self.assertRaisesRegex(ValueError, "工作量"):
            p.analyze(self.root)

    def test_receipt(self):
        file = self.folder / "runtime.log"
        file.write_bytes(file.read_bytes().replace(b"test=runtime", b"test=other"))
        with self.assertRaisesRegex(ValueError, "入口"):
            p.analyze(self.root)
        file.write_bytes(junit("runtime", 584))
        with self.assertRaisesRegex(ValueError, "回执"):
            p.analyze(self.root)

    def test_mismatch(self):
        def alter(rows):
            for row in rows[1:]:
                if row["case"] == "T01" and row["n"] == 1000:
                    row["resources"]["tempTenthsC"] += 31
                if row["case"] == "T13":
                    row["resources"].pop("thermal")
                if row["case"] == "T02" and row["round"] == -1:
                    row["actual"] = -1
        rewrite(self.folder, "runtime", alter)
        delta = p.analyze(self.root, "0candidate")["comparisons"]["0"]
        for case in ("T01/1000", "T13/1000", "T02/10000"):
            self.assertEqual("incompatible", delta[case]["state"])
            self.assertNotIn("ns", delta[case])

    def test_dry_dispatch(self):
        def collect(folder, suite, apk):
            folder.mkdir(parents=True, exist_ok=True)
            for file in self.folder.glob(suite + "*"):
                shutil.copy(file, folder / file.name)
        def digest(file):
            return self.info["apk"][file.parent.name][next(k for k in p.PACKAGES if p.PACKAGES[k] == file.name)]
        out = self.base / "fresh"
        with mock.patch.object(p, "builds", return_value=self.info), \
             mock.patch.object(p.r0, "device_guard", return_value=nullcontext()), \
             mock.patch.object(p.r0, "require_idle"), mock.patch.object(p, "digest", side_effect=digest), \
             mock.patch.object(p.subprocess, "check_output", side_effect=["0", p.DEVICE[1]] * 4), \
             mock.patch.object(p.subprocess, "run") as install, \
             mock.patch.object(p, "collect_one", side_effect=collect) as dispatch:
            with self.assertRaises(ValueError):
                p.run(out, self.base, "other", "0v31")
            with self.assertRaises(ValueError):
                p.run(out, self.base, p.DEVICE[0], "0candidate")
            p.run(out, self.base, p.DEVICE[0], "0v31")
            p.run(out, self.base, p.DEVICE[0], "0v31")
            (out / "1/candidate").mkdir(parents=True)
            (out / "1/candidate/runtime.log").touch()
            with self.assertRaisesRegex(ValueError, "跨组"):
                p.run(out, self.base, p.DEVICE[0], "0candidate")
            self.assertEqual(2, dispatch.call_count)
            self.assertEqual(2, install.call_count)
            for call, file in zip(install.call_args_list, p.PACKAGES.values()):
                self.assertEqual(["adb", "-s", p.DEVICE[0], "install", "-r", str(self.base / "v31" / file)],
                                 call.args[0])


if __name__ == "__main__":
    unittest.main()
