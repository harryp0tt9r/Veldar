"""Bake 64x32 material swatches in SensitiveMesh order, plus the additive eye mask."""
from pathlib import Path
from random import Random
from PIL import Image

out = Path(__file__).resolve().parents[1] / 'src/main/resources/assets/veldar/textures/entity'
out.mkdir(parents=True, exist_ok=True)
rng = Random(540)
cloth = Image.new('RGB', (256, 128))
ether = Image.new('RGBA', cloth.size)
palette = (
    '161317', '342e31', '514247', '69564a',  # hollow, shadow, plum, leather
    '847062', 'a18c76', '605646', '503635',  # linen, hem, wool, apron
    '392f30', '52484a', '807066', 'b09a7b',  # iron, plate, steel, brass
    '61444c', '786047', '433e3f', '191c1b',  # shawl, wood, slate, ether
)
for i, color in enumerate(palette):
    rgb = bytes.fromhex(color)
    x0, y0 = i % 4 * 64, i // 4 * 32
    for x in range(64):
        stripe = rng.randrange(-6, 7)
        for y in range(32):
            grain = stripe + rng.randrange(-10, 11)
            if i in (8, 9, 10, 11, 14) and y % 6 == 0:
                grain += 14
            if i in (0, 15):
                grain //= 3
            cloth.putpixel((x0+x, y0+y), tuple(c + grain for c in rgb))
            if i == 15:
                ether.putpixel((x0+x, y0+y), (248+grain, 250+grain, 248+grain, 255))
cloth.save(out / 'sensitive.png')
ether.save(out / 'sensitive_ether.png')
