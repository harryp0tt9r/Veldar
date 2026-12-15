"""Authoring source for the base obelisk. The seven variant assets use gen_obelisk_art.py.

The four shaft panels are North, East, South, West at 16 texels per block.
Their emissive atlas stacks the fissure, moving core, glyph and bounce layers.
"""
import json

from PIL import Image, ImageDraw

from gen_obelisk_art import ASSETS, block, element, rgb, write_model

from obelisk_base_texture import paint_crystal, paint_faces, paint_masonry


OLIVE = rgb("465514")
ACID = rgb("91b62a")
HOT = rgb("d0ff39")

# Dark contact bands are painted into the two main sections and the inset joint.
BODY = (
    ((1, 2, 1), (15, 15, 15)),
    ((2, 15, 2), (14, 16, 14)),
    ((1, 16, 1), (15, 28, 15)),
)
FOOT = (
    ((1, 0, 1), (15, 2, 15)),
    ((0, 0, 11), (4, 4, 16)),
    ((10, 0, 12), (16, 3, 16)),
    ((0, 0, 0), (4, 3, 5)),
)
CROWN = (
    ((2, 28, 2), (5, 31, 5)),
    ((11, 28, 2), (14, 32, 5)),
    ((2, 28, 11), (5, 30, 14)),
    ((11, 28, 11), (14, 29, 14)),
)


def ground_atlas():
    image = Image.new("RGBA", (64, 64))
    draw = ImageDraw.Draw(image)
    paths = (((23, 35), (21, 39), (17, 40), (15, 44), (10, 46), (7, 50)),
             ((41, 34), (43, 39), (46, 40), (48, 44), (54, 45), (56, 47)),
             ((30, 24), (30, 21), (27, 18), (27, 14), (23, 10)))
    for i, line in enumerate(paths):
        draw.line(line, fill=(*OLIVE, 110), width=3)
        draw.line(line, fill=(*ACID, 203), width=1)
        x, y = line[2]
        draw.line(((x, y), (x + 3, y + 1), (x + 4, y + 4)), fill=(*ACID, 142))
        if i == 0:
            draw.point((x, y), fill=(*HOT, 225))
    return image


def write_base():
    dest = ASSETS / "textures/block/obelisk/base"
    shaft, glow = paint_faces()
    core, core_light = paint_crystal()
    for name, texture in (("shaft", shaft), ("masonry", paint_masonry()), ("glow", glow),
                          ("core", core), ("core_light", core_light), ("ground", ground_atlas())):
        texture.save(dest / f"{name}.png")

    parts = [block(a, b, "shaft") for a, b in BODY]
    parts += [block(a, b) for a, b in FOOT + CROWN]
    for name, half in (("lower", 0), ("upper", 16)):
        entries = []
        for a, b, tex in parts:
            cut = element((a, b, tex), half)
            if cut is None:
                continue
            if tex == "masonry" and "up" in cut["faces"]:
                # The top of a chipped cuboid deliberately samples the brushed rim.
                variant = int(a[0] + a[2]) % 4
                u, v = variant % 2 * 8, variant // 2 * 8
                cut["faces"]["up"]["uv"] = [u, v, u + min(7, b[0] - a[0]), v + min(7, b[2] - a[2])]
            entries.append("    " + json.dumps(cut))
        materials = {key: f"veldar_graves:block/obelisk/base/{key}" for key in ("shaft", "masonry")}
        target = ASSETS / "models/block/obelisk" / f"base_{name}.json"
        write_model(target, materials, ",\n".join(entries))


if __name__ == "__main__":
    write_base()
