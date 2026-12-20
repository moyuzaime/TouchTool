"""重放 K70 真实数据，拒绝截断、换用例、错误命中及错配的整任务成本。"""
import gzip
import unittest
from pathlib import Path

from r17_formula import expression, rounding


class FormulaTests(unittest.TestCase):
    folder = Path(__file__).resolve().parents[2] / "docs/reports/performance/R17/num2"

    def altered(self, name, check, edits):
        data = gzip.decompress((self.folder / (name + ".log.gz")).read_bytes())
        check(data)
        for old, new in edits:
            with self.subTest(before=old):
                self.assertIn(old, data)
                with self.assertRaises(ValueError):
                    check(data.replace(old, new, 1))

    def test_expression(self):
        self.altered("expression", expression, [
            (b'"steps":1001', b'"steps":1000'), (b'"block":1', b'"block":8'),
            (b'"reuse":true', b'"reuse":false'), (b'"elapsedNs":', b'"elapsedNs":-'),
            (b"INSTRUMENTATION_CODE: -1", b""), (b'"invalid":true', b'"invalid":false')])

    def test_rounding(self):
        self.altered("round", rounding, [
            (b'"hit":true', b'"hit":false'), (b"JAVA_FALLBACK", b"JAVA"),
            (b'"index":2', b'"index":1'), (b"RoundingModeDeviceTest", b"AnotherTest")])
