#!/usr/bin/env python3
"""Generate Area Rewind's mod menu icon: land seen from above, a square of chunks in it set back.

Outside the square the land is lived in: paths, a field, a house roof. Inside it is fresh grass and
a pond, the land as it generates again, edged in the dust particles /area show draws. Sixteen
pixels to a chunk, eight chunks across. Pure stdlib PNG writing; re-running gives the same bytes.

Usage: python3 generate_icon.py
"""

import os
import random
import struct
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "src/main/resources/assets/area-rewind-justfatlard/icon.png")
SIZE = 128

GRASS = [(94, 157, 52), (86, 146, 47), (104, 168, 60)]
FRESH = [(112, 182, 66), (120, 190, 72), (106, 176, 62)]
PATH = [(150, 125, 80), (140, 116, 74)]
FIELD = [(181, 160, 64), (110, 90, 50)]
ROOF = [(140, 60, 45), (120, 50, 38)]
WATER = [(52, 92, 190), (60, 100, 200)]
EDGE = (255, 64, 64)
CORNER = (255, 208, 64)


def main():
	rng = random.Random(7)
	px = [[rng.choice(GRASS) for _ in range(SIZE)] for _ in range(SIZE)]
	# A path across, a field and a house: the lived-in land
	for x in range(SIZE):
		for y in (60, 61, 62, 63):
			px[y][x] = rng.choice(PATH)
	for y in range(8, 40):
		for x in range(76, 120):
			px[y][x] = FIELD[0] if (x // 2) % 2 == 0 else FIELD[1]
	for y in range(84, 108):
		for x in range(84, 112):
			px[y][x] = ROOF[(y - 84) // 3 % 2]
	# The set-back square: chunks 1..4 by 1..4 grown fresh, with a pond
	x0, y0, x1, y1 = 16, 16, 80, 80
	for y in range(y0, y1):
		for x in range(x0, x1):
			px[y][x] = rng.choice(FRESH)
	for y in range(36, 56):
		for x in range(30, 58):
			if ((x - 44) / 14) ** 2 + ((y - 46) / 10) ** 2 <= 1:
				px[y][x] = rng.choice(WATER)
	# The outline, dotted every other pixel, two wide, with gold corners
	for t in range(x0, x1 + 1):
		if (t // 2) % 2 == 0:
			for w in (0, 1):
				for y in (y0 - 1 + w, y1 - 1 + w):
					px[y][t] = EDGE
				for x in (x0 - 1 + w, x1 - 1 + w):
					px[t][x] = EDGE
	for cx in (x0 - 2, x1 - 2):
		for cy in (y0 - 2, y1 - 2):
			for dy in range(4):
				for dx in range(4):
					px[cy + dy][cx + dx] = CORNER
	write(px)


def write(px):
	raw = b"".join(b"\x00" + bytes(c for p in row for c in (*p, 255)) for row in px)

	def chunk(kind, data):
		return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))

	png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", SIZE, SIZE, 8, 6, 0, 0, 0))
	png += chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
	os.makedirs(os.path.dirname(OUT), exist_ok=True)
	with open(OUT, "wb") as f:
		f.write(png)


if __name__ == "__main__":
	main()
