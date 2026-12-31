"""Pack UTF-8 TSV (reading, word, frequency) into an immutable LSK1 lexicon."""

import argparse
import os
from pathlib import Path
import re
import struct
import tempfile

BLOCK = 32
U32 = struct.Struct("<I")
PAIR = struct.Struct("<II")
ROW = struct.Struct("<III")
PHONE = bytes.maketrans(b"abcdefghijklmnopqrstuvwxyz", b"22233344455566677778889999")
ENGLISH = re.compile(r"[A-Za-z]+(?:'[A-Za-z]+)*")
READING = re.compile(r"[a-z]+(?: [a-z]+)*")


def entries(source):
    counts = {}
    with open(source, encoding="utf-8-sig") as src:
        for i, line in enumerate(src, 1):
            if not line.strip():
                continue
            try:
                reading, word, freq = line.rstrip("\r\n").split("\t")
                freq = int(freq)
                english = reading == "en" and word.isascii()
                if not 1 <= freq <= 100_000_000 or not word.strip() or "\0" in word:
                    raise ValueError
                if english and not ENGLISH.fullmatch(word):
                    raise ValueError
                if not english and not READING.fullmatch(reading):
                    raise ValueError
                word, reading = word.encode(), reading.encode()
                if max(len(word), len(reading)) > 256:
                    raise ValueError
            except ValueError as exc:
                raise ValueError(f"{source}:{i}: invalid word, reading, or frequency") from exc
            key = word, b"" if english else reading
            if counts.get(key, 0) < freq:
                counts[key] = freq
    if not counts or len(counts) >= 1 << 24:
        raise ValueError("expected 1 to 16777215 distinct entries")
    # Row IDs double as frequency ranks. Break ties deterministically.
    return sorted(((freq, word, reading) for (word, reading), freq in counts.items()),
                  key=lambda row: (-row[0], row[1], row[2]))


def letters(reading):
    parts = reading.split()
    yield b"".join(parts), 0
    # Bit i abbreviates syllable i. 255 denotes all initials, including
    # longer phrases. Longer mixed input is composed by the runtime decoder.
    if len(parts) <= 4:
        variable = [i for i, p in enumerate(parts) if len(p) > 1]
        for bits in range(1, 1 << len(variable)):
            mask = sum(1 << i for j, i in enumerate(variable) if bits & (1 << j))
            yield b"".join(p[:1] if mask & (1 << i) else p for i, p in enumerate(parts)), mask
    elif any(len(p) > 1 for p in parts):
        yield bytes(p[0] for p in parts), 255


def keys(rows, index):
    for rank, (_, word, reading) in enumerate(rows):
        if not reading:
            if index == 2:
                yield word.lower(), rank
        elif index == 0:
            for key, mask in letters(reading):
                if len(key) <= 64:
                    yield key, rank | (mask << 24)
        elif index == 1:
            key = reading.replace(b" ", b"")
            if len(key) <= 64:
                yield key.translate(PHONE), rank
        elif index == 3:
            yield word, rank


def pack(source, output):
    rows = entries(source)
    pool = bytearray(b"\0")

    def add(data):
        offset = len(pool)
        pool.extend(data)
        pool.append(0)
        return offset

    # 16-byte preamble, four 16-byte descriptors, rows, indexes and pool.
    output.write(bytes(80))
    for freq, word, reading in rows:
        output.write(ROW.pack(add(word), add(reading), freq))
    descriptors = []
    for index in range(4):
        start = output.tell()
        ids = list(keys(rows, index))
        ids.sort(key=lambda it: (it[0], it[1] & 0xFFFFFF))
        blocks = bytearray()
        previous = None
        best = 1 << 24
        for n, (key, item) in enumerate(ids, 1):
            if previous != key:
                offset = add(key)
                previous = key
            output.write(PAIR.pack(offset, item))
            best = min(best, item & 0xFFFFFF)
            if n % BLOCK == 0 or n == len(ids):
                blocks.extend(U32.pack(best))
                best = 1 << 24
        descriptors.extend((start, len(ids), output.tell(), BLOCK))
        output.write(blocks)
        del ids
    pool_start = output.tell()
    output.write(pool)
    size = output.tell()
    output.seek(0)
    output.write(struct.pack("<4s19I", b"LSK1", size, len(rows), pool_start, *descriptors))
    return len(rows), size


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    if args.source.resolve() == args.output.resolve():
        parser.error("input and output must be different files")
    # Never truncate a lexicon that may already be memory-mapped.
    with tempfile.NamedTemporaryFile(dir=args.output.parent, delete=False) as target:
        try:
            count, size = pack(args.source, target)
            target.close()
            os.replace(target.name, args.output)
        finally:
            Path(target.name).unlink(missing_ok=True)
    print(f"{count} entries, {size} bytes")


if __name__ == "__main__":
    main()
