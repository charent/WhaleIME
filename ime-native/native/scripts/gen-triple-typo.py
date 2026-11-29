# -*- coding: utf-8 -*-
"""生成「三个字母都按错」的语料，用来量化 kCorrectionTolerance 的收益边界。

对每个输入的第 1/3/5 个字母各换成键盘邻键（尽量落在同一个音节里），期望词不变。
用法： python gen-triple-typo.py [输出文件]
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


def triple_typo(key):
    if len(key) < 5 or not key.isalpha():
        return None
    chars = list(key)
    for pos in (0, 2, 4):
        cands = [c for c in KEYBOARD.get(chars[pos], "") if c not in key]
        if not cands:
            return None
        chars[pos] = cands[0]
    return "".join(chars)


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(here, "in-triple-typo.txt")

    lines = []
    with io.open(os.path.join(here, "eval-corpus-pinyin.tsv"),
                 encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 5:
                continue
            typo = triple_typo(parts[0])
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
