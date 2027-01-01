"""Rebuild the mobile input lexicon from public, versioned data files."""
import argparse
import collections
import hashlib
import json
import os
from pathlib import Path
import re
import tempfile
import unicodedata
import urllib.request

ROOT = Path(__file__).resolve().parent
LATIN = re.compile(r"[a-z]+")
WORD = re.compile(r"[a-z]+(?:'[a-z]+)*")
HAN = re.compile(r"[\u3400-\u9fff]{1,10}")


def inputs(cache, fetch):
    sources = json.loads((ROOT / "sources.json").read_text(encoding="utf-8"))
    for entry in sources:
        name, url = entry["file"], entry["source"]
        if Path(name).name != name or not url.startswith("https://raw.githubusercontent.com/"):
            raise ValueError("Invalid source entry")
        dest = cache / name
        if not dest.is_file():
            if not fetch:
                raise ValueError(f"{name} missing. Use --fetch to download the public inputs.")
            with urllib.request.urlopen(url, timeout=100) as response:
                data = response.read(12 << 20)
        else:
            data = dest.read_bytes()
        if hashlib.sha256(data).hexdigest() != entry["sha256"]:
            raise ValueError(f"Digest mismatch: {name}")
        if not dest.is_file():
            cache.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)


def syllable(text):
    decomp = unicodedata.normalize("NFD", text.lower()).replace("u\u0308", "v")
    return "".join(c for c in decomp if not unicodedata.combining(c))


def source_lines(path):
    for line in path.read_text(encoding="utf-8-sig").splitlines():
        content = line.partition("#")[0].strip()
        if content:
            yield content


def build(cache):
    # Resolve polyphones from whole words first, then the longest matching phrase.
    readings = collections.defaultdict(list)
    for name in ("kMandarin_8105", "kMandarin", "kHanyuPinlu", "kXHC1983"):
        for line in source_lines(cache / f"pinyin-data-{name}.txt"):
            code, values = line.split(": ", 1)
            char = chr(int(code[2:], 16))
            if not HAN.fullmatch(char):
                continue
            for value in values.split(","):
                key = syllable(value)
                if LATIN.fullmatch(key) and key not in readings[char]:
                    readings[char].append(key)
    phrases = collections.defaultdict(list)
    for line in source_lines(cache / "phrase-pinyin-data-pinyin.txt"):
        word, values = line.split(": ", 1)
        keys = [syllable(v) for v in values.split()]
        if HAN.fullmatch(word) and len(word) == len(keys) and all(map(LATIN.fullmatch, keys)):
            phrases[word].append(" ".join(keys))
    result = {}

    def add(key, word, freq):
        pair = key, word
        result[pair] = max(result.get(pair, 0), int(freq))

    for line in source_lines(ROOT / "everyday.tsv"):
        key, word, weight = line.split("\t")
        add(key, word, int(weight))
        if key != "en" and len(word) == len(key.split()):
            phrases[word].insert(0, key)
    # Keep common times together, especially when users shorten each syllable.
    periods = [("早上", "zao shang"), ("上午", "shang wu"), ("中午", "zhong wu"),
               ("下午", "xia wu"), ("晚上", "wan shang"), ("凌晨", "ling chen")]
    hours = zip("一 二 两 三 四 五 六 七 八 九 十 十一 十二".split(),
                ("yi", "er", "liang", "san", "si", "wu", "liu", "qi", "ba", "jiu",
                 "shi", "shi yi", "shi er"))
    for number, phonetic in hours:
        for period, reading in periods:
            key = f"{reading} {phonetic} dian"
            term = period + number + "点"
            add(key, term, 36000)
            add(key + " ban", term + "半", 2400)
    for char, variants in readings.items():
        for key in variants:
            add(key, char, 1)
    for word, variants in phrases.items():
        for key in variants:
            add(key, word, 4)
    for line in (cache / "jieba-dict.txt").read_text(encoding="utf-8").splitlines():
        word, quantity, tag = line.split()
        freq = int(quantity)
        if not HAN.fullmatch(word):
            continue
        if len(word) == 1:
            for index, key in enumerate(readings.get(word, ())):
                add(key, word, freq if index == 0 else max(1, freq // 12))
            continue
        if freq < 4 and (len(word) > 2 or tag in ("nr", "nrfg", "nrt", "ns")):
            continue
        if word in phrases:
            for key in phrases[word]:
                add(key, word, freq)
            continue
        parts = []
        i = 0
        while i < len(word):
            end = min(i + 6, len(word))
            while end > i+1 and word[i:end] not in phrases:
                end -= 1
            if end > i+1:
                parts.append(phrases[word[i:end]][0])
            elif word[i] in readings:
                parts.append(readings[word[i]][0])
            else:
                break
            i = end
        if i == len(word):
            add(" ".join(parts), word, freq)
    for rank, word in enumerate(source_lines(cache / "en-top_english_words_lower_100000.txt"), 1):
        if rank > 65000:
            break
        if word in ("teh", "hel", "hte", "adn", "wrold", "helo", "hellp", "hwo", "thier"):
            continue
        if not WORD.fullmatch(word) or len(word) > 22 or len(word) == 1 and word not in ("a", "i"):
            continue
        add("en", word, max(1, 20000000 // (rank + 5)))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, required=True)
    parser.add_argument("--fetch", action="store_true")
    parser.add_argument("--tsv", type=Path, help="Export the normalized word list for analysis")
    parser.add_argument("--output", type=Path, default=ROOT / "mobile.lex")
    args = parser.parse_args()
    inputs(args.cache, args.fetch)
    rows = build(args.cache)
    with tempfile.TemporaryDirectory() as work:
        source = args.tsv or Path(work) / "words.tsv"
        with source.open("w", encoding="utf-8", newline="\n") as out:
            for (key, word), freq in sorted(rows.items()):
                out.write(f"{key}\t{word}\t{freq}\n")
        langs = collections.Counter("english" if key == "en" and word.isascii()
                                    else "single" if len(word) == 1 else "phrase" for key, word in rows)
        print(len(rows), dict(langs), flush=True)
        if not args.tsv:
            import pack
            with tempfile.NamedTemporaryFile(dir=args.output.parent, delete=False) as target:
                try:
                    print(pack.pack(source, target, args.cache))
                    target.close()
                    os.replace(target.name, args.output)
                    args.output.chmod(0o644)
                finally:
                    Path(target.name).unlink(missing_ok=True)


if __name__ == "__main__":
    main()
