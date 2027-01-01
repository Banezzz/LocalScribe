"""Build or extract the independently licensed stroke template section of mobile.lex."""

import argparse
import json
import math
from pathlib import Path
import struct
import sys

STROKES = 40
SAMPLES = 6
NOTICE = b"""LocalScribe stroke templates, modified 2027-01-01.
Make Me a Hanzi graphics.txt (Arphic PL KaitiM GB and Arphic PL UKai).
Selected Han characters, inverted y, normalized and resampled ordered
stroke medians, quantized coordinates, grouped by stroke count.
This whole section is freely available under the Arphic Public License.
See the following unmodified ARPHICPL.TXT.

"""


def resample(points):
    lengths = [0.]
    for (x, y), (u, v) in zip(points, points[1:]):
        lengths.append(lengths[-1] + math.sqrt((u - x) ** 2 + (v - y) ** 2))
    if not lengths[-1]:
        return [points[0]] * SAMPLES
    samples = [points[0]]
    i = 1
    for step in range(1, SAMPLES - 1):
        distance = lengths[-1] * step / (SAMPLES - 1)
        while lengths[i] < distance:
            i += 1
        fraction = (distance - lengths[i - 1]) / (lengths[i] - lengths[i - 1])
        samples.append(tuple(a + (b - a) * fraction for a, b in zip(points[i - 1], points[i])))
    return samples + [points[-1]]


def template(strokes):
    # Normalize at character level to retain relative size and position.
    # Blend a square and tight box to tolerate aspect changes without
    # stretching almost-horizontal or almost-vertical strokes to a diagonal.
    xs, ys = zip(*(p for stroke in strokes for p in stroke))
    cx, cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
    width, height = max(xs) - min(xs), max(ys) - min(ys)
    side = max(width, height, 1)
    sx = 15 / (.5 * width + .5 * side)
    sy = 15 / (.5 * height + .5 * side)
    return bytes((round(7.5 + (x - cx) * sx) << 4) | round(7.5 + (cy - y) * sy)
                 for stroke in strokes for x, y in resample(stroke))


def pack(path):
    groups = [[] for _ in range(STROKES)]
    with path.open(encoding="utf-8") as source:
        for line in source:
            data = json.loads(line)
            char, strokes = data["character"], data["medians"]
            if not "\u3400" <= char <= "\u9fff":
                continue
            if not 1 <= len(strokes) <= STROKES or not all(strokes) or len(char) != 1:
                raise ValueError(f"Invalid character or strokes for {char}")
            groups[len(strokes) - 1].append(char.encode() + template(strokes))
    if max(map(len, groups)) > 2048:
        raise ValueError("Stroke group exceeds runtime scan limit")
    print("Handwriting templates:", sum(map(len, groups)), file=sys.stderr)
    result = bytearray(NOTICE)
    result.extend((Path(__file__).resolve().parents[1] / "licenses/ARPHICPL.TXT").read_bytes())
    offsets = [len(result)]
    for group in groups:
        result.extend(b"".join(sorted(group)))
        offsets.append(len(result))
    return result + struct.pack("<41I", *offsets)


def extract(path):
    data = path.read_bytes()
    if data[:4] != b"LSK2" or len(data) != struct.unpack_from("<I", data, 4)[0]:
        raise ValueError("Expected an LSK2 file")
    start = struct.unpack_from("<I", data, len(data) - 4)[0]
    if not data.startswith(NOTICE, start):
        raise ValueError("Missing stroke section")
    return data[start:-8]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    source.add_argument("--graphics", type=Path)
    source.add_argument("--extract", type=Path)
    args = parser.parse_args()
    sys.stdout.buffer.write(pack(args.graphics) if args.graphics else extract(args.extract))
