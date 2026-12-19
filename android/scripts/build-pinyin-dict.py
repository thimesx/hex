#!/usr/bin/env python3
"""Builds the offline pinyin dictionary (assets/pinyin/dict.txt) from jieba's word frequencies and
pypinyin's readings. Each line is `pinyin<TAB>text<TAB>frequency`, sorted by pinyin. Characters keep
every reading; words use pypinyin's phrase-aware reading. Simplified Chinese only; tones ignored.

Usage: python build-pinyin-dict.py [output]
Requires: pypinyin, jieba (pip install pypinyin jieba)
"""
import io
import os
import sys

from pypinyin import Style, lazy_pinyin, pinyin
from pypinyin.pinyin_dict import pinyin_dict
import jieba

MIN_WORD_FREQ = 20
MAX_WORD_LEN = 4
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_OUT = os.path.join(ROOT, "app", "src", "main", "assets", "pinyin", "dict.txt")


def is_cjk(ch: str) -> bool:
    return "\u4e00" <= ch <= "\u9fff"


def valid_word(word: str) -> bool:
    return 1 < len(word) <= MAX_WORD_LEN and all(is_cjk(c) for c in word)


def readings(word: str) -> list[str]:
    return [p for p in lazy_pinyin(word, style=Style.NORMAL) if p.isascii() and p.isalpha()]


def main() -> None:
    out_path = sys.argv[1] if len(sys.argv) > 1 else DEFAULT_OUT
    freq: dict[str, int] = {}
    dict_path = os.path.join(jieba.__path__[0], "dict.txt")
    with io.open(dict_path, encoding="utf-8") as f:
        for line in f:
            parts = line.split()
            if len(parts) < 2:
                continue
            word, count = parts[0], int(parts[1])
            if word not in freq or count > freq[word]:
                freq[word] = count

    # pinyin -> {text: freq}; a text appears once per reading it has.
    entries: list[tuple[str, str, int]] = []
    seen: set[tuple[str, str]] = set()

    # Single characters: every reading pypinyin knows, ranked by jieba's count (rare characters rank last).
    chars = set(chr(code) for code in pinyin_dict if 0x4E00 <= code <= 0x9FFF)
    chars.update(w for w in freq if len(w) == 1 and is_cjk(w))
    for ch in sorted(chars):
        count = freq.get(ch, 1)
        for group in pinyin(ch, style=Style.NORMAL, heteronym=True):
            for reading in group:
                if reading.isascii() and reading.isalpha() and (reading, ch) not in seen:
                    seen.add((reading, ch))
                    entries.append((reading, ch, count))

    # Words of two to four characters above the frequency floor, read as phrases where pypinyin knows them.
    words = sorted(((w, c) for w, c in freq.items() if valid_word(w) and c >= MIN_WORD_FREQ),
                   key=lambda item: -item[1])
    for word, count in words:
        key = "".join(readings(word))
        if not key or len(key) > 24 or not key.isascii() or not key.isalpha() or (key, word) in seen:
            continue
        seen.add((key, word))
        entries.append((key, word, count))

    entries.sort(key=lambda item: (item[0], -item[2], item[1]))
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    with io.open(out_path, "w", encoding="utf-8", newline="\n") as out:
        out.write("# hex-pinyin 1\n")
        for key, text, count in entries:
            out.write(f"{key}\t{text}\t{count}\n")
    print(f"wrote {len(entries)} entries ({os.path.getsize(out_path)} bytes) to {out_path}")


if __name__ == "__main__":
    main()
