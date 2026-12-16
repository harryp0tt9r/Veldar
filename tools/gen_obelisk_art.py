"""Build the seven obelisk variants and their shared blockstate (requires Pillow).
The base appearance is authored in gen_obelisk_base.py.

Each side has a 32×64 panel at two texels per model unit. The four panels of
shaft.png share projections with the four rows of layers in glow.png.
"""
from pathlib import Path
import json

from PIL import Image, ImageChops, ImageDraw, ImageFilter

ASSETS = Path(__file__).resolve().parents[1] / "veldar-graves/src/main/resources/assets/veldar_graves"
DIRECTIONS = ("north", "east", "south", "west")
PANEL = (32, 64)
BANK = 1.5
# Stone, lit edge, inner rock, saturated energy, hot energy, surface growth.
MATERIALS = {
    "stone": ("464649", "958e83", "41452d", "9baf43", "d9e89b", "5f653e"),
    "overgrown": ("33352a", "6b6e43", "3f4c15", "9acb21", "e0f980", "687d32"),
    "dry": ("796654", "baa58e", "3f322e", "a27a43", "d7b786", "8b765e"),
    "swamp": ("292b27", "67614b", "383e20", "879820", "bfdb65", "4e502b"),
    "blood": ("371e2a", "995068", "4d1630", "bd3153", "ff87a3", "6c2c42"),
    "deep": ("202b36", "677d96", "213e4e", "48b4cd", "a7efff", "355a6b"),
    "split": ("2d2930", "756450", "40481b", "b0d71e", "f3ff86", "5e622e"),
}

# Large mineral planes. The last entry is their lightness relative to the parent stone.
PLANES = (
    ([(3, 2), (10, 4), (9, 12), (11, 17), (8, 25), (8, 32), (4, 36), (2, 27)], .20),
    ([(11, 4), (20, 4), (23, 8), (19, 12), (20, 18), (16, 20), (15, 14), (10, 11)], .09),
    ([(25, 5), (30, 3), (30, 31), (25, 28), (25, 23), (22, 19), (24, 15)], .19),
    ([(11, 21), (14, 27), (13, 31), (18, 37), (16, 44), (10, 40), (7, 43), (8, 33)], -.21),
    ([(21, 22), (25, 28), (28, 29), (27, 42), (24, 43), (21, 39), (23, 34), (19, 31)], -.28),
    ([(3, 38), (8, 39), (9, 47), (11, 49), (9, 58), (5, 60), (2, 55)], .13),
    ([(12, 43), (18, 46), (18, 53), (21, 58), (16, 61), (12, 56), (13, 51)], .24),
    ([(21, 45), (26, 43), (30, 46), (30, 58), (24, 59), (25, 53)], .10),
    ([(5, 9), (9, 8), (8, 15), (6, 17), (5, 22), (4, 18)], .12),
    ([(26, 9), (29, 7), (28, 13), (26, 15)], .32),
    ([(11, 13), (15, 14), (14, 19), (12, 18)], .18),
    ([(4, 35), (7, 34), (7, 40), (5, 41)], .28),
    ([(24, 35), (27, 33), (26, 39), (24, 41)], .20),
    ([(7, 48), (10, 46), (11, 51), (8, 55)], .23),
    ([(23, 53), (26, 50), (28, 51), (27, 56), (23, 57)], .20),
)
CHIPS = (
    [(5, 6), (9, 6), (8, 9), (6, 9)],
    [(24, 11), (28, 10), (27, 13), (25, 14)],
    [(5, 28), (9, 27), (10, 31), (6, 33)],
    [(24, 38), (26, 36), (27, 40), (25, 42)],
    [(5, 50), (9, 49), (10, 52), (8, 54), (5, 53)],
    [(22, 54), (25, 50), (28, 51), (26, 56), (23, 57)],
)
# Main fractures are authored from their upper tip to the foot on each side.
SEAMS = (
    [(23, 5), (23, 10), (21, 13), (21, 18), (18, 21), (19, 26), (16, 30),
     (16, 35), (12, 40), (12, 46), (9, 50), (9, 54), (6, 60)],
    [(10, 5), (9, 10), (12, 14), (12, 18), (16, 22), (16, 28), (19, 32),
     (16, 38), (16, 42), (20, 47), (20, 52), (24, 60)],
    [(23, 5), (22, 11), (24, 15), (21, 19), (21, 24), (17, 29), (17, 34),
     (13, 38), (15, 44), (12, 48), (12, 53), (8, 60)],
    [(9, 6), (11, 12), (9, 16), (13, 21), (13, 26), (16, 29), (17, 34),
     (13, 40), (17, 45), (17, 51), (21, 55), (21, 60)],
)
# Rubble wraps a squat, irregular footing. Entries are x/y/z and end x/y/z.
RUBBLE = {
    "stone": [(0, 0, 1, 6, 3.5, 6), (6, 0, 1, 11, 2, 4), (11, 0, 1, 16, 3, 6),
              (0, 0, 9, 4, 2, 15), (3, 0, 13, 9, 2.5, 16), (10, 0, 12, 16, 3.5, 16)],
    "overgrown": [(0, 0, 0, 5, 4.5, 5), (0, 0, 9, 5, 2, 15), (3, 0, 12, 10, 4, 16),
                  (11, 0, 11, 16, 6, 16), (12, 0, 3, 16, 3, 10), (8, 0, 0, 13, 2.5, 4)],
    "dry": [(0, 0, 1, 4, 5, 5), (4, 0, 0, 6, 2, 3), (1, 0, 12, 4, 3, 16),
            (7, 0, 13, 13, 2, 16), (13, 0, 12, 16, 5, 15), (12, 0, 0, 16, 3, 4)],
    "swamp": [(1, 0, 0, 8, 2, 5), (8, 0, 1, 16, 2.5, 6), (0, 0, 7, 5, 2, 13),
              (3, 0, 12, 10, 2.5, 16), (10, 0, 11, 16, 3, 15)],
    "blood": [(1, 0, 0, 5, 5, 5), (5, 0, 0, 9, 2, 4), (13, 0, 1, 16, 4, 5),
              (0, 0, 11, 4, 3, 16), (5, 0, 12, 9, 2, 15), (11, 0, 12, 15, 5.5, 16)],
    "deep": [(0, 0, 2, 4, 4, 7), (5, 0, 0, 10, 2.5, 4), (11, 0, 1, 15, 5, 5),
             (1, 0, 11, 5, 2, 16), (6, 0, 13, 10, 3, 16), (12, 0, 12, 16, 4, 16)],
    "split": [(0, 0, 1, 5, 4, 7), (4, 0, 0, 7, 2, 4), (0, 0, 10, 5, 2.5, 15),
              (4, 0, 13, 7, 3, 16), (10, 0, 11, 15, 4, 16), (10, 0, 0, 16, 2.5, 5)],
}
# Chipped upper and lower corners, with wider erosion on the dry and deep shafts.
NOTCHES = {
    "stone": ((4, 7, "se", 1), (25, 29, "nw", 1)),
    "overgrown": ((4, 9, "nw", 2), (23, 29, "se", 1.5)),
    "dry": ((4, 10, "se", 2), (12, 18, "sw", 1), (23, 29, "ne", 2.5)),
    "swamp": ((4, 10, "sw", 1.5), (20, 29, "ne", 1), (24, 29, "se", 1)),
    "blood": ((4, 10, "ne", 2), (19, 22, "nw", 1), (24, 29, "se", 2)),
    "deep": ((4, 9, "se", 2.5), (16, 20, "nw", 1), (22, 29, "sw", 2.5)),
}


def rgb(value):
    return tuple(bytes.fromhex(value))


def shade(color, amount):
    return tuple(max(0, min(255, c + amount)) for c in color)


def blend(a, b, t):
    return tuple(round(x + (y - x) * t) for x, y in zip(a, b))


def block(a, b, texture="masonry"):
    return a, b, texture


def shaft_bands(material):
    if material == "split":
        for bottom, top, left, right, right_z in (
            (3, 8, 7.5, 8.5, 1.5), (8, 14, 7, 9, 1.5), (14, 19, 6, 8.5, 2.5),
            (19, 24, 6.5, 9.5, 1.5), (24, 29, 5.5, 10.5, 1.5),
        ):
            yield block((BANK, bottom, BANK), (left, top, 16 - BANK), "shaft")
            yield block((right, bottom, right_z), (16 - BANK, top, 16 - BANK), "shaft")
        return

    cuts = NOTCHES[material]
    levels = sorted({3, 29, *(y for bottom, top, _, _ in cuts for y in (bottom, top))})
    edge = 16 - BANK
    for bottom, top in zip(levels, levels[1:]):
        active = [(corner, width) for a, b, corner, width in cuts if a <= bottom and top <= b]
        boundaries = sorted({BANK, edge, *(BANK + w if c[1] == "w" else edge - w for c, w in active)})
        for x, end_x in zip(boundaries, boundaries[1:]):
            north, south = BANK, edge
            for corner, width in active:
                if (end_x <= BANK + width if corner[1] == "w" else x >= edge - width):
                    if corner[0] == "n":
                        north = BANK + width
                    else:
                        south = edge - width
            yield block((x, bottom, north), (end_x, top, south), "shaft")


def model_parts(material):
    yield block((3, 0, 3), (13, 3, 13))
    for x, y, z, end_x, end_y, end_z in RUBBLE[material]:
        yield block((x, y, z), (end_x, end_y, end_z))
    yield from shaft_bands(material)
    if material == "split":
        yield block((1.5, 29, 1.5), (6, 30, 14.5))
        yield block((10, 29, 1.5), (14.5, 30, 14.5))
    else:
        yield block((2, 29, 2), (14, 30, 14))
    for i, (x, z) in enumerate(((2, 2), (11, 2), (2, 11), (11, 11))):
        top = 31.5 if (material, i) in (("dry", 3), ("swamp", 1)) else 32
        yield block((x, 30, z), (x + 3, top, z + 3))

    trims = {
        "overgrown": [(1, 24, 9, 3, 28, 13), (4, 27, 1, 7, 29, 3), (10, 5, 13, 13, 8, 15)],
        "swamp": [(11, 24, 13, 13, 29, 15), (12, 21, 14, 13, 24, 15)],
        "split": [(6, 11, 2, 7.5, 13, 5), (8.5, 15, 11.5, 10, 18, 14), (5.5, 22, 2, 7, 24, 4)],
    }
    for x, y, z, end_x, end_y, end_z in trims.get(material, ()):
        yield block((x, y, z), (end_x, end_y, end_z))


def spans(a, b):
    x, _, z = a
    end_x, _, end_z = b
    return ((16 - end_x, 16 - x), (16 - end_z, 16 - z), (x, end_x), (z, end_z))


def alpha_on_stone(material, side):
    coverage = Image.new("L", PANEL)
    draw = ImageDraw.Draw(coverage)
    for a, b, _ in shaft_bands(material):
        coords = a[2], b[0], b[2], a[0]
        edge = BANK if side in (0, 3) else 16 - BANK
        if coords[side] == edge:
            left, right = spans(a, b)[side]
            draw.rectangle((round(left * 2), 64 - round(b[1] * 2),
                            round(right * 2) - 1, 63 - round(a[1] * 2)), fill=255)
    return coverage


def rock(material, side, stone, edge, deposit):
    image = Image.new("RGB", PANEL, stone)
    draw = ImageDraw.Draw(image)
    def orient(points):
        return [(31 - x, y) for x, y in points] if side in (0, 3) else points

    for index, (points, value) in enumerate(PLANES):
        points = orient(points)
        color = blend(stone, edge, value) if value >= 0 else shade(stone, round(value * 45))
        draw.polygon(points, fill=color)
        if index in (0, 2, 5, 6, 8, 9, 11, 13):
            draw.line(points[:3], fill=blend(color, edge, .25))
    for index, chip in enumerate(CHIPS):
        if (index + side) % 3 == 0:
            continue
        chip = orient(chip)
        draw.polygon(chip, fill=shade(stone, -11))
        draw.line(chip[-2:], fill=blend(stone, edge, .38))
        x, y = chip[0]
        draw.line(((x, y), (x, y + 2), (x + (1 if side in (1, 2) else -1), y + 3)),
                  fill=shade(stone, -15))

    # A restrained masonry joint and highlights along chipped vertical edges.
    joint = orient([(3, 32), (8, 32), (8, 33), (16, 33), (17, 32), (24, 32), (25, 33), (28, 33)])
    draw.line(joint, fill=shade(stone, -11))
    draw.line([(x, y + 1) for x, y in joint], fill=blend(stone, edge, .23))
    draw.line((3, 8, 3, 29), fill=blend(stone, edge, .34))
    draw.line((28, 22, 28, 46), fill=shade(stone, -8))

    if material in ("overgrown", "swamp"):
        plants = ([(3, 6), (10, 6), (11, 11), (8, 13), (8, 18), (5, 18), (5, 24), (3, 23)],
                  [(19, 7), (28, 6), (28, 25), (24, 24), (25, 17), (21, 16), (21, 11)],
                  [(3, 49), (6, 49), (6, 54), (9, 52), (12, 58), (3, 59)])
        for idx, points in enumerate(plants):
            if material == "overgrown":
                draw.polygon(orient(points), fill=blend(stone, deposit, .82 - idx * .12))
                draw.line(orient(points[:3]), fill=blend(deposit, edge, .26), width=2)
            else:
                x, y = orient(points)[0]
                draw.line((x, y, x, y + 15), fill=blend(stone, deposit, .78), width=2)
                draw.line((x + 2, y + 3, x + 2, y + 11), fill=blend(stone, deposit, .37))
        if material == "swamp":
            draw.polygon([(3, 51), (8, 49), (16, 53), (26, 48), (28, 49), (28, 61), (3, 61)],
                         fill=blend(stone, deposit, .45))
    elif material in ("dry", "deep", "blood", "stone"):
        for index, x in enumerate((7, 11, 23, 26)):
            y = 11 + ((index + side) % 3) * 8
            if material == "dry":
                draw.line(((x, y), (x + 3, y + 3), (x + 1, y + 7), (x + 2, y + 11)), shade(stone, -17), 2)
                draw.line((x + 1, y + 7, x + 2, y + 10), blend(stone, edge, .49))
            elif material == "deep":
                draw.polygon(((x, y), (x + 2, y + 4), (x + 1, y + 9), (x - 2, y + 4)),
                             fill=blend(stone, deposit, .59))
            elif material == "blood":
                draw.polygon(((x, y), (x + 2, y + 4), (x, y + 10), (x - 1, y + 2)),
                             fill=blend(stone, deposit, .65))
            else:
                draw.line(((x, y), (x + 6, y), (x + 6, y + 4)), fill=blend(stone, edge, .37))
    return image


def paint_energy(material, side, image, colors):
    stone, edge, bank, acid, hot, _ = colors
    rune = Image.new("RGBA", PANEL)
    veins = Image.new("L", PANEL)
    exposed = ImageDraw.Draw(veins)
    main = SEAMS[side]
    if material == "swamp":
        main = [(9, 5), (9, 15), (11, 21), (11, 34), (13, 37), (13, 50), (17, 60)]
    elif material == "deep":
        main = [(18, 6), (17, 15), (18, 23), (16, 28), (17, 36), (14, 41), (15, 51), (13, 59)]
    elif material == "split":
        main = [(12, 7), (10, 21), (12, 33), (10, 40), (11, 51), (13, 60)]
    elif material == "overgrown":
        main = [(20, 6), (19, 14), (21, 18), (17, 25), (19, 30), (15, 34),
                (16, 41), (12, 48), (13, 53), (10, 60)]
    elif material == "blood":
        main = [(24, 6), (22, 12), (23, 17), (20, 23), (19, 29), (16, 35),
                (11, 37), (13, 43), (11, 49), (7, 54), (8, 60)]
    elif material == "dry":
        main = [(24, 6), (20, 13), (22, 18), (18, 24), (21, 31), (16, 40), (18, 47), (12, 58)]

    x, y = main[-5]
    far = 25 if x < 16 else 8
    side_branch = [(x, y), (x + (far - x) // 2, y + 1), (far, y + 6), (far, min(y + 10, 59))]
    paths = (main, side_branch)
    exposed.line(main, fill=255, width=2)
    exposed.line(side_branch, fill=255, width=1)
    if material not in ("dry", "stone"):
        exposed.line(main[-5:-2], fill=255, width=3)
        x, y = main[-3]
        exposed.polygon(((x - 1, y - 3), (x + 2, y - 4), (x + 1, y + 1), (x, y + 3)), fill=255)

    # Narrow, discontinuous ledges around the fissure read as fractured rock.
    lip = veins.filter(ImageFilter.MaxFilter(5))
    image.paste(blend(stone, edge, .31), mask=ImageChops.offset(lip, 1, 1))
    image.paste(blend(stone, bank, .68), mask=lip)
    image.paste(shade(bank, -15), mask=veins.filter(ImageFilter.MaxFilter(3)))
    image.paste(blend(bank, acid, .43 if material != "dry" else .16), mask=veins)
    cuts = ImageDraw.Draw(image)
    points = main[2], main[5], main[-5]
    for index, (x, y) in enumerate(points):
        side_dir = -1 if (side + index) % 2 else 1
        trail = [(x + 2 * side_dir, y), (x + 4 * side_dir, y + 2),
                 (x + 5 * side_dir, y + 1), (x + 8 * side_dir, y + 4)]
        cuts.line(trail, fill=shade(stone, -15))
        cuts.line([(a, b + 1) for a, b in trail[1:]], fill=blend(stone, edge, .23))

    glow = Image.new("RGBA", PANEL, (*acid, 255))
    glow.putalpha(veins.point(lambda p: p * (54 if material == "dry" else 202) // 255))
    sparks = Image.new("L", PANEL)
    marks = ImageDraw.Draw(sparks)
    for points in paths:
        for index, (a, b) in enumerate(zip(points, points[1:])):
            if material != "dry" and (index + side) % 3 != 1:
                marks.line((a, b), fill=236, width=1)
    flow = Image.new("RGBA", PANEL, (*hot, 255))
    flow.putalpha(ImageChops.multiply(veins, sparks))

    # The rune has a recessed dark bed and a narrow highlight on the lower lip.
    for cx, cy, radius in ([(9, 23, 3), (23, 21, 3)] if material == "split" else [(16, 21, 5)]):
        outline = [(cx, cy - radius), (cx + radius, cy), (cx, cy + radius),
                   (cx - radius, cy), (cx, cy - radius)]
        draw = ImageDraw.Draw(image)
        draw.line([(px + 1, py + 1) for px, py in outline], blend(stone, edge, .56), width=5)
        draw.line(outline, fill=shade(stone, -16), width=5)
        draw.line(outline, fill=bank, width=3)
        draw.line(outline, fill=blend(bank, acid, .44), width=1)
        drawing = ImageDraw.Draw(rune)
        drawing.line(outline, fill=(*hot, 220 if material != "dry" else 72), width=1)
        drawing.point((cx, cy), fill=(*acid, 178 if material != "dry" else 50))

    # Light fans out from the cracks, but stops at the visible surface of each corner.
    bounce = Image.new("RGBA", PANEL, (*acid, 255))
    halo = veins.filter(ImageFilter.MaxFilter(7)).filter(ImageFilter.BoxBlur(1))
    halo = ImageChops.subtract(halo, veins)
    bounce.putalpha(halo.point(lambda p: p * (8 if material == "dry" else 39) // 255))
    coverage = alpha_on_stone(material, side)
    for layer in (glow, flow, rune, bounce):
        layer.putalpha(ImageChops.multiply(layer.getchannel("A"), coverage))
    return glow, flow, rune, bounce


def stone_tiles(colors):
    stone, edge, bank, acid, _, deposit = colors
    image = Image.new("RGB", (32, 32), stone)
    draw = ImageDraw.Draw(image)
    shapes = [
        ([(0, 1), (10, 0), (13, 4), (9, 10), (0, 8)], .27),
        ([(14, 0), (27, 1), (31, 6), (21, 9), (15, 6)], .12),
        ([(0, 10), (8, 12), (10, 17), (5, 22), (0, 20)], .16),
        ([(12, 10), (23, 10), (28, 13), (24, 20), (14, 21), (10, 16)], .32),
        ([(26, 19), (31, 15), (31, 28), (27, 30), (22, 26)], .22),
        ([(0, 23), (8, 21), (14, 26), (11, 31), (0, 31)], .11),
        ([(15, 23), (20, 22), (23, 28), (21, 31), (14, 31)], .18),
    ]
    for shape, depth in shapes:
        draw.polygon(shape, fill=blend(stone, edge, depth))
        draw.line(shape[:2], fill=blend(stone, edge, depth + .15))
        draw.line(shape[-2:], fill=shade(stone, -10))
    draw.line(((17, 7), (16, 10), (18, 11), (18, 16)), fill=blend(bank, deposit, .51), width=2)
    draw.line(((18, 11), (18, 14)), fill=blend(stone, acid, .30))
    for x, y in ((2, 4), (6, 6), (22, 5), (29, 7), (3, 16), (14, 16), (21, 15),
                 (28, 22), (7, 27), (16, 28), (26, 28)):
        draw.line(((x, y), (x + 2, y), (x + 2, y + 2)), fill=blend(stone, edge, .27))
        draw.point((x + 1, y - 1), fill=shade(stone, -8))
    return image


def write_textures(material):
    colors = tuple(map(rgb, MATERIALS[material]))
    stone, edge, _, acid, hot, _ = colors
    shaft = Image.new("RGB", (128, 64))
    layers = Image.new("RGBA", (128, 256))
    for side in range(4):
        panel = rock(material, side, stone, edge, colors[-1])
        for row, overlay in enumerate(paint_energy(material, side, panel, colors)):
            layers.paste(overlay, (side * 32, row * 64))
        shaft.paste(panel, (side * 32, 0))

    core = Image.new("RGB", (32, 64))
    facets = Image.new("RGBA", core.size)
    for y in range(64):
        for x in range(32):
            band = (0.34, 0.62, 0.80, 0.52, 0.27, 0.49, .88, .73)[x % 8]
            value = band * (1 - min(y % 13, 6) / 34)
            if (x + y // 5) % 9 in (1, 2):
                value = min(1, value + .26)
            mineral = blend(acid, hot, value)
            core.putpixel((x, y), blend(stone, edge, value) if material == "dry" else blend(stone, mineral, .72))
            facets.putpixel((x, y), (*mineral, round(value * 75 if material == "dry" else 82 + 173 * value)))

    folder = ASSETS / "textures/block/obelisk" / material
    folder.mkdir(parents=True, exist_ok=True)
    for key, texture in (("shaft", shaft), ("masonry", stone_tiles(colors)), ("glow", layers),
                         ("core", core), ("core_light", facets)):
        texture.save(folder / f"{key}.png")


def element(bounds, half):
    a, b, texture = bounds
    x, y, z = a
    end_x, end_y, end_z = b
    low, high = max(y, half), min(end_y, half + 16)
    if low >= high:
        return None
    faces = {side: {"texture": "#masonry"} for side in (*DIRECTIONS, "up", "down")}
    if texture == "shaft":
        for index, (side, (left, right)) in enumerate(zip(DIRECTIONS, spans(a, b))):
            faces[side] = {"texture": "#shaft", "uv": [index * 4 + left / 4, (32 - high) / 2,
                                                       index * 4 + right / 4, (32 - low) / 2]}
    elif end_y <= 6:
        # The small strata use a different patch on each face, with a denser cap.
        tile = ((int(x + z) % 2) * 8, (int(z + end_x) % 2) * 8)
        for index, side in enumerate(DIRECTIONS):
            u = (tile[0] + index * 4) % 14
            v = tile[1]
            faces[side]["uv"] = [u, v, min(u + 4, 16), min(v + 4, 16)]
        u, v = tile
        faces["up"]["uv"] = [u, v, u + 6, v + 6]
    if y < half:
        faces.pop("down")
    if end_y > half + 16:
        faces.pop("up")
    return {"from": [x, low - half, z], "to": [end_x, high - half, end_z], "faces": faces}


def write_models():
    variants = {}
    folder = ASSETS / "models/block/obelisk"
    folder.mkdir(parents=True, exist_ok=True)
    for material in ("base", *MATERIALS):
        tiles = {part: f"veldar_graves:block/obelisk/{material}/{part}" for part in ("shaft", "masonry")}
        for half, y in (("lower", 0), ("upper", 16)):
            name = f"{material}_{half}"
            if material != "base":
                parts = [element(part, y) for part in model_parts(material)]
                lines = ",\n".join("    " + json.dumps(part) for part in parts if part is not None)
                write_model(folder / f"{name}.json", tiles, lines)
            for waterlogged in ("false", "true"):
                variants[f"appearance={material},half={half},waterlogged={waterlogged}"] = {
                    "model": f"veldar_graves:block/obelisk/{name}"}
    for form in ("root_cage", "split_crown", "boundary", "fragments", "window", "slabs"):
        for half in ("lower", "upper"):
            variants[f"appearance={form},half={half}"] = {"model": f"veldar_graves:block/void/{form}_{half}"}
    (ASSETS / "blockstates/death_obelisk.json").write_text(
        '{"variants": {\n' + ",\n".join(f"  {json.dumps(key)}: {json.dumps(value)}"
                                        for key, value in variants.items()) + '\n}}\n')


def write_model(path, tiles, lines):
    path.write_text(
        '{\n  "textures": ' + json.dumps(tiles | {"particle": tiles["masonry"]})
        + ',\n  "elements": [\n' + lines + '\n  ]\n}\n')


if __name__ == "__main__":
    for name in MATERIALS:
        write_textures(name)
    write_models()
