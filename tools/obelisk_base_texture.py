"""Hand-painted base obelisk pixels and the shaft emission layers."""

from PIL import Image


PALETTE = {
    "0": "#242128",  # recessed graphite
    "1": "#2e2a33",
    "2": "#3B3740",  # main stone
    "3": "#4b454d",
    "4": "#625A60",  # lit edges
    "5": "#776a71",
    "k": "#1b1920",  # cavity
    "s": "#302835",  # fractured violet plane
    "o": "#333820",  # stained stone
    "v": "#465514",  # corruption in the rock
    "a": "#3b4720",  # dilute energy in the cavity
    "h": "#52652a",
    "w": "#71892a",
    "b": "#292f16",  # inactive crystal edge
    "c": "#3c481c",
    "d": "#546525",
    "e": "#718634",
    "f": "#9bac43",
}
EMISSION = {
    "a": ("#91B62A", 222),
    "h": ("#b3dd30", 248),
    "w": ("#D0FF39", 255),
    "b": ("#465514", 76),
    "c": ("#91B62A", 160),
    "d": ("#91B62A", 230),
    "e": ("#b3dd30", 249),
    "f": ("#D0FF39", 255),
}


# Faces read from cap to foot. Row 16 belongs to the recessed join.
# The ledges and broken planes are shaped in the source, one texel at a time.
FACES = {
    "Север": """
0344434433443220
0143322333343220
0133222223333220
0133222222333220
0122222222233310
0122222222233330
0122222122333330
0122211122333220
0122111122332220
0122111222332220
0122211222322220
0112222223322220
0112233333222220
0112233343222110
0111233343211110
0111122222121110
0001111111110010
0234433334433210
0133322333333210
0133222223333310
0133222222333320
0133222222233320
0132222222223320
0122222122222320
0122221111222320
0122211111123320
0122211111233320
0122221122233220
0122233322233220
0122334332233210
0122333322222110
0012222222211100
""",
    "Восток": """
0334344323443330
0133343222343320
0123343222333320
0123333222233220
0123333222233220
0123332222223220
0123322222222220
0123222222122220
0123222221122220
0122222211122220
0122222211122330
0122222221233330
0122223333334330
0122333343333320
0122333333322110
0111222222221110
0010011111110110
0344333443334310
0133322333333220
0133322223333220
0123322222333220
0123332222222320
0123333222222220
0122333222222210
0122233222112210
0122222221111210
0122222211112210
0122222211222310
0122222222223310
0122333233333310
0112222222233210
0011112222222110
""",
    "Юг": """
0344443334333310
0143333323333310
0133333222333310
0133333222233310
0133322222233210
0133222222233210
0133222222232210
0133222222222210
0122222222122210
0122222211122210
0122222111112220
0122222211122220
0122233322222320
0122334432223320
0122233332333320
0111222222222110
0010111111110110
0344433333443310
0133333323333310
0133333222333310
0133322222233310
0133322222233210
0123322222233210
0123222222223210
0122222212222210
0122222111222210
0122222111122210
0122222211222210
0122233222233210
0122334432333210
0122233333322210
0011112222211100
""",
    "Запад": """
0344333333443320
0133322223333320
0133322223333220
0123322223333220
0123322222333220
0123322222233220
0123322222233220
0123222222232220
0123222212222220
0122222111222220
0122222111222220
0122221111122220
0122222111222330
0122233322233330
0122333333333320
0111222222222110
0010111111100110
0343334433343310
0133322333333320
0133322333333220
0123322233333220
0123322223333220
0123322222333220
0123322222223220
0123222222222220
0123222222212220
0123222222112220
0122222221112220
0122222221122330
0122233333333330
0122233333322220
0011122222211110
""",
}

# Carved outlines are 4-connected. The hollow at the centre is solid,
# dark stone; there are no alternating filled and empty pixels inside it.
DIAMOND = """
....k....
...kak...
..kawak..
.kaa1hak.
kaa111aak
.kaa1aak.
..kahak..
...kak...
....3....
"""

# Each tuple is the column of the first texel followed by that row's
# actual pigment. Dots leave the already painted stone alone.
FRONT_CLEFT = (
    (11, "okav"),
    (11, "kvhv"),
    (12, "kav"),
    (12, "kav"),
    (11, "okhv"),
    (11, "kav"),
    (11, "kav"),
    (10, "okhv"),
    (10, "kav"),
    (11, "kav"),
    (10, "khv"),
    (9, "okav"),
    (8, "okav"),
    (8, "kho"),
    (8, "kav"),
    (7, "okhv"),
    (7, "kav"),
    (7, "kav"),
    (6, "okav"),
    (6, "kwv"),
    (6, "kavo"),
    (5, "okhv"),
    (5, "kav"),
    (4, "okav"),
    (4, "kav"),
    (3, "okav"),
    (3, "kav"),
)
SIDE_E_CLEFT = (
    (11, "oakv"),
    (11, "kvav"),
    (10, "okhv"),
    (10, "kav"),
    (9, "okav"),
    (10, "khv"),
    (10, "kav"),
    (10, "kav"),
    (11, "kav"),
    (11, "okhv"),
    (10, "okav"),
    (10, "kav"),
    (9, "kav"),
    (8, "okhv"),
    (8, "kav"),
    (8, "kav"),
    (9, "kav"),
    (9, "okav"),
    (10, "khv"),
    (10, "kav"),
    (11, "kav"),
    (11, "kav"),
    (10, "kav"),
    (10, "okhv"),
    (9, "okav"),
    (9, "kav"),
)
SIDE_W_CLEFT = (
    (3, "oka"),
    (3, "kav"),
    (4, "khv"),
    (4, "kav"),
    (4, "kav"),
    (3, "okhv"),
    (3, "kav"),
    (3, "kav"),
    (4, "kav"),
    (4, "vkhv"),
    (5, "kav"),
    (5, "kav"),
    (6, "okhv"),
    (7, "okav"),
    (7, "kav"),
    (7, "kav"),
    (8, "kav"),
    (8, "khv"),
    (8, "kav"),
    (7, "okav"),
    (7, "kav"),
    (6, "khv"),
    (6, "kav"),
    (5, "okhv"),
    (5, "kav"),
    (5, "kav"),
)
BACK_CLEFT = (
    (4, "okav"),
    (4, "kav"),
    (4, "kav"),
    (3, "okav"),
    (3, "khv"),
    (3, "kav"),
    (3, "kav"),
    (4, "okav"),
    (4, "kav"),
    (4, "kav"),
    (5, "khv"),
    (5, "kav"),
    (5, "kav"),
    (6, "okav"),
    (7, "khv"),
    (7, "kav"),
    (7, "kav"),
    (8, "kav"),
    (8, "okav"),
    (9, "khv"),
    (9, "kav"),
    (10, "kav"),
    (10, "kav"),
    (11, "okav"),
    (11, "kav"),
    (11, "khv"),
)
FORKS = {
    "Север": (4, 22, """..vk.
.kav.
kav..
kav..
ka...
kv..."""),
    "Восток": (5, 20, """..vka.
..kav.
.kav..
.kav..
kav...
kv...."""),
    "Юг": (6, 21, """.okv..
..kav.
...khv
...kav
....ka
....ka
....kv"""),
    "Запад": (8, 22, """okv...
.kav..
..kav.
...kav
....ka
....kv"""),
}
# Short shoulders of fractured stone, independently painted.
CUTS = {
    "Север": (10, 5, """kk..
.kk.
..3k
...3"""),
    "Восток": (2, 18, """..kk.
.kk3.
k3...
3...."""),
    "Юг": (3, 8, """k...
k3..
.k3.
..3.
...."""),
    "Запад": (10, 21, """..k.
.kk.
.k3.
k3.."""),
}

# The top and base are cuts from the same stone, with a brighter brushed lip.
MASONRY = (
    """
0344444334433330
0143333323333310
0133322222333310
0133222222233210
0133222222233210
0122222222222210
012222kk22222210
0122222k32222210
0122222233222210
0122222222233210
0122223222333210
0122334323333210
0122333333332210
0112233222222210
0111122222221110
0011112222211100
""",
    """
0343334444333210
0133323333333310
0133223333333210
0123222333333210
0123222233333210
0123222222233210
0122222222222210
0122222222222220
0122222222222220
0122222233322220
0122222334332220
0122333333322220
0122333333322210
0122222332222210
0112222222222110
0011122222111100
""",
    """
0344333344443210
0133332333333210
0133322333333210
0123222233333210
0122222223332210
0122222222232210
0122233222222210
0122334222222210
0122233222222210
0122222222222210
0122222222233210
0122222233333210
0122222334433210
0122222333332210
0111222233322110
0011112222211100
""",
    """
0344443333433320
0133333223333320
0133322222333320
0133322222233220
0123322222233220
0123322222222220
0123222222222220
0122222222222220
0122222233222220
0122222334322220
0122222333322220
0122222223022220
0122222222203220
0122222222223320
0112222222222210
0011122222111100
""",
)

# An upright 4×6 crystal has four separate, contrasted facets. The bright
# stripe steps where a facet turns; no two panels share the same pixel grid.
FACETS = (
    """cdec
cdec
cded
bcdd
bcdb
bbcb""",
    """deff
deff
cdef
cdee
bcde
bccd""",
    """dedd
deed
cdef
cdee
bcdd
bccb""",
    """cdef
cdef
cded
bced
bcdd
bccb""",
)
TOP = """
cdef
ddef
ddee
cded
"""
BOTTOM = """
bbbc
bbcc
bccc
bbcb
"""


def grid(text, dimensions):
    rows = text.strip().splitlines()
    assert (len(rows[0]), len(rows)) == dimensions
    assert all(len(row) == dimensions[0] for row in rows)
    return [list(row) for row in rows]


def put(rows, x, y, patch):
    for dy, row in enumerate(patch.strip().splitlines()):
        for dx, pixel in enumerate(row):
            assert 0 <= y + dy < len(rows) and 0 <= x + dx < len(rows[y + dy])
            if pixel != ".":
                rows[y + dy][x + dx] = pixel


def raster(rows):
    width, height = len(rows[0]), len(rows)
    color = Image.new("RGBA", (width, height))
    light = Image.new("RGBA", (width, height))
    for y, row in enumerate(rows):
        for x, pixel in enumerate(row):
            if pixel == ".":
                continue
            rgb = bytes.fromhex(PALETTE[pixel][1:])
            color.putpixel((x, y), (*rgb, 255))
            if pixel in EMISSION:
                value, alpha = EMISSION[pixel]
                light.putpixel((x, y), (*bytes.fromhex(value[1:]), alpha))
    return color, light


def paint_faces():
    color_atlas = Image.new("RGBA", (64, 32))
    glow_atlas = Image.new("RGBA", (64, 128))
    diamond = DIAMOND.strip().splitlines()
    routes = (BACK_CLEFT, SIDE_E_CLEFT, FRONT_CLEFT, SIDE_W_CLEFT)
    start = {"Север": 3, "Восток": 4, "Юг": 3, "Запад": 4}
    glyph = {"Север": 5, "Восток": 2, "Юг": 2, "Запад": 6}
    for side, (name, text) in enumerate(FACES.items()):
        rows = grid(text, (16, 32))
        put(rows, *CUTS[name])
        for y, (x, patch) in enumerate(routes[side], start=start[name]):
            put(rows, x, y, patch)
        put(rows, *FORKS[name])
        put(rows, glyph[name], 6, DIAMOND)
        color, light = raster(rows)
        color_atlas.paste(color, (side * 16, 0))
        for y in range(32):
            for x in range(16):
                red, green, blue, alpha = light.getpixel((x, y))
                if not alpha:
                    continue
                dx, dy = x - glyph[name], y - 6
                if 0 <= dy < len(diamond) and 0 <= dx < len(diamond[dy]) and diamond[dy][dx] in EMISSION:
                    glow_atlas.putpixel((side * 16 + x, y + 64), (red, green, blue, alpha))
                else:
                    glow_atlas.putpixel((side * 16 + x, y), (red, green, blue, round(alpha * .74)))
                    glow_atlas.putpixel((side * 16 + x, y + 32), (red, green, blue, alpha))
    return color_atlas, glow_atlas


def paint_masonry():
    atlas = Image.new("RGBA", (32, 32))
    for i, text in enumerate(MASONRY):
        tile, _ = raster(grid(text, (16, 16)))
        atlas.paste(tile, (i % 2 * 16, i // 2 * 16))
    return atlas


def paint_crystal():
    rows = [list("." * 32) for _ in range(32)]
    for side, face in enumerate(FACETS):
        assert all(len(row) == 4 for row in face.splitlines())
        put(rows, side * 4, 4, face)
    put(rows, 4, 0, TOP)
    put(rows, 8, 0, BOTTOM)
    color, light = raster(rows)
    return color, light
