#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把一份 Markdown 主文档按标题层级切分为独立章节文件，并生成索引。

用法：
    python tools/docs/split_doc.py docs/AutoJs6移植落地方案.md --out docs/plan
    python tools/docs/split_doc.py docs/AutoJs6移植落地方案.md --out docs/plan --check

约定：
- 源文档是唯一事实源；切分产物带自动生成标记，不要手改。
- 切分点默认取二级标题（`## `），章节内保留原层级（`###`、`####`）与编号不变。
- 名为「目录」的章节不单独成文件，改在索引里展示。
- `--check` 只比对不写入：产物缺失、多余或内容不一致时报错并以非零码退出。
"""

import argparse
import io
import os
import re
import sys
import tempfile

GENERATED_NOTE = ('<!-- 自动生成：{source} 的「{title}」章节，请勿手改；'
                  '重新生成见同目录 README -->\n\n')
HEADING = re.compile(r'^(#{1,6})\s+(.*?)\s*$')
TOC_TITLES = {'目录', 'Contents', 'Table of Contents'}


def read_text(path):
    return io.open(path, encoding='utf-8').read()


def split_sections(text, level):
    """按指定层级标题切分；返回 (前言, [(标题, 章节文本)])，章节文本含标题行。"""
    lines = text.split('\n')
    marker = '#' * level + ' '
    heads = [i for i, line in enumerate(lines) if line.startswith(marker) and HEADING.match(line)]
    if not heads:
        raise SystemExit(f'未找到 {level} 级标题（"{marker}"）')

    preamble = '\n'.join(lines[:heads[0]]).rstrip('\n')
    sections = []
    for idx, start in enumerate(heads):
        end = heads[idx + 1] if idx + 1 < len(heads) else len(lines)
        block = '\n'.join(lines[start:end]).rstrip('\n')
        title = HEADING.match(lines[start]).group(2)
        sections.append((title, block))
    return preamble, sections


def strip_numbering(title):
    """去掉标题前面的编号：1. / 3.2 / (一) 之类。"""
    return re.sub(r'^[\d.]+\s*', '', title).strip()


def slug(title):
    """生成稳定的文件名片段：去编号、去括号补充说明、去不安全字符。"""
    base = strip_numbering(title)
    base = re.sub(r'（[^）]*）|\([^)]*\)', '', base)
    base = re.sub(r'[\\/:*?"<>|\s]+', '', base)
    base = re.sub(r'[，,。.;；]+$', '', base)
    return base or 'section'


def subsections(block):
    """章节内的三级标题，用于索引展示。"""
    return [HEADING.match(line).group(2) for line in block.split('\n')
            if line.startswith('### ') and HEADING.match(line)]


def render_index(source, title, preamble, chapters, level, out_dir):
    rel = os.path.basename(source)
    intro = []
    for line in preamble.split('\n')[1:]:
        if line.strip():
            intro.append(line.rstrip())
    lines = [
        f'# {title}',
        '',
    ]
    if intro:
        lines += intro + ['']
    lines += [
        f'> 本目录由 `{rel}` 自动切分生成，源文档是唯一事实源；改内容请改源文档后重新生成：',
        '',
        '```',
        f'python tools/docs/split_doc.py {source} --out {out_dir} --prune',
        '```',
        '',
        f'> 校验产物是否与源文档同步：在上述命令后加 `--check`（去掉 `--prune`）。切分点为 {level} 级标题，'
        '章节内保留原层级与编号。',
        '',
        '> 文中出现的 `§1`–`§8` 是源方案的章节编号，与下表序号一一对应（如 `§5.1` 见第 5 个文件）。',
        '',
        '## 章节',
        '',
        '| # | 章节 | 文件 | 小节 |',
        '|---|---|---|---|',
    ]
    for index, (name, filename, block) in enumerate(chapters, start=1):
        subs = subsections(block)
        sub_text = '、'.join(subs) if subs else '—'
        lines.append(f'| {index} | {name} | [{filename}]({filename}) | {sub_text} |')
    lines.append('')
    return '\n'.join(lines)


def build(source, level, out_dir):
    """返回 {文件名: 内容}，供写入或校验。"""
    text = read_text(source)
    title_match = HEADING.match(text.split('\n')[0]) if text else None
    if not title_match or not title_match.group(1) == '#':
        raise SystemExit('源文档第一行必须是一级标题（"# 标题"）')
    title = title_match.group(2)

    preamble, sections = split_sections(text, level)
    files = {}
    chapters = []
    width = max(2, len(str(len(sections))))
    out_index = 0
    for section_title, block in sections:
        if strip_numbering(section_title) in TOC_TITLES:
            continue
        out_index += 1
        filename = f'{out_index:0{width}d}-{slug(section_title)}.md'
        files[filename] = GENERATED_NOTE.format(source=source, title=strip_numbering(section_title)) + block + '\n'
        chapters.append((section_title, filename, block))

    if not chapters:
        raise SystemExit('没有可切分的章节')

    files['README.md'] = render_index(source, title, preamble, chapters, level, out_dir) + '\n'
    return files, len(preamble.split('\n')) if preamble else 0


def write_files(files, out_dir):
    os.makedirs(out_dir, exist_ok=True)
    for name, content in files.items():
        io.open(os.path.join(out_dir, name), 'w', encoding='utf-8', newline='\n').write(content)


def check_files(files, out_dir):
    problems = []
    existing = set(os.listdir(out_dir)) if os.path.isdir(out_dir) else set()
    for name, content in sorted(files.items()):
        path = os.path.join(out_dir, name)
        if not os.path.exists(path):
            problems.append(f'缺少：{name}')
            continue
        if read_text(path) != content:
            problems.append(f'内容不一致：{name}')
    for name in sorted(existing - set(files)):
        if name.endswith('.md'):
            problems.append(f'多余：{name}')
    return problems


def main(argv):
    parser = argparse.ArgumentParser(description='按标题层级切分 Markdown 主文档并生成索引')
    parser.add_argument('source', help='源 Markdown 路径（唯一事实源）')
    parser.add_argument('--out', required=True, help='切分产物目录')
    parser.add_argument('--level', type=int, default=2, help='切分标题层级，默认 2（"## "）')
    parser.add_argument('--check', action='store_true', help='只校验产物与源文档是否同步')
    parser.add_argument('--prune', action='store_true', help='生成时删除产物目录里多余的 .md（章节改名/删除后的残留）')
    args = parser.parse_args(argv)

    if not os.path.isfile(args.source):
        raise SystemExit(f'源文档不存在：{args.source}')
    files, _ = build(args.source, args.level, args.out)

    if args.check:
        problems = check_files(files, args.out)
        if problems:
            print('切分产物与源文档不一致：')
            for problem in problems:
                print('  - ' + problem)
            print(f'重新生成：python tools/docs/split_doc.py {args.source} --out {args.out}')
            return 1
        print(f'切分产物已同步：{args.out}（{len(files) - 1} 个章节）')
        return 0

    write_files(files, args.out)
    if args.prune:
        for name in sorted(os.listdir(args.out)):
            if name.endswith('.md') and name not in files:
                os.remove(os.path.join(args.out, name))
                print(f'已删除多余产物：{name}')
    print(f'已切分 {len(files) - 1} 个章节到 {args.out}（含 README.md 索引）')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
