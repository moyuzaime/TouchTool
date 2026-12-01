#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 docs/卡片使用说明.md 渲染成文档站页面 docs/docs/cards/index.html（纯标准库）。

用法：
  python tools/docs/gen_cards_html.py          # 重新生成 cards/index.html
  python tools/docs/gen_cards_html.py --check  # 只比对，不一致返回 1

页面结构沿用手写版（docs/docs/cards/index.html）：固定顶栏 + 目录（#group-N）
+ 每章 blockquote + 每张卡一个 h3（#card-<ActionType>）+ 无序列表。
「代码」里的仓库相对链接转成 GitHub（fork/test 分支）链接；渲染图转成
`../../cards/<ActionType>.png`。正文只做粗体/行内代码/链接/图片的轻量转换。
"""

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "docs" / "卡片使用说明.md"
OUT = ROOT / "docs" / "docs" / "cards" / "index.html"

GITHUB_RAW = "https://github.com/moyuzaime/TouchTool/blob/test/"

HEAD = """<!DOCTYPE html>
<html lang="zh-Hans" data-theme="dark">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>卡片说明 | 点击助手文档</title>
<meta name="description" content="点击助手全部动作卡片的使用说明：用途、针脚含义、使用示例与真机渲染图。" />
<link rel="icon" href="/TouchTool/icon.svg" />
<link rel="stylesheet" href="/TouchTool/assets/css/styles.4a572f82.css" />
<style>
  .cards-page { max-width: 960px; margin: 0 auto; padding: 5.5rem 1.25rem 3rem; }
  .cards-page blockquote { color: var(--ifm-color-emphasis-700); }
  .cards-page ul { padding-left: 1.5rem; }
  .cards-page li { margin: .25rem 0; }
  .cards-page code { background: rgba(128,128,128,.18); border-radius: 4px; padding: 0 .3rem; }
  .cards-nav { position: fixed; top: 0; left: 0; right: 0; z-index: 10; display: flex; align-items: center; gap: 1rem; padding: .75rem 1.25rem; background: var(--ifm-navbar-background-color, #1b1b1d); border-bottom: 1px solid rgba(128,128,128,.25); }
  .cards-nav a { color: var(--ifm-link-color, #4dabf7); text-decoration: none; }
  .cards-nav b { font-size: 1.05rem; }
</style>
</head>
<body>
<nav class="cards-nav">
  <a href="/TouchTool/">← 返回首页</a>
  <b>卡片说明</b>
  <a href="/TouchTool/docs/getting-started">快速开始</a>
  <a href="/TouchTool/docs/actions/start">动作参考</a>
  <a href="https://github.com/moyuzaime/TouchTool" target="_blank" rel="noopener noreferrer">GitHub</a>
</nav>
<main class="cards-page">
  <h1>卡片说明</h1>
  <p>全部动作卡片的用途、针脚含义与实际使用示例；每张卡附真机渲染图与源码位置链接。</p>
  <p><em>本页由 <code>tools/docs/gen_cards_html.py</code> 从仓库根目录的卡片使用说明自动生成，勿手改。</em></p>
"""

FOOT = """
</main>
</body>
</html>
"""

CARD_RE = re.compile(r"^###\s+(.+?)（`ActionType\.(\w+)`）\s*$")
IMG_STYLE = 'style="max-width:480px;width:100%;border-radius:8px;border:1px solid rgba(128,128,128,.35);margin:8px 0;"'
QUOTE_STYLE = "border-left:4px solid #6366f1;margin:1rem 0;padding:.25rem 1rem;opacity:.9;"


def inline(text: str, type_by_title: dict) -> str:
    """轻量行内转换：先转义，再处理 图片/链接/行内代码/粗体。"""
    text = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    # 图片
    def img(m):
        alt = m.group(1)
        path = m.group(2)
        if path.endswith(".png"):
            return f'<img src="../../cards/{alt}.png" alt="{alt}" {IMG_STYLE} />'
        return f'<img src="{path}" alt="{alt}" />'
    text = re.sub(r"!\[([^\]]*)\]\(([^)]+)\)", img, text)
    # 链接（相对仓库路径转 GitHub）
    def link(m):
        label = m.group(1)
        target = m.group(2)
        if target.startswith("app/src/"):
            return f'<a href="{GITHUB_RAW}{target}" target="_blank" rel="noopener noreferrer">{label}</a>'
        if target.startswith("#"):
            title = target[1:]
            if title in type_by_title:
                return f'<a href="#card-{type_by_title[title]}">{label}</a>'
            return f'<a href="{target}">{label}</a>'
        if "://" in target:
            return f'<a href="{target}" target="_blank" rel="noopener noreferrer">{label}</a>'
        return f'<a href="{target}">{label}</a>'
    text = re.sub(r"\[([^\]]+)\]\(([^)]+)\)", link, text)
    text = re.sub(r"`([^`]+)`", r"<code>\1</code>", text)
    text = re.sub(r"\*\*([^*]+)\*\*", r"<strong>\1</strong>", text)
    return text


def parse() -> tuple[list[str], list[dict]]:
    """返回（头部 blockquote 行、章节列表）。章节 = {title, quote, cards}，卡 = {title, type, items}。"""
    lines = SRC.read_text(encoding="utf-8").splitlines()
    header_quotes = []
    chapters = []
    current = None
    current_card = None
    i = 0
    while i < len(lines):
        line = lines[i]
        if line.startswith("## "):
            title = line[3:].strip()
            if title == "目录":
                current = None
                current_card = None
                i += 1
                continue
            current = {"title": title, "quote": [], "cards": []}
            current_card = None
            chapters.append(current)
            i += 1
            continue
        if line.startswith("### "):
            match = CARD_RE.match(line)
            if match:
                current_card = {"title": match.group(1).strip(), "type": match.group(2), "items": []}
                if current is not None:
                    current["cards"].append(current_card)
            else:
                current_card = None
            i += 1
            continue
        if line == "---" or not line.strip():
            i += 1
            continue
        if line.startswith("> "):
            quote_line = line[2:].strip()
            if current_card is None and current is None:
                header_quotes.append(quote_line)
            elif current_card is None and current is not None:
                current["quote"].append(quote_line)
            i += 1
            continue
        if line.startswith("- ") and current_card is not None:
            current_card["items"].append(("li", line[2:].strip()))
            i += 1
            continue
        if line.startswith("  - ") and current_card is not None and current_card["items"]:
            current_card["items"].append(("sub", line[4:].strip()))
            i += 1
            continue
        i += 1
    return header_quotes, chapters


def render() -> str:
    header_quotes, chapters = parse()
    type_by_title = {}
    for chapter in chapters:
        for card in chapter["cards"]:
            type_by_title.setdefault(card["title"], card["type"])

    parts = [HEAD]
    parts.append('<h2 style="margin-top:2rem;">目录</h2>\n  <ul>')
    for number, chapter in enumerate(chapters, start=1):
        parts.append(f'<li><a href="#group-{number}">{chapter["title"]}</a></li>')
    parts.append("</ul>")
    parts.append(f'  <blockquote style="{QUOTE_STYLE}">')
    parts.append("<br />".join(inline(line, type_by_title) for line in header_quotes))
    parts.append("</blockquote>")

    for number, chapter in enumerate(chapters, start=1):
        parts.append(f'<h2 id="group-{number}" style="margin-top:2.5rem;">{chapter["title"]}</h2>')
        if chapter["quote"]:
            parts.append(f'<blockquote style="{QUOTE_STYLE}">')
            parts.append("<br />".join(inline(line, type_by_title) for line in chapter["quote"]))
            parts.append("</blockquote>")
        for card in chapter["cards"]:
            parts.append(
                f'<h3 id="card-{card["type"]}" style="margin-top:2rem;">{inline(card["title"], type_by_title)}'
                f'（<code>ActionType.{card["type"]}</code>）</h3>'
            )
            parts.append("<ul>")
            for kind, text in card["items"]:
                if kind == "li":
                    parts.append(f"<li>{inline(text, type_by_title)}</li>")
                else:
                    parts.append(f"<li>{inline(text, type_by_title)}</li>")
            parts.append("</ul>")
    parts.append(FOOT)
    return "\n".join(parts)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="只比对生成结果与现有文件")
    args = parser.parse_args()

    rendered = render()
    if args.check:
        if OUT.exists() and OUT.read_text(encoding="utf-8") == rendered:
            print("cards/index.html 与生成结果一致")
            return 0
        print("cards/index.html 与生成结果不一致，请执行 --generate", file=sys.stderr)
        return 1
    OUT.write_text(rendered, encoding="utf-8", newline="\n")
    print(f"已生成：{OUT.relative_to(ROOT).as_posix()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
