# -*- coding: utf-8 -*-
"""生成「两个字母都按错」的语料，用来量化纠错预算能覆盖几次误按。

首个字母 + 末个字母各换成键盘邻键（邻键表与 rime-corrector-whale.cc 一致），
期望词保持不变。跑 query_console 后统计期望词是否还在前 N 条。

用法： python gen-double-typo.py [输出文件]
"""
import io
import os
import sys

KEYBOARD = {
    "q": "wa", "w": "qeas", "e": "wrsd", "r": "etdf", "t": "ryfg",
    "y": "tugh", "u": "yihj", "i": "uojk", "o": "ipkl", "p": "ol",
    "a": "sqwzx", "s": "adwezx", "d": "sferxc", "f": "dgrtcv",
    "g": "fhtyvb", "h": "gjyubn", "j": "hkuinm", "k": "jliom",
    "l": "kop", "z": "xas", "x": "zcsd", "c": "xdfv", "v": "cfgb",
    "b": "vghn", "n": "bhjm", "m": "njk",
}


def neighbor(ch, key, offset):
    """取 ch 的邻键里第一个不在 key 中的（offset 换一个，保证两处不同）。"""
    cands = [c for c in KEYBOARD.get(ch, "") if c not in key]
    if not cands:
        return None
    return cands[offset % len(cands)]


def double_typo(key):
    if len(key) < 3 or not key.isalpha():
        return None
    head = neighbor(key[0], key, 0)
    tail = neighbor(key[-1], key, 1 if len(KEYBOARD.get(key[-1], "")) > 1 else 0)
    if not head or not tail:
        return None
    # 两处都改：首字母换邻键 + 末字母换邻键
    return head + key[1:-1] + tail


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(here, "in-double-typo.txt")

    lines = []
    with io.open(os.path.join(here, "eval-corpus-pinyin.tsv"),
                 encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 5:
                continue
            typo = double_typo(parts[0])
            if typo and typo != parts[0]:
                lines.append((typo, parts[4]))

    with io.open(out, "w", encoding="utf-8", newline="\n") as f:
        f.write("#schema pinyin\n")
        f.write("\n".join(t for t, _ in lines))
        f.write("\n")
    with io.open(out + ".expect", "w", encoding="utf-8", newline="\n") as f:
        for typo, expect in lines:
            f.write("%s\t%s\n" % (typo, expect))
    print("wrote %s (%d cases)" % (out, len(lines)))


if __name__ == "__main__":
    main()
