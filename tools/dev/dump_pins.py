# -*- coding: utf-8 -*-
"""一次性辅助脚本：紧凑打印动作卡的针脚声明与 addPins 调用，供撰写卡片使用说明时核对。"""
import io
import re
import sys

BASE = 'app/src/main/java/top/bogey/touch_tool/bean/action'


def dump(rel):
    text = io.open(f'{BASE}/{rel}.java', encoding='utf-8').read()
    print(f'==== {rel}')
    for line in text.split('\n'):
        s = line.strip()
        if s.startswith('private final transient Pin ') or s.startswith('public final transient Pin '):
            print('  ' + re.sub(r'\s+', ' ', s))
        elif re.search(r'\baddPins?\(', s):
            print('  >> ' + re.sub(r'\s+', ' ', s))


for arg in sys.argv[1:]:
    dump(arg)
