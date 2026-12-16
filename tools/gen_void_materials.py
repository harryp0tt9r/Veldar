"""Texture tiles and one-pixel inscriptions for the six Void obelisks."""
from math import atan2, hypot, sin
from random import Random

from PIL import Image

STONE = ['111217', '202127', '2c2d33', '37383e', '414248', '4a4b51', '55565b', '64656a', '747579']
WOOD = ['110f10', '201c1c', '302826', '403632', '4d413a', '584a41', '645348', '796453', '927a61']


def atlas():
    """Use one texel per modelling unit. Low-contrast strata leave space for the black seals."""
    image = Image.new('RGB', (64, 64))
    rects = {}
    for name, x, y, w, h, level in [
        ('basalt', 0, 0, 24, 32, 5), ('gash', 24, 0, 16, 32, 4), ('bark', 40, 0, 12, 32, 4),
        ('ash', 52, 0, 12, 16, 7), ('chip', 52, 16, 12, 16, 5), ('strata', 0, 32, 32, 24, 4),
        ('seal', 0, 56, 32, 3, 3), ('rim', 32, 32, 32, 2, 6), ('iron', 32, 38, 32, 2, 3),
        ('jet', 32, 44, 32, 20, 0)
    ]:
        rng = Random(name)
        palette = [tuple(bytes.fromhex(rgb)) for rgb in (WOOD if name == 'bark' else STONE)]
        rects[name] = [x, y, x+w, y+h]
        for v in range(h):
            for u in range(w):
                band = ((v//3)*11 + ((u+v//3)//4)*7) % 3 - 1
                if name == 'bark':
                    band = (u*7 + v//7) % 5 - 2
                value = level + band + rng.choice([0,0,0,0,-1,1])
                if v == 0:
                    value += 1
                if name == 'strata' and v % 5 == 4:
                    value = 2
                if name == 'gash' and u == (4 + (v//2) % 3 - v//6) % w:
                    value = 1
                if name == 'seal':
                    value = (5, 1, 2, 5)[(u+v//2)%4] if v == 1 else (4 if v == 0 else 2)
                if name == 'iron':
                    value = 2 if v == 1 else 3
                if name == 'rim':
                    value = 5 + (v == 0) + (u % 7 == 0)
                if name == 'jet':
                    value = 0
                image.putpixel((x+u,y+v), palette[max(0,min(value,8))])
    return image, rects


# Six original cutouts at the native block pixel scale, in the same order as FORMS.
SIGNS = [
    ['...##...', '..+##:..', '.+####:.', '.###*##.', '+##*####', ':##**##:', ':###*##:', '.###:#+.', '.:###+..', '..:##...', '...##...'],
    ['#.......#', '##.....+#', '.+#...+#.', '.:+###:#.', '..+##+#..', '..:#*#...', '...*###..',
     '..#**+#..', '..##+#...', '...+#....', '..:+#....', '..##.....', '..#......', '..:......'],
    ['...++...', '..+##+..', '.:####:.', '########', '#*####*#', '##*##*##', '.#:##:#.', '.:####:.', '..:##:..', '...::...'],
    ['....::##..', '..:+###:..', '.+#######.', '.##**+###:', '###*##+##+', ':+####+##*', '.+###+###.',
     '.:*#####:.', '..:+##+:..', '...#:.....'],
    ['..+*+..', '.+###:.', '+#####:', '#+*#*+#', ':#####+', '.:###+.', '..::+..'],
    ['......###', '...###++#', '.##+**#..', '.::##....', '.....###.', '..###++#.', '#++**##..',
     '####.....', '....####.', '.##+*+#..', '.::##....']
]


def signs(active):
    image = Image.new('RGBA', (64, 32))
    colors = ['060609', '64646a', 'b5b5b4', 'fafaf6'] if active else ['0e0e11', '1b1b21', '383940', '666669']
    ink = {c: tuple(bytes.fromhex(value+'ff')) for c,value in zip('#:+*', colors)}
    for i, rows in enumerate(SIGNS):
        for y, line in enumerate(rows):
            for x, c in enumerate(line):
                if c != '.':
                    image.putpixel((i%4*16+x,i//4*16+y), ink[c])
    return image


def shroud():
    """The breathing shadow below the foot has an irregular, torn edge."""
    img = Image.new('RGBA', (32,32))
    for x in range(32):
        for y in range(32):
            u, v = x - 15.5, y - 15.5
            r, a = hypot(u,v), atan2(v,u)
            edge = 12 + 2 * sin(a*4 + .54*r) + sin(a*7)
            opacity = max(0, min(1, (edge-r)/5))
            img.putpixel((x,y), (5,5,8,round(174*opacity)))
    return img


def knot():
    """Three hooked ribbons of ink. The seal remains visible through the open centre."""
    img = Image.new('RGBA', (32,32))
    for x in range(32):
        for y in range(32):
            u, v = x - 15.5, y - 15.5
            r, a = hypot(u,v), atan2(v,u)
            if not 7 <= r < 15:
                continue
            hook = sin(3*a + r*.82)
            body = max(0, 11.3-r)
            wisp = max(0, hook-.22) * (15-r)
            opacity = min(1, body*.2 + wisp*.42)
            if opacity > .08:
                img.putpixel((x,y), (4,4,8,round(220*opacity)))
    return img
