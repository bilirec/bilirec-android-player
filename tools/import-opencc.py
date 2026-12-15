"""Regenerate the small offline s2hk tables from OpenCC ver.1.1.9.

Pass a directory containing the unmodified STCharacters.txt, STPhrases.txt,
HKVariants.txt and LICENSE from https://github.com/BYVoid/OpenCC/tree/ver.1.1.9.
"""
import json
import sys
from pathlib import Path

source = Path(sys.argv[1])
assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"


def first_values(name):
    rows = {}
    for line in (source / (name + ".txt")).read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#"):
            key, values = line.split("\t")
            rows[key] = values.split()[0]
    return rows


characters = first_values("STCharacters")
phrases = first_values("STPhrases")
hong_kong = first_values("HKVariants")


def hk(text):
    return "".join(hong_kong.get(char, char) for char in text)


# The HK stage in this release consists solely of single-character mappings.
# Precompose it with the first stage to avoid scanning every message twice.
assert all(len(key) == 1 for key in hong_kong)
chars = {char: hk(characters.get(char, char)) for char in characters.keys() | hong_kong.keys()}
phrases = {key: hk(value) for key, value in phrases.items()}
char_rows = "\n".join(f"{key}\t{value}" for key, value in sorted(chars.items()) if key != value)
phrase_rows = []
for key, value in sorted(phrases.items()):
    # Retain even default-result phrases to preserve maximum matching.
    default = "".join(chars.get(char, char) for char in key)
    phrase_rows.append(key if default == value else key + "\t" + value)

def is_japanese_character(char):
    for encoding in ("cp932", "shift_jis_2004"):
        try:
            char.encode(encoding)
            return True
        except UnicodeEncodeError:
            pass
    return False


# Distinguish Chinese runs next to kana without changing ordinary Japanese
# names and sentences that share characters such as 国, 台 and 里.
chinese_markers = "".join(sorted(char for char, value in characters.items()
                                if char != value and not is_japanese_character(char)))
packed = json.dumps([char_rows, "\n".join(phrase_rows), chinese_markers], ensure_ascii=False, separators=(",", ":"))
header = "// Derived from OpenCC ver.1.1.9 s2hk dictionaries; see opencc-LICENSE.txt and tools/import-opencc.py.\n"
(assets / "traditional-data.js").write_text(header + "window.ReplayTraditionalData=" + packed + ";\n", encoding="utf-8", newline="\n")
(assets / "opencc-LICENSE.txt").write_bytes((source / "LICENSE").read_bytes())
