"""从原版 Debug 离屏卡片提取可复核的 Rust 蓝图目录，不打包旧引擎。"""
import argparse
import csv
import json
import re
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / "next/android/app/src/main"


def clean(pin):
    # 临时任务引用、随机标识、测试时钟不属于模板常量。
    value = pin.get("value", "")
    if re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", value) or pin["type"].startswith(("PinTime/", "PinDate/")):
        pin.pop("value", None)
    # PinDouble.toString 使用至多四位小数，整数无需保留 .0。
    if pin["type"].startswith("PinDouble/") and value:
        pin["value"] = f"{float(value):.4f}".rstrip("0").rstrip(".")
    for sub in pin.get("add", []):
        clean(sub)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("source", type=Path)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    data = json.loads(args.source.read_text(encoding="utf8"))
    cards = data["cards"]
    ids = [card["id"] for card in cards]
    groups = data["groups"]
    presets = {item for group in groups for item in group["items"]}
    with (ROOT / "next/acceptance/baseline.csv").open(encoding="utf-8-sig") as f:
        expected = {row[1] for row in csv.reader(f) if row[0] == "动作"}
    if len(groups) != 28 or len(ids) != len(expected) or set(ids) != expected:
        raise ValueError("注册表与 test 基线不一致")
    if presets != expected - {"EXECUTE_TASK", "GET_VARIABLE", "SET_VARIABLE", "GET_OR_SET_VARIABLE"}:
        raise ValueError("预设分组或专用动作入口缺失")
    tests = ANDROID.parent / "androidTest/assets/presets.tsv"
    tests.parent.mkdir(parents=True, exist_ok=True)
    rows = []
    for idx, card in enumerate(cards):
        code = card["id"]
        if code in presets:
            hit = {"MANUAL_START": 53, "SEND_TOAST": 54}.get(code, 1000 + idx)
            rows.append(f"{hit}\t{card['title']}\t{code}\n")
    files = {tests: "".join(rows)}
    names = {
        "icon_123", "icon_add", "icon_apps", "icon_area", "icon_battery_android_full",
        "icon_close", "icon_content_copy", "icon_data_array", "icon_drag_pan", "icon_draw",
        "icon_equal", "icon_function", "icon_gesture", "icon_graph_2", "icon_image",
        "icon_keyboard_arrow_down", "icon_line_curve", "icon_match_case", "icon_mobile", "icon_my_location",
        "icon_note_stack", "icon_palette", "icon_person_check", "icon_pinyin", "icon_play_arrow",
        "icon_refresh", "icon_regular_expression", "icon_remove", "icon_settings", "icon_shuffle",
        "icon_timer", "icon_variables",
    }
    names.update(['icon_check_circle', 'icon_cancel', 'icon_help', 'icon_more_horiz', 'icon_search', 'icon_check', 'icon_zoom_out_map', 'icon_drag_left_top', 'icon_drag_right_bottom', 'icon_radio_button_checked', 'icon_keyboard_arrow_up', 'icon_keyboard_arrow_left', 'icon_keyboard_arrow_right', 'icon_visibility', 'icon_zoom_in_map', 'icon_assignment', 'icon_notifications', 'icon_folder', 'icon_widgets', 'icon_text_fields', 'icon_download', 'icon_upload', 'icon_share', 'icon_edit', 'icon_delete'])
    dialog = ROOT / "app/src/main/java/top/bogey/touch_tool/ui/blueprint/selecter/select_icon/SelectIconDialog.java"
    names.update(re.findall(r"R.drawable.(icon_\w+)", dialog.read_text(encoding="utf8").split("private List<Integer> getPresetIcons()")[1].split("return icons;")[0]))
    # 原版多选按标题、说明和原始值过滤，说明从同一组选项资源逐位提取。
    arrays = {node.attrib["name"]: [item.text or "" for item in node.findall("item")]
              for node in ET.parse(ROOT / "app/src/main/res/values/string_array.xml").findall("string-array")}
    for card in cards:
        for pin in card["pins"]:
            clean(pin)
            if pin["type"].startswith("PinMultiSelect/"):
                for key in ("activity_flag", "intent_category", "image_search_scales"):
                    if pin.get("options") == arrays[key]:
                        details = arrays[key + "_desc"]
                        if len(details) != len(arrays[key]):
                            raise ValueError(f"多选说明与选项数量不符 {key}")
                        pin["descriptions"] = details
                        break
        names.add(card["icon"])
    mapping = ["// 由 next/acceptance/catalog.py 从 test 图标生成。", "package org.touchtool.next", "", "internal val actionIcons = mapOf("]
    for name in sorted(names):
        src = ROOT / "app/src/main/res"
        path = src / "drawable-anydpi" / (name + ".xml")
        if not path.exists():
            path = src / "drawable" / (name + ".xml")
        files[ANDROID / "res/drawable" / path.name] = path.read_text(encoding="utf8")
        mapping.append(f'    "{name}" to R.drawable.{name},')
    files[ANDROID / "java/org/touchtool/next/ActionIcons.kt"] = "\n".join(mapping + [")", ""])
    # 每张卡单独一行，复核时只显示发生变化的卡片。
    def encode(obj):
        return json.dumps(obj, ensure_ascii=False, separators=(",", ":"))
    files[ROOT / "next/rust/src/cards.json"] = "{\n" + ",\n".join(
        f'"{key}":[\n' + ",\n".join(map(encode, data[key])) + "\n]" for key in ("groups", "cards")
    ) + ',\n"links":' + encode(data["links"]) + "\n}\n"
    for path, text in files.items():
        if args.check:
            if path.read_text(encoding="utf8") != text:
                raise ValueError(f"目录漂移 {path}")
        else:
            path.write_text(text, encoding="utf8", newline="\n")
    print(len(cards), "个动作", len(groups), "个分组", len(presets), "个预设动作", len(names), "个图标")


if __name__ == "__main__":
    main()
