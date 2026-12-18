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


def blighted(name, colors, density):
    """Layer broken edges and dark, branching seams over the original weave."""
    result = Image.new('RGB', cloth.size)
    for i, (base, target) in enumerate(zip(palette, colors, strict=True)):
        x0, y0 = i % 4 * 64, i // 4 * 32
        original = bytes.fromhex(base)
        stained = bytes.fromhex(target)
        rand = Random(874 + i)
        for x in range(64):
            for y in range(32):
                xy = x0 + x, y0 + y
                grain = cloth.getpixel(xy)[0] - original[0]
                result.putpixel(xy, tuple(max(0, c + grain) for c in stained))
        if i in (0, 15):
            continue
        for _ in range(density):
            x, y = rand.randrange(64), rand.randrange(32)
            direction = rand.choice([-1, 1])
            for step in range(rand.randint(3, 10)):
                if not 1 <= x < 63 or y >= 32:
                    break
                xy = x0 + x, y0 + y
                result.putpixel(xy, (19, 19, 25) if step % 4 else (36, 32, 42))
                if rand.random() < .42:
                    edge = (126, 142, 132) if rand.random() < .18 else (78, 75, 78)
                    result.putpixel((xy[0]+1, xy[1]), edge)
                x += rand.choice((0, 0, direction, -direction))
                y += 1
    result.save(out / ('sensitive_' + name + '.png'))


blighted('tainted', (
    '100f14', '2d2931', '512c3b', '543f3b', '78675b', 'a0896d', '4c4947', '432933',
    '292833', '43414a', '736d68', '96734e', '613045', '654a3c', '34323d', '191c1b',
), 30)
blighted('warped', (
    '0b0c10', '221f29', '442238', '422f35', '665858', '968275', '393740', '381e2a',
    '211f2b', '34303f', '635d68', '83604b', '522239', '52383b', '2a2534', '191c1b',
), 64)
