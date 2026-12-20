"""验证配对 DEX 的类所有权和资源字段，避免将引用字符串误判为类定义。"""
from pathlib import Path
import struct
import tempfile
import unittest
import zipfile

import apk_bridge as bridge


class ApkBridgeTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.apk = Path(temp.name) / "app.apk"

    def test_class_definition_and_dex_references_are_distinct(self):
        # 主包和测试包独立编译，类型表里含父类名并不说明定义存在。
        names = ["Lsample/Test;", "Lapp/R$id;", "[Lmlkit/LazyMap;", "title"]
        raw = bytearray(112 + 4 * 4 + 3 * 4 + 8 + 32)
        raw[0:8] = b"dex\n039\0"
        struct.pack_into("<IIII", raw, 56, 4, 112, 3, 128)
        struct.pack_into("<II", raw, 80, 1, 140)
        struct.pack_into("<II", raw, 96, 1, 148)
        struct.pack_into("<III", raw, 128, 0, 1, 2)
        struct.pack_into("<HHI", raw, 140, 1, 0, 3)
        for index, name in enumerate(names):
            struct.pack_into("<I", raw, 112 + 4 * index, len(raw))
            raw.extend(bytes([len(name)]) + name.encode() + b"\0")
        struct.pack_into("<I", raw, 32, len(raw))
        with zipfile.ZipFile(self.apk, "w") as archive:
            archive.writestr("classes.dex", raw)
        classes, refs, fields = bridge.inventory(self.apk)
        self.assertEqual({names[0]}, classes)
        self.assertEqual({names[0], names[1], names[2][1:]}, refs)
        self.assertEqual({names[1]: {"title"}}, fields)
        with zipfile.ZipFile(self.apk, "a") as archive:
            archive.writestr("classes2.dex", raw)
        with self.assertRaisesRegex(ValueError, "重复类"):
            bridge.inventory(self.apk)

    def test_missing_parent_and_resource_are_reported(self):
        host = "Lcom/google/mlkit/common/sdkinternal/LazyInstanceMap;"
        shared = "Ltop/bogey/touch_tool/R$attr;"
        test = "Lcom/google/mlkit/vision/text/internal/zzp;"
        base = ({host, shared}, set(), {shared: {"style", "unused"}})
        own = ({test}, {host, test, shared, "Landroid/os/Handler;"}, {shared: {"style"}})
        candidate = ({shared}, set(), {shared: {"unused"}})
        result = bridge.compare(base, candidate, own)
        self.assertEqual([host], result["missing"])
        self.assertEqual([shared + " style"], result["missingResourceFields"])
        self.assertEqual([], bridge.compare(base, base, own)["missing"])
        rules = bridge.keep(base, own)
        self.assertIn("com.google.mlkit.common.sdkinternal.LazyInstanceMap", rules)
        self.assertIn("*** style;", rules)
        self.assertNotIn("unused", rules)
        self.assertNotIn("android.os.Handler", rules)
        self.assertNotIn("zzp", rules)

    def test_empty_or_invalid_dex_is_rejected(self):
        for name in ("classes.dex", "model.tflite"):
            with zipfile.ZipFile(self.apk, "w") as archive:
                archive.writestr(name, b"fixture")
            with self.assertRaises(ValueError):
                bridge.inventory(self.apk)

    def test_present_registration_name_is_insufficient_without_constructor(self):
        entries = ("common/internal/CommonComponentRegistrar", "vision/barcode/internal/BarcodeRegistrar",
                   "vision/common/internal/VisionCommonRegistrar", "vision/text/internal/TextRegistrar")
        keys = ["Lcom/google/mlkit/" + name + ";" for name in entries]
        methods = {"<init>()V", "getComponents()Ljava/util/List;"}
        app = {name: set(methods) for name in keys[:3]}
        test = {keys[3]: set(methods)}
        self.assertEqual([], bridge.missing_registrars(app, test))
        for names in app.values():
            names.remove("<init>()V")
        missing = bridge.missing_registrars(app, test)
        self.assertEqual(3, len(missing))
        self.assertTrue(all(reason.endswith("<init>()V") for reason in missing))
        app[keys[3]] = test[keys[3]]
        self.assertIn(keys[3] + " 归属错误", bridge.missing_registrars(app, test))

    def test_startup_requires_real_public_instance_constructor(self):
        # class_data 中 method_idx 是差分编码。仅测试该表，与类型表里的类名分开核验。
        data = bytearray(80)
        data[16:23] = bytes([0, 0, 1, 0, 0, 1, 42])
        struct.pack_into("<HHI", data, 32, 0, 0, 0)
        values = {92: 32, 76: 48, 52: 0, 56: 0}
        methods = bridge.declared_registration(data, 16, values.get, lambda _: "<init>", ["V"])
        self.assertEqual({"<init>()V"}, methods)
        entries = dict.fromkeys(bridge.STARTUP, methods)
        self.assertEqual([], bridge.missing_startup(entries))
        for access in (2, 9):
            data[21] = access
            name = "Landroidx/work/impl/WorkDatabase_Impl;"
            entries[name] = bridge.declared_registration(data, 16, values.get, lambda _: "<init>", ["V"])
            self.assertEqual([name + " <init>()V"], bridge.missing_startup(entries))
