"""Author the 16px Void tiles and refresh the texture library of the Blockbench scene."""
from base64 import b64encode
from copy import deepcopy
import json
from pathlib import Path
from random import Random
from uuid import NAMESPACE_URL, uuid5

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / 'src/main/resources/assets/veldar/textures/block/void'
SCENE = ROOT / 'art/void-review/blockbench/terrain-necrosis.bbmodel'
STAGES = ('flecked', 'inked', 'eroded')


def ramps(*rows):
    return [['#' + token for token in row.split()] for row in rows]


# Shared values across a block edge keep the side of the sod attached to its top.
TURF = ramps(
    '343927 545732 6a6d3e 7b8048 8c9051 999c5b aaac6c b7b473',
    '393631 534e42 645f4c 746f57 827c63 90886b 9e9779 aba385',
    '363338 4d494b 605c5a 706b66 7b756d 868076 938b7e a09788')
DIRT = ramps(
    '31251d 483224 5a4030 6b4e39 805f44 926f50 a88561 b59678',
    '322422 483932 594539 695343 775f4e 846d5b 927d68 9e876f',
    '30272a 443837 534441 604f49 6c5c54 77695e 877668 968675')
LEAF = ramps(
    '202519 313e1c 465229 566432 697a3c 809045 949e57 b0b56c',
    '18191b 282a24 393c31 494d3f 595f4a 6c725a 81856b 969980',
    '0e0f13 191a20 28292e 36363d 45454b 56565c 6b6a6d 898787')
BARK = ramps(
    '211c17 30271e 423425 50402e 605039 715e41 867052 968265',
    '161416 241e19 352c26 423932 52463a 635744 766856 8c7b6a',
    '08090d 151419 242126 312e31 403b3d 51484a 665d5a 766d67')
GRASS = ramps(
    '37381e 4b5328 636833 787d3b 8e9148 a5a856 bdc06c cccc81',
    '262425 393730 504d3a 676345 817955 9a916b b2a681 c7b995',
    '111115 211e24 332f36 484247 5e585b 766f70 99928d b4aea4')
ROCK = ramps(
    '252628 424347 585957 676864 797976 878784 999993 a1a29b',
    '18181d 303036 45454a 55555a 626365 757577 898886 9e9e9b',
    '28272b 39383c 49494e 56565b 626166 6e6f73 7d7d82 8d8c90')
INK = ('#393726', '#262328', '#111116')


def field(rng, palette, size=3):
    """Tileable clusters of close values, with sparse single-texel chips."""
    im = Image.new('RGBA', (16, 16), palette[4])
    for _ in range(95):
        x, y = rng.randrange(16), rng.randrange(16)
        tone = rng.choice((2, 3, 3, 4, 4, 4, 5, 5, 6))
        w, h = rng.randint(1, size), rng.randint(1, size)
        for j in range(h):
            for i in range(w):
                if rng.random() < .86:
                    im.putpixel(((x+i) % 16, (y+j) % 16), rgb(palette[tone]))
    return im


def rgb(token):
    return tuple(bytes.fromhex(token[1:])) + (255,)


def fault(im, rng, stage, palette, count):
    """Broken seams with a chip along one lip. Avoid stamping a mark at each tile centre."""
    for i in range(count):
        x, y = rng.randrange(16), rng.randrange(16)
        dx = rng.choice((-1, 1))
        for j in range(rng.randint(3, 6) + 2 * stage):
            if rng.random() < .6:
                im.putpixel((x, (y+1) % 16), rgb(palette[5]))
            im.putpixel((x, y), rgb(INK[stage] if j % 5 else palette[1]))
            if stage == 2 and j % 4 == 2:
                im.putpixel((x, (y-1) % 16), rgb(palette[1]))
            if rng.random() < .38:
                y = (y + rng.choice([-1, 1])) % 16
            x = (x + dx) % 16


def weather(im, rng, stage, palette):
    """Leave short, low-contrast seams in the ash. Reserve black ink for the obelisk."""
    if stage == 0:
        return
    x, y = rng.randrange(16), rng.randrange(16)
    dx = rng.choice((-1, 1))
    for step in range(rng.randint(2, 3) + 2 * (stage - 1)):
        tone = 1 if stage == 2 and step in (1, 2) else 2
        im.putpixel((x, y), rgb(palette[tone]))
        if step == 1:
            im.putpixel((x, (y+1) % 16), rgb(palette[5]))
        x = (x + dx) % 16
        if rng.random() < .55:
            y = (y + 1) % 16


def ground(kind, stage, rng):
    rock = kind == 'rock'
    turf = kind.startswith('turf')
    soil = ROCK[stage] if rock else DIRT[stage]
    im = field(rng, soil, 5 if rock else 3 if kind != 'soil_silt' else 4)
    draw = ImageDraw.Draw(im)
    if rock:
        for i in range(5):
            x, y = rng.randrange(14), rng.randrange(15)
            draw.line((x,y,x+2,y), soil[3])
        weather(im, rng, stage, soil)
        return im
    for _ in range(7 if kind == 'soil_clods' else 3):
        x, y = rng.randrange(15), rng.randrange(15)
        draw.line((x,y,x+1,y), ROCK[stage][rng.choice((2, 4, 5))])
        draw.point((x,y+1), soil[2])
    if not turf:
        if kind.endswith('roots'):
            for y in (3, 11):
                draw.line([(0,y),(4,y-1),(7,y+2),(10,y+2),(14,y+4)], soil[6])
                draw.line([(4,y),(4,y+2),(2,y+3)], soil[2])
        weather(im, rng, stage, soil)
        return im

    sod = TURF[stage]
    top = field(rng, sod, 2)
    for _ in range(20):
        x, y = rng.randrange(16), rng.randrange(16)
        top.putpixel((x,y), rgb(sod[rng.choice([2,3,5,6])]))
    if 'side' in kind:
        for x in range(16):
            h = 3 + rng.choice([0,0,1,1,2,3]) - int('sparse' in kind)
            for y in range(h):
                im.putpixel((x,y), top.getpixel((x,y)))
            draw.point((x,h), soil[2])
            if rng.random() < .22:
                draw.line((x,h,x,h+2+stage), sod[2])
        weather(im, rng, stage, soil)
        return im

    draw = ImageDraw.Draw(top)
    for i in range(4 if 'sparse' in kind else 1):
        x, y = rng.randrange(15), rng.randrange(15)
        for dx,dy in [(0,0),(1,0),(1,1),(-1,0)]:
            top.putpixel(((x+dx)%16,(y+dy)%16), im.getpixel(((x+dx)%16,(y+dy)%16)))
    for _ in range(10 if 'matted' in kind else 4):
        x, y = rng.randrange(16), rng.randrange(16)
        draw.line((x,y,x+1,y), sod[rng.choice((3,5,6))])
    if 'rooted' in kind:
        draw.line([(0,9),(4,9),(7,6),(8,6),(10,4),(15,4)], sod[2])
        draw.line([(8,6),(11,8),(13,8)], sod[6])
    weather(top, rng, stage, sod)
    return top


def timber(end, stage, rng):
    bark = BARK[stage]
    im = Image.new('RGBA', (16,16))
    draw = ImageDraw.Draw(im)
    if end:
        p = DIRT[stage]
        for y in range(16):
            for x in range(16):
                d = min(x,y,15-x,15-y)
                val = [2,4,6,5,4,6,5,3][d] + rng.choice((0,0,0,-1,1))
                draw.point((x,y), (bark if d <= 1 else p)[val])
        draw.line([(4,0),(4,3),(6,5),(6,7)], INK[stage])
        fault(im,rng,stage,p,stage)
        return im
    for x, base in enumerate([3,4,2,3,5,4,3,2,4,5,3,2,2,4,5,3]):
        y = 0
        while y < 16:
            h = rng.randint(2,7)
            draw.line((x,y,x,y+h), bark[base + rng.choice((-1,0,0,1))])
            y += h
    for n in range(stage+1):
        x = (3,11,7)[n]
        y = rng.randrange(4)
        draw.line([(x,y),(x,y+4),(x+1,y+5),(x+1,y+8),(x,y+9),(x,y+12)], INK[stage])
        draw.line((x+2,y+5,x+2,y+7), bark[5])
        if stage:
            draw.line((x,y+4,x,y+8), bark[0])
            draw.line([(x,y+7),(x-2,y+9),(x-2,y+11)], bark[1])
    return im


def canopy(kind, stage, rng):
    p = LEAF[stage]
    im = Image.new('RGBA', (16,16))
    # Overlapping small leaf sprays break up the cube contour without a uniform noise mask.
    sprays = ((0,0),(1,0),(2,0),(0,1),(1,1),(2,1),(1,2))
    if 'sprigs' in kind:
        sprays = ((0,0),(1,1),(1,0),(2,1),(3,2),(2,2),(3,3))
    elif 'rosettes' in kind:
        sprays = ((0,1),(1,1),(1,0),(2,1),(1,2),(2,2),(3,1))
    elif 'ragged' in kind:
        sprays = ((0,0),(1,0),(0,1),(1,2),(1,1),(2,2),(2,3))
    for _ in range((75,59,43)[stage]):
        x,y = rng.randrange(16), rng.randrange(16)
        val = rng.randint(2,5)
        sign = rng.choice([-1,1])
        for u,v in sprays:
            tone = val + (v == 0) - (v > 1)
            im.putpixel(((x+u*sign)%16, (y+v)%16), rgb(p[tone]))
    for _ in range(3+stage):
        x,y = rng.randrange(16), rng.randrange(16)
        for u,v in [(0,0),(0,1),(1,2),(2,3),(1,3),(1,4)]:
            im.putpixel(((x+u)%16, (y+v)%16), rgb(BARK[stage][2]))
    return im


def plant(kind, stage, rng):
    im = Image.new('RGBA', (16,16))
    d = ImageDraw.Draw(im)
    p = GRASS[stage]

    def bloom(x,y):
        for dx,dy in [(-1,0),(0,-1),(1,-1),(2,0),(1,1),(0,1)]:
            d.point((x+dx,y+dy), p[7 if dy < 1 else 5])
        d.line((x,y,x+1,y), INK[stage])

    if kind.startswith('plant'):
        for i in range(9 if kind.endswith('tuft') else 7):
            x = 2+i*12//8+rng.randrange(2)
            h = rng.randint(6,12) - stage - (2 if 'broken' in kind else 0)
            turn = -1 if x <= 7 else 1
            d.line([(x,15),(x,15-h//2),(x+turn,14-h//2),(x+turn,15-h)], p[3+i%3])
            d.line((x,15,x,13), p[1+i%2])
            d.point((x+turn,15-h), p[5+i%2])
            if i%3 == 1:
                d.point((x+2*turn,16-h), p[5])
    elif kind.startswith('shrub'):
        height = 8 if 'low' in kind else 12
        for i in range(5):
            x = 2+i*3
            y = 15-height+abs(i-2)+rng.randint(0,2)
            d.line([(7,15),(7+i-2,12),(x, y+2),(x,y)], p[2])
            if 'bare' in kind:
                d.line((x,y+3,x+2,y+1), p[4])
                continue
            for j in range(4):
                u, v = x+rng.randint(-2,1), min(14, y+j*2+rng.randrange(2))
                tone = rng.randint(3,5)
                d.line((u,v,u+2,v),p[tone-1])
                d.line((u,v-1,u+1,v-1),p[tone])
                d.point((u+rng.randrange(2),v-2),p[tone+1])
            if 'seeded' in kind:
                d.line((x,y,x+1,y),INK[stage])
                d.point((x,y-1), p[7])
    elif kind.endswith('disk'):
        d.ellipse((2,2,13,13),p[5])
        for i in range(3,13,3):
            d.line((i,4,i,11),p[7])
            d.line((4,i,11,i),p[6])
        d.ellipse((5,5,10,10), INK[stage])
        d.point((6,6),p[4])
    else:
        d.line([(7,15),(7,10),(8,9),(8,6)],p[3])
        d.line([(7,12),(4,9),(2,9)],p[5])
        d.line([(7,13),(10,10),(12,10)],p[4])
        d.line((3,10,5,10),p[4])
        d.line((9,12,11,12),p[6])
        if kind.endswith('stem'):
            d.line((8,6,8,0),p[4])
            d.line([(8,6),(11,3),(13,3)],p[5])
        elif kind.endswith('cluster'):
            d.line([(5,5),(8,7),(11,5)],p[4])
            for x,y in [(4,5),(8,3),(11,5)]:
                bloom(x,y)
        elif kind.endswith('bell'):
            d.line([(8,6),(10,4),(12,5)],p[4])
            d.rectangle((11,5,13,7),p[6])
            d.line((10,8,14,8),p[5])
            d.point((12,8),INK[stage])
        else:
            d.line([(8,6),(7,4),(5,4)],p[4])
            bloom(5,5)
    return im


def paint(name, stage):
    # Seed by variant so the cracks spread without reshuffling every blade during cleansing.
    rng = Random(name)
    if name in ('bark','log_end'):
        return timber(name == 'log_end',stage,rng)
    if name.startswith('leaves'):
        return canopy(name,stage,rng)
    if name.startswith(('plant','shrub','flower')):
        return plant(name,stage,rng)
    return ground(name,stage,rng)


def generate():
    scene = json.loads(SCENE.read_text())
    textures = {t['name']:t for t in scene['textures']}
    # Add the stone samples to the empty last cells of the existing editable display.
    for index,stage in enumerate(STAGES):
        name = f'rock_{stage}'
        if name+'.png' in textures:
            continue
        texture = deepcopy(textures[f'soil_{stage}.png'])
        texture.update(id=name,name=name+'.png',uuid=str(uuid5(NAMESPACE_URL,'veldar/texture/'+name)))
        cube = deepcopy(next(e for e in scene['elements'] if e['name'] == 'Комья'
                             and e['uuid'] in scene['outliner'][index]['children']))
        cube.update(name='Камень',uuid=str(uuid5(NAMESPACE_URL,'veldar/cube/'+name)))
        for face in cube['faces'].values():
            face['texture'] = len(scene['textures'])
        for point in ('from','to'):
            cube[point][0] += 120
        scene['elements'].append(cube)
        scene['outliner'][index]['children'].append(cube['uuid'])
        scene['textures'].append(texture)
        textures[texture['name']] = texture
    assert len(textures) == 93
    for name,entry in textures.items():
        stem,stage = name[:-4].rsplit('_',1)
        tile = paint(stem, STAGES.index(stage))
        tile.save(DEST / name)
        entry['source'] = 'data:image/png;base64,' + b64encode((DEST/name).read_bytes()).decode()
    SCENE.write_text(json.dumps(scene,ensure_ascii=False,separators=(',',':'))+'\n')


if __name__ == '__main__':
    generate()
