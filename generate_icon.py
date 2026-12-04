#!/usr/bin/env python3
"""Generate Area Rewind's mod menu icon: a grass block inside an arrow turning back on itself.

The block is the land; the arrow running the wrong way round it, anticlockwise, is the land
being set back, to how it generated or to how a backup had it. Drawn on the same 32 pixel grid as
the block's own pixels, four to one, so the arrow is as blocky as the game.

Pure stdlib PNG reader and writer (zlib + struct) so it runs without Pillow, the same script
generated art approach as the rest of the suite. Deterministic: re-running produces identical
bytes. Source pixels are read straight out of the vanilla Minecraft jar and scaled nearest
neighbour, never smoothed.

Usage: python3 generate_icon.py [path/to/minecraft.jar]
"""


import glob
import os
import struct
import sys
import zipfile
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))

CLEAR = (0, 0, 0, 0)
_JAR = None


def minecraft_version():
    """The version this mod targets, so the icon is cut from the same jar the
    mod is built against rather than whatever happens to be cached."""
    path = os.path.join(HERE, "gradle.properties")
    if not os.path.exists(path):
        return None
    for line in open(path):
        key, sep, value = line.partition("=")
        if sep and key.strip() == "minecraft_version":
            return value.strip()
    return None


def find_jar():
    """Loom caches the remapped Minecraft jars after a build; that is where the
    vanilla art comes from. Override with an argument or $MINECRAFT_JAR."""
    global _JAR
    if _JAR:
        return _JAR
    if len(sys.argv) > 1:
        _JAR = sys.argv[1]
        return _JAR
    if os.environ.get("MINECRAFT_JAR"):
        _JAR = os.environ["MINECRAFT_JAR"]
        return _JAR
    cache = os.path.expanduser("~/.gradle/caches/fabric-loom")
    names = ("minecraft-merged.jar", "minecraft-client.jar")
    found = []
    version = minecraft_version()
    if version:
        for name in names:
            found += glob.glob(os.path.join(cache, version, name))
    if not found:
        for name in names:
            found += glob.glob(os.path.join(cache, "*", name))
    if not found:
        sys.exit("no cached Minecraft jar found: build the mod once, "
                 "or pass a jar path as the first argument")
    _JAR = max(found, key=os.path.getmtime)
    return _JAR


def vanilla(name):
    """Read assets/minecraft/textures/<name> out of the vanilla jar."""
    with zipfile.ZipFile(find_jar()) as jar:
        return decode_png(jar.read("assets/minecraft/textures/" + name))


def decode_png(data):
    """Minimal PNG reader: no interlacing, every colour type and bit depth
    vanilla actually ships. Returns rows of RGBA tuples."""
    pos = 8
    idat = b""
    width = height = depth = ctype = None
    palette = trns = None
    while pos < len(data):
        (length,) = struct.unpack(">I", data[pos:pos + 4])
        tag = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if tag == b"IHDR":
            width, height, depth, ctype, _, _, interlace = struct.unpack(">IIBBBBB", body)
            assert interlace == 0, "interlaced PNG not supported"
        elif tag == b"PLTE":
            palette = body
        elif tag == b"tRNS":
            trns = body
        elif tag == b"IDAT":
            idat += body
        elif tag == b"IEND":
            break

    channels = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}[ctype]
    stride = (width * channels * depth + 7) // 8
    step = max(1, (channels * depth) // 8)
    raw = zlib.decompress(idat)
    out = bytearray(stride * height)
    prev = bytearray(stride)
    p = 0
    for y in range(height):
        filt = raw[p]
        p += 1
        line = bytearray(raw[p:p + stride])
        p += stride
        if filt == 1:
            for i in range(step, stride):
                line[i] = (line[i] + line[i - step]) & 0xFF
        elif filt == 2:
            for i in range(stride):
                line[i] = (line[i] + prev[i]) & 0xFF
        elif filt == 3:
            for i in range(stride):
                a = line[i - step] if i >= step else 0
                line[i] = (line[i] + ((a + prev[i]) >> 1)) & 0xFF
        elif filt == 4:
            for i in range(stride):
                a = line[i - step] if i >= step else 0
                b = prev[i]
                c = prev[i - step] if i >= step else 0
                pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                line[i] = (line[i] + pr) & 0xFF
        out[y * stride:(y + 1) * stride] = line
        prev = line

    pixels = []
    if depth < 8:
        per = 8 // depth
        mask = (1 << depth) - 1
        for y in range(height):
            base = y * stride
            row = []
            for x in range(width):
                i = x * channels
                value = (out[base + i // per] >> (8 - depth * (i % per + 1))) & mask
                if ctype == 3:
                    r, g, b = palette[value * 3:value * 3 + 3]
                    a = trns[value] if trns and value < len(trns) else 255
                    row.append((r, g, b, a))
                else:
                    v = value * 255 // mask
                    key = trns and (trns[0] << 8 | trns[1]) == value
                    row.append((v, v, v, 0 if key else 255))
            pixels.append(row)
        return pixels

    for y in range(height):
        base = y * stride
        row = []
        for x in range(width):
            i = base + x * channels
            if ctype == 6:
                row.append(tuple(out[i:i + 4]))
            elif ctype == 2:
                rgb = bytes(out[i:i + 3])
                key = trns and bytes(trns[1::2]) == rgb
                row.append((out[i], out[i + 1], out[i + 2], 0 if key else 255))
            elif ctype == 4:
                row.append((out[i], out[i], out[i], out[i + 1]))
            elif ctype == 0:
                # A grey image's tRNS names one grey level that is clear: iron_ingot.png uses it.
                key = trns and trns[1] == out[i]
                row.append((out[i], out[i], out[i], 0 if key else 255))
            else:
                r, g, b = palette[out[i] * 3:out[i] * 3 + 3]
                a = trns[out[i]] if trns and out[i] < len(trns) else 255
                row.append((r, g, b, a))
        pixels.append(row)
    return pixels


def write_png(path, pixels):
    """pixels: rows of RGBA tuples."""
    height = len(pixels)
    width = len(pixels[0])
    raw = b"".join(b"\x00" + b"".join(bytes(px) for px in row) for row in pixels)

    def chunk(tag, body):
        c = tag + body
        return struct.pack(">I", len(body)) + c + struct.pack(">I", zlib.crc32(c))

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr)
           + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(png)
    print("wrote %s (%dx%d)" % (path, width, height))


def scale(pixels, n):
    """Nearest neighbour only: these are pixel textures, never smooth them."""
    return [[px for px in row for _ in range(n)] for row in pixels for _ in range(n)]

def shade(px, factor):
    return (min(255, int(px[0] * factor)), min(255, int(px[1] * factor)),
            min(255, int(px[2] * factor)), px[3])



def here(path):
    """A texture this mod ships, read from the repo rather than the jar."""
    with open(os.path.join(HERE, path), "rb") as f:
        return decode_png(f.read())


def paste(canvas, sprite, left, top):
    """Lay sprite over canvas, skipping its clear pixels and anything off the edge."""
    for y, row in enumerate(sprite):
        for x, px in enumerate(row):
            if px[3] > 0 and 0 <= top + y < len(canvas) and 0 <= left + x < len(canvas[0]):
                canvas[top + y][left + x] = px


def tint(pixels, colour):
    """Biome tint, the way the game applies it: multiply the grey texture by the colour."""
    return [[(px[0] * colour[0] // 255, px[1] * colour[1] // 255, px[2] * colour[2] // 255, px[3])
             for px in row] for row in pixels]


def fill(colour, width, height):
    return [[colour] * width for _ in range(height)]


import math

OUT = os.path.join(HERE, "src/main/resources/assets/area-rewind-justfatlard/icon.png")

GROUND = (0x22, 0x25, 0x2B, 255)
GRASS_TINT = (0x91, 0xBD, 0x59)
ARROW = (0xF2, 0xF2, 0xF2, 255)
OUTLINE = (0x0E, 0x10, 0x13, 255)

CENTRE = 16
INNER, OUTER = 11.3, 13.9
# The arc runs anticlockwise, in degrees from three o'clock, from START round to END, leaving a gap
# at the top left, and the head at END points on into the gap.
START, END = 165, 460
HEAD_WIDTH, HEAD_LENGTH = 3.9, 5

def grass_side():
    """The grass block's side: dirt, with the biome tinted overlay of grass hanging over its top."""
    side = vanilla("block/grass_block_side.png")
    paste(side, tint(vanilla("block/grass_block_side_overlay.png"), GRASS_TINT), 0, 0)
    return side


def on_arrow(x, y):
    """Whether a pixel of the 32 grid is in the arrow: a thick ring with a gap, and at the end of
    the ring a triangle pointing on round it anticlockwise."""
    dx, dy = x + 0.5 - CENTRE, CENTRE - (y + 0.5)
    r = math.hypot(dx, dy)
    a = math.degrees(math.atan2(dy, dx)) % 360
    if a < START:
        a += 360
    if INNER <= r <= OUTER and START <= a <= END:
        return True
    end = math.radians(END)
    mid = (INNER + OUTER) / 2
    tx, ty = -math.sin(end), math.cos(end)        # on round, anticlockwise
    nx, ny = math.cos(end), math.sin(end)         # out from the centre
    along = (dx - nx * mid) * tx + (dy - ny * mid) * ty
    across = (dx - nx * mid) * nx + (dy - ny * mid) * ny
    return 0 <= along <= HEAD_LENGTH and abs(across) <= HEAD_WIDTH * (1 - along / HEAD_LENGTH)


def build_icon():
    canvas = fill(GROUND, 32, 32)
    for x, y in ((0, 0), (31, 0), (0, 31), (31, 31)):
        canvas[y][x] = CLEAR
    paste(canvas, grass_side(), 8, 8)
    arrow = [[on_arrow(x, y) for x in range(32)] for y in range(32)]
    for y in range(32):
        for x in range(32):
            if not arrow[y][x] and any(0 <= y + dy < 32 and 0 <= x + dx < 32 and arrow[y + dy][x + dx]
                                       for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))):
                canvas[y][x] = OUTLINE
    for y in range(32):
        for x in range(32):
            if arrow[y][x]:
                canvas[y][x] = ARROW
    return scale(canvas, 4)


if __name__ == "__main__":
    icon = build_icon()
    assert len(icon) == 128 and len(icon[0]) == 128, "mod menu icons are 128x128"
    write_png(OUT, icon)
