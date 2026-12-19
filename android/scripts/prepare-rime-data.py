#!/usr/bin/env python3
"""Assemble the bundled Rime schema (方案 A: 朙月拼音·简化字 luna_pinyin_simp).

Sources (all BSD/Apache/GPL-compatible open data; see credits.txt):
  rime-luna-pinyin  https://github.com/rime/rime-luna-pinyin
  rime-prelude      https://github.com/rime/rime-prelude
  rime-essay        https://github.com/rime/rime-essay
  OpenCC            https://github.com/BYVoid/OpenCC (data/config + data/dictionary)

Usage:
  python scripts/prepare-rime-data.py <luna-pinyin-dir> <prelude-dir> <essay-dir> <opencc-dir>

Writes app/src/main/assets/rime/. The reverse-lookup (`stroke` schema) is dropped because the
keyboard only uses full-pinyin; OpenCC configs and dictionaries go under opencc/ (where Rime's
simplifier looks for them), switched from compiled .ocd2 to the plain-text loader (type: text)
so no host-side OpenCC compiler is needed.
"""
import hashlib
import io
import json
import os
import re
import shutil
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "rime")


def read(path):
    with io.open(path, encoding="utf-8") as f:
        return f.read()


def write(name, text):
    path = os.path.join(OUT, name)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with io.open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


def main(luna, prelude, essay, opencc):
    os.makedirs(OUT, exist_ok=True)
    for name in ("key_bindings.yaml", "punctuation.yaml", "symbols.yaml"):
        shutil.copyfile(os.path.join(prelude, name), os.path.join(OUT, name))

    default = read(os.path.join(prelude, "default.yaml"))
    default = re.sub(r"(?m)^schema_list:\n(?:  - [^\n]*\n)+", "schema_list:\n  - schema: luna_pinyin_simp\n", default)
    write("default.yaml", default)

    schema = read(os.path.join(luna, "luna_pinyin.schema.yaml"))
    schema = re.sub(r"(?m)^  dependencies:\n    - stroke\n", "", schema)
    schema = re.sub(r"(?m)^    - reverse_lookup_translator\n", "", schema)
    schema = re.sub(r"(?m)^reverse_lookup:\n(?:  [^\n]*\n)+", "", schema)
    schema = re.sub(r"(?m)^    reverse_lookup: .*\n", "", schema)
    write("luna_pinyin.schema.yaml", schema)
    write("luna_pinyin_simp.schema.yaml", read(os.path.join(luna, "luna_pinyin_simp.schema.yaml")))
    shutil.copyfile(os.path.join(luna, "pinyin.yaml"), os.path.join(OUT, "pinyin.yaml"))
    shutil.copyfile(os.path.join(luna, "luna_pinyin.dict.yaml"), os.path.join(OUT, "luna_pinyin.dict.yaml"))
    shutil.copyfile(os.path.join(essay, "essay.txt"), os.path.join(OUT, "essay.txt"))

    dicts = set()
    for name in ("t2s.json", "t2hk.json", "t2tw.json"):
        config = json.loads(read(os.path.join(opencc, "data", "config", name)))
        def convert(node):
            if isinstance(node, dict):
                if node.get("type") == "ocd2":
                    node["type"] = "text"
                    node["file"] = node["file"].rsplit(".", 1)[0] + ".txt"
                for value in node.values():
                    convert(value)
            elif isinstance(node, list):
                for x in node:
                    convert(x)
        convert(config)
        for m in re.finditer(r'"file": "([^"]+\.txt)"', json.dumps(config)):
            dicts.add(m.group(1))
        write(os.path.join("opencc", name), json.dumps(config, ensure_ascii=False, indent=2) + "\n")
    for name in sorted(dicts):
        shutil.copyfile(os.path.join(opencc, "data", "dictionary", name), os.path.join(OUT, "opencc", name))

    files = []
    for base, _, names in os.walk(OUT):
        for name in names:
            rel = os.path.relpath(os.path.join(base, name), OUT).replace(os.sep, "/")
            if rel != "SHA256SUMS":
                files.append(rel)
    lines = []
    total = 0
    for name in sorted(files):
        path = os.path.join(OUT, name)
        size = os.path.getsize(path)
        total += size
        with open(path, "rb") as f:
            lines.append(f"{hashlib.sha256(f.read()).hexdigest()}  {name}")
        print(f"{name}\t{size}")
    write("SHA256SUMS", "\n".join(lines) + "\n")
    print(f"total {total} bytes in {OUT}")


if __name__ == "__main__":
    if len(sys.argv) != 5:
        sys.exit(__doc__)
    main(*sys.argv[1:])
