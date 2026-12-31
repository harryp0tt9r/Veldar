#!/usr/bin/env python3
"""Bake original water spirit skins and additive masks for WaterMasterRig with Pillow."""
from pathlib import Path
from random import Random

from PIL import Image, ImageColor

DEST = Path(__file__).resolve().parents[1] / "src/main/resources/assets/veldar/textures/entity/masters"

# Shadow, scales, bronze, gilt, fire, wood, ivory, leather, mask, coat,
# skirt, ribbons, hood, sleeves, fins, light, back panel, string.
PALETTES = {
    "snake_tongue": "182523 386e51 94703a e4af57 bafa67 875337 efdfb0 4c3025 "
                    "172621 265649 193f39 80af49 467742 316249 2d6650 fff8be 2f5640 b3d875",
    "lodestar": "20172e 5e5296 a25a35 f1bf66 ffba58 763c32 f6e4bc 533441 "
                "201b38 403966 312a53 9672cc 6a5294 4c4683 473c72 fff3d8 302b5c fffbde",
}


def bake(name, colors):
    snake = name == "snake_tongue"
    palette = [ImageColor.getrgb("#" + c) for c in colors.split()]
    rng = Random(98)
    skin = Image.new("RGBA", (128, 128))
    glow = Image.new("RGBA", skin.size)

    def pixel(tile, x, y, dye, value=1, emission=0):
        pos = tile % 4 * 32 + x, tile // 4 * 24 + y
        assert 0 <= x < 32 and 0 <= y < 24
        rgb = tuple(min(255, round(v * value)) for v in palette[dye])
        skin.putpixel(pos, (*rgb, 255))
        if emission:
            glow.putpixel(pos, (*[round(c * emission) for c in rgb], 255))

    for tile in range(len(palette)):
        for y in range(24):
            for x in range(32):
                value = rng.uniform(.91, 1.07)
                if tile in (1, 12, 14):
                    # Overlap scalloped rows, offsetting the next course by two pixels.
                    k = (x + (y // 3) * 2) % 4
                    value *= ((1.24, 1.08, 1.09, .91), (.72, 1, .95, .66),
                              (.61, .75, .68, .59))[y % 3][k]
                elif tile in (2, 3, 6):
                    value *= (1.24, 1.06, .94, .79, .89, 1.09)[(x + 2*y) % 6]
                elif tile == 5:
                    value *= (1.2, 1, .73, .92)[(x + y // 2 * 2) % 4]
                elif tile in (7, 9, 10, 11, 13, 16):
                    value *= (1.16, 1, .97, .78, .92)[x % 5]
                elif tile == 4:
                    value *= (1.08, 1, .95, .9, 1)[y % 5]
                pixel(tile, x, y, tile, value, {4: .86, 15: 1, 17: .52}.get(tile, 0))

    # North faces begin at (depth, depth). The archer's split chevrons continue
    # onto the fins, while the guide wears a chart of the four cardinal points.
    for s in (-1, 1):
        for i in range(3):
            pixel(8, 10 + s * (3-i), 11+i, 2 if snake else 3)
            pixel(12, 11 + (s > 0) + s*i, 9 - i//2, 3)
        for i in range(9):
            x = 8 + (s > 0) + s * abs(3 - i % 6)
            pixel(9, x, 6+i, 2 if i % 3 else 3)
        for i in range(4):
            pixel(14, 4 + s * (i % 3), 4+i, 3)
            pixel(14, 4 + s * (2-i % 3), 7+i, 3)
    for i in range(6):
        pixel(14, 4, 5+i, 4, 1, .88)
    for tile, width, depth, height in ((10, 4, 4, 8 if snake else 11), (11, 2, 1, 10),
                                        (13, 4, 4, 8), (16, 10, 1, 21)):
        for x in range(2*(width+depth)):
            pixel(tile, x, depth+height-1, 2)
            pixel(tile, x, depth+height-2, 3 if x % 4 in (1, 2) else 2)
            if (x + depth) % 4 in (1, 2):
                pixel(tile, x, depth+height-3, 1)
    # A two-sided constellation, visible from the chest as well as behind the spirit.
    for offset in (1, 12):
        for x in range(10):
            for y in range(18):
                dx, dy = abs(x - 4.5), abs(y - 8)
                if dx == 4.5 or dx + dy == 4.5:
                    pixel(16, offset+x, y+1, 2 if dx == 4.5 else 3)
                elif dx == .5 and dy <= 6 or dy == 0 and dx <= 3.5:
                    pixel(16, offset+x, y+1, 15, 1, .65)
                elif rng.random() < .08:
                    pixel(16, offset+x, y+1, 11)
    skin.save(DEST / f"{name}.png")
    glow.save(DEST / f"{name}_light.png")


if __name__ == "__main__":
    for key, palette in PALETTES.items():
        bake(key, palette)
