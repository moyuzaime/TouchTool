"""R15 离线校验。"""
import argparse
import tempfile
from unittest import mock

import r0
import detail_soak
import unittest
from pathlib import Path

import r15
import r15_matrix
import r15_endurance


class ReleaseReportTest(unittest.TestCase):
    def test_frame_duration_and_signed_delta(self):
        sample = dict(round=0, case="T09", expected=1, actual=1, ns=1,
                      before=dict(pssKiB=15), resources=dict(pssKiB=7))
        for motion in r15.MOTIONS:
            sample[motion + "FramesNs"] = [8300000, 8333333, 12000000, 16700000]
        result = r15.window([sample, dict(sample, round=-1), dict(sample, error="failed")], 120)
        self.assertEqual(1, result["samples"])
        self.assertEqual(-8, result["pssKiB"]["p50"])
        pan = result["frames"]["pan"]
        self.assertEqual(0, pan["repeatedVsync"])
        self.assertEqual(1, r15.frames([dict(sample, panRepeatedVsync=1)], 120)["pan"]["repeatedVsync"])
        self.assertEqual(3, pan["8.3ms"]["count"])
        self.assertEqual(2, pan["framePeriod"]["count"])
        self.assertEqual(1, pan["12ms"]["count"])
        self.assertEqual(0, pan["16.7ms"]["count"])
        with self.assertRaises(ValueError):
            r15.window([dict(sample, zoomFramesNs=[])], 120)
        with self.assertRaises(ValueError):
            r15.window([sample], 0)

    def test_require_execution_path(self):
        env = dict(group="D", canvas=False, rustEnabled=True)
        sample = dict(env, case="T13", n=1000, engine="rust", nativeRuns=1, nativeErrors=0)
        r15_matrix.verify("D", "runtime", env, [sample])
        for override in (dict(nativeRuns=0), dict(group="C"), dict(nativeErrors=1), dict(canvas=True)):
            with self.assertRaises(ValueError):
                r15_matrix.verify("D", "runtime", env, [dict(sample, **override)])
        with self.assertRaises(ValueError):
            r15_matrix.verify("B", "runtime", env, [sample])

    def test_independent_packages(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ("A", "B", "candidate"):
                path = root / name
                path.mkdir()
                (path / "test.apk").write_bytes(b"test")
                (path / "app.apk").write_bytes(name.encode())
            r15_matrix.packages(root)
            (root / "candidate" / "app.apk").write_bytes(b"A")
            with self.assertRaises(ValueError):
                r15_matrix.packages(root)

    def test_no_short_or_stalled_canvas(self):
        samples = [dict(elapsedMs=60000*i, cycles=120*i, released=i, live=1) for i in range(1, 31)]
        self.assertEqual(3600, r15_endurance.canvas(samples)["cycles"])
        with self.assertRaises(ValueError):
            r15_endurance.canvas(samples[:-1])
        for override in (dict(elapsedMs=1799999), dict(live=3), dict(released=28), dict(cycles=100)):
            with self.assertRaises(ValueError):
                r15_endurance.canvas(samples[:-1] + [dict(samples[-1], **override)])

    def test_resume_rechecks_raw_baseline(self):
        manifest = dict(serial="device", apk={"A": ["a"*64, "b"*64]}, rounds=10)
        folder = r0.ROOT / "docs/reports/performance/R0"
        for suite in r15_matrix.SUITES:
            env, rows = r0.read_suite(folder, suite)
            env.update(serial="device", apk=r15_matrix.hashes(manifest, "A"))
            with mock.patch.object(r0, "read_suite", return_value=(env, rows)):
                r15_matrix.check_suite(folder, "A", suite, manifest)
                for override in (dict(apk={}), dict(serial="other"), dict(finished=None)):
                    with mock.patch.object(r0, "read_suite", return_value=(dict(env, **override), rows)):
                        with self.assertRaises(ValueError):
                            r15_matrix.check_suite(folder, "A", suite, manifest)
                with self.assertRaises(ValueError):
                    r15_matrix.check_suite(folder, "A", suite, dict(manifest, rounds=11))
            for partial in (rows[:-1], [r for r in rows if r["case"] != rows[0]["case"]]):
                with mock.patch.object(r0, "read_suite", return_value=(env, partial)):
                    with self.assertRaises(ValueError):
                        r15_matrix.check_suite(folder, "A", suite, manifest)

    def test_long_resume_requires_matching_test_package(self):
        manifest = dict(serial="device", apk={r0.PKG: "a"*64, r0.PKG+".test": "b"*64})
        env = dict(manifest, finished=True)
        rows = [dict(elapsedMs=i*60000, cycles=i*2, released=i, live=1) for i in range(1,31)]
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / "canvas7").mkdir()
            with mock.patch.object(r0, "read_suite", return_value=(env, rows)):
                r15_endurance.verify(root, "canvas7", manifest)
                with self.assertRaises(ValueError):
                    r15_endurance.verify(root, "canvas7", dict(manifest, apk={r0.PKG:"a"*64}))
                (root / "canvas7/canvas7.partial").touch()
                with self.assertRaises(ValueError):
                    r15_endurance.verify(root, "canvas7", manifest)

    def test_full_log_requires_work_each_minute(self):
        rows = [dict(targetSec=i, elapsedMs=i*1000, runs=i, pending=0, errors=0, lost=0,
                     records=i*52+i//10*950, highCount=1, highBytes=10, activeNs=1, waitNs=1,
                     drainNs=1, threads=1, pssKiB=1, javaBytes=1, nativeBytes=1)
                for i in range(0,1801,60)]
        with mock.patch.object(r0, "read_suite", return_value=({}, rows)):
            self.assertTrue(detail_soak.analyze(None, "logsoak", 1800)["full"])
            for override in (dict(elapsedMs=1799999), dict(records=1), dict(lost=1), dict(runs=1799)):
                with mock.patch.object(r0, "read_suite", return_value=({}, rows[:-1]+[dict(rows[-1], **override)])):
                    with self.assertRaises(ValueError):
                        detail_soak.analyze(None, "logsoak", 1800)

    def test_missing_manifest_does_not_adopt_prior_samples(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            (root / "canvas7").mkdir()
            args = argparse.Namespace(serial="device", out=root, candidate=root)
            with mock.patch.object(r15_endurance, "identify") as identify:
                with self.assertRaises(ValueError):
                    r15_endurance.run(args)
                identify.assert_not_called()
            self.assertFalse((root / "manifest.json").exists())

    def test_matrix_cannot_replay_first_round_or_reverse_samples(self):
        folder = r0.ROOT / "docs/reports/performance/R0"
        env, rows = r0.read_suite(folder, "runtime")
        sequence = r15_matrix.Sequence()
        with mock.patch.object(r15_matrix, "check_suite", return_value=(env, rows)):
            sequence.accept(folder, "A", "runtime", {})
            with self.assertRaisesRegex(ValueError, "采集顺序"):
                sequence.accept(folder, "A", "runtime", {})
        with mock.patch.object(r15_matrix, "check_suite", return_value=(dict(env, sha256="different"), rows)):
            with self.assertRaisesRegex(ValueError, "采集顺序"):
                sequence.accept(folder, "B", "runtime", {})
        next_env = dict(env, sha256="different", started=env["finished"])
        with mock.patch.object(r15_matrix, "check_suite", return_value=(next_env, rows)):
            sequence.accept(folder, "B", "runtime", {})

    def test_interrupted_canvas_keeps_prior_log(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            folder = root / "canvas7"
            folder.mkdir()
            log = folder / "canvas7.log"
            log.write_text("stopped", encoding="utf8")
            args = argparse.Namespace(serial="device", out=root, candidate=root)
            manifest = dict(serial="device", phases=list(r15_endurance.PHASES),
                            apk={r0.PKG:"a"*64, r0.PKG+".test":"b"*64})
            r0.write_json(root / "manifest.json", manifest)
            with mock.patch.object(r15_endurance, "identify", return_value=manifest), mock.patch.object(r0, "run") as run:
                with self.assertRaisesRegex(ValueError, "中断记录"):
                    r15_endurance.run(args)
                run.assert_not_called()
                self.assertEqual("stopped", log.read_text("utf8"))
