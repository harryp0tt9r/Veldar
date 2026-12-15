#!/usr/bin/env python3
"""Draws the pixel-art HUD sprites of step 0.2.5 into src/main/resources/assets/veldar/textures/gui/sprites/.

Standard library only (zlib + struct write the PNGs). Run from the repo root:

    python3 tools/gen_hud_sprites.py

What it writes (the palette is docs/dev/MANA_CORE.md, "HUD: drop gauge"):
  mana/drop_frame.png  18x26  outline, inner rim, empty interior of the flask
  mana/drop_mask.png   14x22  the interior shape, opaque where there is glass (the client builds its area table from it)
  mana/drop_shine.png  18x26  a faint sheen over the glass, drawn last
  sign/<name>.png      16x16  the signs of the row (2-3 colours); the outer pixel border stays free for the ring of time

The shapes are defined here and nowhere else; the committed PNGs are the product.
"""
import os
import struct
import zlib

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "src", "main", "resources", "assets", "veldar", "textures", "gui", "sprites")

OUTLINE = (0x18, 0x20, 0x2C)
GLASS_RIM = (0x74, 0x99, 0xA0)
EMPTY = (0x24, 0x32, 0x47)
RIM = (0xA8, 0x8C, 0x6A)
CREAM = (0xFF, 0xF1, 0xD6)

# Half... full widths of the interior rows, top to bottom (22 rows, all even so the shape is symmetric on 14 columns)
WIDTHS = [4, 4, 4, 4, 4, 4, 6, 8, 10, 10, 12, 14, 14, 14, 14, 14, 14, 14, 12, 12, 10, 6]
INTERIOR_W = 14
INTERIOR_H = 22
FRAME_W = 18
FRAME_H = 26


def png(path, width, height, pixels):
    """pixels: rows of (r, g, b, a) tuples."""
    raw = b"".join(b"\x00" + b"".join(struct.pack("BBBB", *p) for p in row) for row in pixels)

    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    out = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
    out += chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b"")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(out)


def blank(w, h):
    return [[(0, 0, 0, 0)] * w for _ in range(h)]


def interior():
    """The interior mask as a set of (x, y) in the 14x22 box."""
    cells = set()
    for y, w in enumerate(WIDTHS):
        left = (INTERIOR_W - w) // 2
        for x in range(left, left + w):
            cells.add((x, y))
    return cells


def grow(cells):
    out = set()
    for (x, y) in cells:
        for dx in (-1, 0, 1):
            for dy in (-1, 0, 1):
                out.add((x + dx, y + dy))
    return out


def frame():
    inner = {(x + 2, y + 2) for (x, y) in interior()}
    rim = grow(inner) - inner
    outline = grow(inner | rim) - inner - rim
    px = blank(FRAME_W, FRAME_H)
    for x, y in inner:
        px[y][x] = EMPTY + (239,)
    for x, y in rim:
        color = GLASS_RIM
        if x < FRAME_W // 2 and y < 16:
            color = (0xBA, 0xDF, 0xDB)
        elif y > 22 or x >= FRAME_W // 2:
            color = (0x59, 0x73, 0x85)
        px[y][x] = color + (255,)
    for x, y in outline:
        px[y][x] = OUTLINE + (255,)
    for x in range(5, 13):
        px[0][x] = OUTLINE + (255,)
        px[1][x] = ((0xC0, 0x98, 0x68) if x < 9 else (0x95, 0x6C, 0x4F)) + (255,)
        if (x, 2) not in inner:
            px[2][x] = (0x78, 0x54, 0x45, 255)
    return px


def mask():
    px = blank(INTERIOR_W, INTERIOR_H)
    for (x, y) in interior():
        px[y][x] = (255, 255, 255, 255)
    return px


def shine():
    px = blank(FRAME_W, FRAME_H)
    glass = {(x + 2, y + 2) for (x, y) in interior()}
    # Reflected light on the shoulder and lower bevel, within the glass.
    for x, y, alpha in [(7, 5, 72), (6, 10, 123), (5, 11, 150), (4, 12, 150), (4, 13, 118),
                         (4, 14, 94), (4, 15, 72), (4, 16, 54), (12, 20, 64), (12, 21, 94), (11, 22, 118)]:
        if (x, y) in glass:
            px[y][x] = (0xD7, 0xF5, 0xF0, alpha)
    return px


# ----- the signs: auto-outlined shapes in 2-3 colours

SIGN_OUTLINE = (0x2B, 0x1B, 0x10)


def sign_from(rows, palette):
    """rows: 16 strings of 16 chars; '.' is clear, any other char is a key into palette. Gets a 1 px outline."""
    assert len(rows) == 16 and all(len(r) == 16 for r in rows), "sign grid must be 16x16"
    px = blank(16, 16)
    filled = set()
    for y, row in enumerate(rows):
        for x, ch in enumerate(row):
            if ch != ".":
                px[y][x] = palette[ch] + (255,)
                filled.add((x, y))
    for (x, y) in list(filled):
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            nx, ny = x + dx, y + dy
            if 0 <= nx < 16 and 0 <= ny < 16 and (nx, ny) not in filled:
                px[ny][nx] = SIGN_OUTLINE + (255,)
    # the outer border belongs to the ring of time
    for i in range(16):
        for (x, y) in ((i, 0), (i, 15), (0, i), (15, i)):
            px[y][x] = (0, 0, 0, 0)
    return px


BELL = [
    "................",
    "................",
    "................",
    ".......bb.......",
    "......bbbb......",
    ".....bbhhbb.....",
    ".....bhhbbb.....",
    ".....bhbbbb.....",
    "....bhbbbbbb....",
    "....bhbbbbbb....",
    "...bbbbbbbbbb...",
    "...bbbbbbbbbb...",
    "....dd....dd....",
    ".......cc.......",
    "................",
    "................",
]
BELL_COLORS = {"b": (0xB8, 0x47, 0x2A), "h": (0xE8, 0x9A, 0x74), "d": (0x7A, 0x2C, 0x1A), "c": (0xE0, 0xB0, 0x50)}

PALM = [
    "................",
    "................",
    "........ff......",
    "..... ...ff.....".replace(" ", "."),
    ".....ff..ff.....",
    "..ff.ff..ff.ff..",
    "..ff.ff..ff.ff..",
    "..ff.ff..ff.ff..",
    "..fffffffffffff.",
    "..fffffffffffff.",
    "..ffffffffffffff"[:16],
    "..fffffffffffs..",
    "...ssssssssss...",
    "................",
    "................",
    "................",
]
PALM_COLORS = {"f": (0xE9, 0xC7, 0x9B), "t": (0xE9, 0xC7, 0x9B), "s": (0xC0, 0x92, 0x62)}

CHAIN = [
    "................",
    "................",
    "...llll.........",
    "..lddddl........",
    "..ld..dl........",
    "..ld..dl.llll...",
    "..lddddl.ldddl..",
    "...llllddd..dl..",
    ".....ld..ld.dl..",
    ".....ld..lddl...",
    ".....lddddl.....",
    "......llll......",
    "................",
    "................",
    "................",
    "................",
]
CHAIN_COLORS = {"l": (0xA5, 0xAB, 0xB3), "d": (0x5C, 0x61, 0x69)}

STAR = [
    "................",
    "................",
    ".......y........",
    ".......y........",
    "......yWy.......",
    "......yWy.......",
    ".....yyWyy......",
    "..yyyyWWWyyyy...",
    ".yWWWWWWWWWWWy..",
    "..yyyyWWWyyyy...",
    ".....yyWyy......",
    "......yWy.......",
    "......yWy.......",
    ".......y........",
    ".......y........",
    "................",
]
STAR_COLORS = {"y": (0xE8, 0xB6, 0x3C), "W": (0xFF, 0xF1, 0xB0)}

AXE = [
    "................",
    "................",
    "......eBBBB..hh.",
    ".....eBBBBBBhh..",
    "....eBBBBBBhh...",
    "....eBBBBBhh....",
    "....eBBBBhh.....",
    ".....eBBhhB.....",
    "......ehhB......",
    "......hh........",
    ".....hh.........",
    "....hh..........",
    "...hh...........",
    "..hh............",
    "................",
    "................",
]
AXE_COLORS = {"B": (0xC8, 0x48, 0x30), "e": (0xF0, 0x9A, 0x7A), "h": (0x7A, 0x5C, 0x34)}

BINDWEED = [
    "................",
    "................",
    ".........hh.g...",
    ".........h.hgg..",
    "........gtgt....",
    "......gtth......",
    "...gggtg........",
    "..gth...........",
    "..th............",
    "..ght...........",
    "...gttg.........",
    ".....gtg........",
    "....ttg.........",
    "..hgg...........",
    "................",
    "................",
]
BINDWEED_COLORS = {"t": (0x2F, 0xA8, 0x9A), "g": (0x1C, 0x68, 0x60), "h": (0xBD, 0xFF, 0xDC)}


def bindweed_status(mark, color):
    rows = BINDWEED.copy()
    for y, line in enumerate(mark, 8):
        rows[y] = rows[y][:8] + line + rows[y][15:]
    return rows, BINDWEED_COLORS | {"b": color}


ADDER = [
    "................",
    "................",
    "..........ghg...",
    ".........ghchg..",
    "........ghhhgg..",
    ".......ghggcc...",
    ".....ghhg.......",
    "....ghg.........",
    "....ghg.........",
    ".....ghhg.......",
    ".......ghhg.....",
    "........ghg.....",
    "......ghhg......",
    "...ggggg........",
    "................",
    "................",
]
ADDER_COLORS = {"g": (0x4C, 0x7C, 0x31), "h": (0xB7, 0xEC, 0x59), "c": CREAM}

UNKNOWN = [
    "................",
    "................",
    "................",
    ".......gg.......",
    "......gggg......",
    ".....gggggg.....",
    "....ggggggg.....",
    "....gggg..gg....",
    ".........ggg....",
    "........ggg.....",
    ".......ggg......",
    ".......gg.......",
    "................",
    ".......gg.......",
    ".......gg.......",
    "................",
]
UNKNOWN_COLORS = {"g": (0x9A, 0x9A, 0xA2)}

WAYMARKS = [
    "................",
    "................",
    "..........p.....",
    ".........cpp....",
    "..........p.....",
    "..........p.....",
    "..........p.....",
    "....p....ss.....",
    "...cpp..ss......",
    "....p..ss.......",
    "....p.ss........",
    "....pss.........",
    "...ss...........",
    "..ss............",
    "................",
    "................",
]
WAYMARKS_COLORS = {"p": (0xCF, 0xC0, 0xA4), "c": CREAM, "s": (0xAB, 0x95, 0x72)}


SIGNS = {
    "tocsin": (BELL, BELL_COLORS),
    "tocsin_rescue": (PALM, PALM_COLORS),
    "lodge_debt": (CHAIN, CHAIN_COLORS),
    "catch_fall": (STAR, STAR_COLORS),
    "waymarks": (WAYMARKS, WAYMARKS_COLORS),
    "berserk": (AXE, AXE_COLORS),
    "bindweed": (BINDWEED, BINDWEED_COLORS),
    "bindweed_arrived": bindweed_status(
        [".......", "......b", ".....bb", "b...bb.", "bb.bb..", ".bbb...", "..b...."], CREAM),
    "bindweed_empty": bindweed_status(
        ["...b...", "..b.b..", ".b...b.", "b.....b", ".b...b.", "..b.b..", "...b..."], (0xAD, 0xB7, 0xBB)),
    "bindweed_unavailable": bindweed_status(
        ["..bbb..", "..b.b..", "..b.b..", ".bbbbb.", ".bb.bb.", ".bbbbb.", "......."], RIM),
    "bindweed_stopped": bindweed_status(
        [".......", ".b...b.", "..b.b..", "...b...", "..b.b..", ".b...b.", "......."], (0xAD, 0xB7, 0xBB)),
    "bindweed_wait": bindweed_status(
        [".......", ".bbbbb.", "..b.b..", "...b...", "..b.b..", ".bbbbb.", "......."], CREAM),
    "adder": (ADDER, ADDER_COLORS),
    "unknown": (UNKNOWN, UNKNOWN_COLORS),
}


def area_table():
    """Cumulative glass area from the bottom, row by row: what the client builds from drop_mask.png."""
    widths = list(reversed(WIDTHS))
    total, table = 0, [0]
    for w in widths:
        total += w
        table.append(total)
    return table


def main():
    png(os.path.join(ROOT, "mana", "drop_frame.png"), FRAME_W, FRAME_H, frame())
    png(os.path.join(ROOT, "mana", "drop_mask.png"), INTERIOR_W, INTERIOR_H, mask())
    png(os.path.join(ROOT, "mana", "drop_shine.png"), FRAME_W, FRAME_H, shine())
    for name, (grid, colors) in SIGNS.items():
        png(os.path.join(ROOT, "sign", name + ".png"), 16, 16, sign_from(grid, colors))
    table = area_table()
    total = table[-1]
    rows = []
    for pct in (10, 30, 50, 70, 90):
        rows.append((pct, next(h for h, a in enumerate(table) if a >= total * pct / 100)))
    print("glass area", total, "px; level rows for 10/30/50/70/90 %:", rows)


if __name__ == "__main__":
    main()
