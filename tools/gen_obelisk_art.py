"""Rebuild the editable Void models and the two Minecraft halves. Requires Pillow."""
from base64 import b64encode
from pathlib import Path
from uuid import NAMESPACE_URL, uuid5
import json

from gen_void_materials import SIGNS, atlas, knot, signs, shroud

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'veldar-graves/src/main/resources/assets/veldar_graves'
ART = ROOT / 'art/void-review/blockbench'
DIRECTIONS = ('north', 'east', 'south', 'west', 'up', 'down')
STONE, UV = atlas()
# File stem, name, horizontal centre, height, distance to front face, width, height of seal.
FORMS = {
    'root_cage': ('01-root-cage', 'Корневой зажим', 8, 19, 4.5, 8, 11),
    'split_crown': ('02-split-crown', 'Расколотая корона', 8, 17, 4, 9, 14),
    'boundary': ('03-forest-boundary', 'Межевой столб', 8, 19, 4.5, 8, 10),
    'fragments': ('04-void-fragments', 'Фрагменты распада', 8, 19, 2, 10, 10),
    'window': ('05-stone-window', 'Каменное окно', 8, 18, .25, 7, 7),
    'slabs': ('06-shifted-slabs', 'Сдвинутые плиты', 8, 17, 5, 9, 11)
}
LEGACY = dict(base='boundary', stone='slabs', overgrown='root_cage', dry='boundary',
              swamp='window', blood='split_crown', deep='fragments', split='split_crown')


def uid(key):
    return str(uuid5(NAMESPACE_URL, 'veldar/void/' + key))


class Monument:
    def __init__(self, form):
        self.form = form
        self.parts = []
        self.groups = []

    def group(self, name):
        self.groups.append(dict(name=name, origin=[8,16,8], uuid=uid(self.form+name), children=[]))

    def box(self, mat, x, y, z, width, height, depth, label=''):
        """Coordinates use the centre of the footprint and the bottom of the part."""
        low = [x-width/2, y, z-depth/2]
        high = [x+width/2, y+height, z+depth/2]
        assert all(0 <= a < b <= limit for a,b,limit in zip(low, high, (16,32,16))), (self.form, low, high)
        number = len(self.parts)
        faces = {}
        for side in DIRECTIONS:
            if mat == 'mask':
                i = list(FORMS).index(self.form)
                u, v = i%4 * 16, i//4 * 32
                faces[side] = dict(texture=1 if side in ('north','south') else None, uv=[u,v,u+width,v+height*2])
                continue
            cap = side in ('up','down')
            surface = 'basalt' if cap and mat in ('seal','rim','iron','gash') else mat
            x0,y0,x1,y1 = UV[surface]
            w = min(x1-x0, max(1,round(depth if side in ('east','west') else width)))
            h = min(y1-y0, max(1,round(depth if cap else height)))
            if surface == 'seal':
                h = y1-y0
            # Offset repeat tiles, preserving a sharp lip on the top of every dressed block.
            u = x0 + (number*7+DIRECTIONS.index(side)*3) % (x1-x0-w+1)
            faces[side] = dict(texture=0, uv=[u,y0,u+w,y0+h])
        key = uid(f'{self.form}/{number}')
        self.groups[-1]['children'].append(key)
        self.parts.append({'name':label or mat, 'type':'cube', 'uuid':key, 'from':low, 'to':high,
                           'origin':[x,y+height/2,z], 'box_uv':False, 'faces':faces})

    def layers(self, *rows):
        for mat,w,y,h,d in rows:
            self.box(mat,8,y,8,w,h,d)

    def ends(self, mat, x, y, z, w, h, d):
        for side in (z,16-z):
            self.box(mat,x,y,side,w,h,d)

    def foundation(self):
        self.group('01  Камни подножия')
        self.layers(('strata',16,0,2,16), ('iron',13,2,1,13), ('seal',14,3,2.5,14))
        for x in (2,14):
            self.ends('chip',x,2,2,3,2,3)

    def sign(self):
        self.group('05  Разлом')
        _,_,x,y,z,w,h = FORMS[self.form]
        glyph = SIGNS[list(FORMS).index(self.form)]
        assert len(glyph) == h and all(len(line) == w for line in glyph)
        self.box('mask',x,y-h/2,8,w,h,2*z+.0625,'Лик пустоты')

    def export(self, textures):
        stem, title, *_ = FORMS[self.form]
        model = dict(meta=dict(format_version='4.10',model_format='java_block',box_uv=False),
                     name=title, model_identifier=self.form, resolution=dict(width=64,height=64),
                     elements=self.parts, outliner=self.groups, textures=textures)
        (ART / (stem+'.bbmodel')).write_text(json.dumps(model,ensure_ascii=False,separators=(',',':'))+'\n')
        for suffix, base in [('lower',0),('upper',16)]:
            blocks = []
            for part in self.parts:
                a,b = part['from'].copy(),part['to'].copy()
                y0,y1 = a[1],b[1]
                lo,hi = max(y0,base),min(y1,base+16)
                if lo >= hi:
                    continue
                a[1],b[1] = lo-base,hi-base
                faces = {}
                for side,f in part['faces'].items():
                    if f['texture'] is None or (side=='up' and hi<y1) or (side=='down' and lo>y0):
                        continue
                    u,v,r,t = f['uv']
                    if side not in ('up','down'):
                        v,t = v+(y1-hi)*(t-v)/(y1-y0), v+(y1-lo)*(t-v)/(y1-y0)
                    faces[side] = dict(uv=[round(n/4,5) for n in (u,v,r,t)], texture='#'+str(f['texture']))
                blocks.append(json.dumps({'from':a,'to':b,'faces':faces},separators=(',',':')))
            path = ASSETS / f'models/block/void/{self.form}_{suffix}.json'
            path.write_text('{\n  "textures": {"particle":"#0","0":"veldar_graves:block/void/stone",'
                            '"1":"veldar_graves:block/void/seals"},\n  "elements": [\n    '
                            + ',\n    '.join(blocks) + '\n  ]\n}\n')


def roots(m):
    m.group('02  Зажатая стела')
    m.layers(('basalt',9,5.5,7,8), ('jet',8,12.5,1,8), ('basalt',10,13.5,12,9),
             ('iron',11,25.5,1,10), ('chip',9,26.5,2.5,8), ('basalt',6,29,1,6))
    m.group('03  Сплетённые корни')
    for sign in (-1,1):
        for reach,y,h,w in [(6,3,4,3),(5,7,4,3),(4,11,3,2.5),(5,14,5,2),
                            (6,19,5,2.5),(5,24,3,2.5),(4,27,3,2),(3,30,2,1.5)]:
            m.box('bark',8+sign*reach,y,8,w,h,5)
        for reach,y,h in [(5,3,4),(4,7,3),(3,10,2),(4,12,3),(5,15,6),(4,21,3),(3,24,2),(2,26,2)]:
            m.ends('bark',8+sign*reach,y,3,1.75,h,2)

    m.group('04  Перехваты')
    m.ends('iron',8,8,3.75,6,1,1.25)
    m.ends('chip',8,7,3.125,1,3,.5)


def crown(m):
    m.group('02  Трещина')
    m.layers(('strata',10,5.5,3,10), ('iron',12,8.5,1,11), ('jet',9,9.5,11.5,8))
    m.group('03  Зубья короны')
    for sign in (-1,1):
        for reach,y,w,h,d in [(3,9.5,5,6,8),(4,15.5,4,5,9),(5,20.5,3,4,8),
                              (6,24.5,3,3,7),(6.5,27.5,2,2,5)]:
            m.box('basalt',8+sign*reach,y,8,w,h,d)
        m.box('rim',8+sign*5,22,8,4,.875,9)
        m.ends('chip',8+sign*5,12,3.5,2,5,2)
        m.box('chip',8+sign*2.875,21,8,1.25,3,4)

    m.box('chip',14.75,29.5,8,1.5,2.5,3)
    m.box('basalt',1.25,29.5,8,1.5,1,3)
    m.group('04  Осколки')
    m.box('jet',7,24.5,8,1.5,2,1.5)
    m.box('chip',9,28,7,1,1,1)


def boundary(m):
    m.group('02  Ступени')
    m.layers(('strata',13,5.5,2,12), ('iron',12,7.5,1,11), ('basalt',11,8.5,2,10),
             ('seal',10,10.5,2,10), ('rim',11,12.5,1,11), ('gash',9,13.5,11,9))
    m.group('03  Капюшон')
    m.layers(('jet',10,24.5,1,10), ('seal',12,25.5,2,11), ('rim',14,27.5,1,13),
             ('basalt',10,28.5,1.5,10), ('chip',6,30,1,7), ('ash',3,31,1,4))
    m.group('04  Вертикальные грани')
    for x in (3.5,12.5):
        m.ends('chip',x,13.5,3.75,1.5,11,2)
        m.ends('iron',x,22.5,3.5,2,1.5,3)
        m.box('basalt',x,14,8,2,9,3)
    m.ends('iron',8,6,1.875,2,4,.75)


def fragments(m):
    m.group('02  Обломки постамента')
    m.layers(('gash',10,5.5,3.5,9), ('iron',11,9,1,10))
    m.box('chip',5,10,8,4,2.5,7)
    m.box('basalt',10,10,8,5,1,8)
    m.group('03  Разорванная орбита')
    for i,(x,y,z,w,h,d) in enumerate([
        (2,11.5,6,2,4,3),(13.5,12,8,3,2,6),(8,13,8,3,1,3),
        (1.5,17,8,2,4,5),(14,16,7,2,5,5),(2.5,22,8,3,3,4),(13,22,9,2,1,3),
        (6,25,8,6,2,7),(11,24,8,3,4,5),(7,28,8,7,1,6),(10,30,8,3,2,3),
        (4,14,11,1,1,1),(14.75,25,8,1.5,2,2),(5,30,9,1,1,1)
    ]):
        m.box(('basalt','chip','gash','strata')[i%4],x,y,z,w,h,d)
    m.group('04  Ядро')
    m.layers(('jet',5,16.5,5,3.75),('jet',3,21.5,1,2))


def window(m):
    m.group('02  Подоконник')
    m.layers(('basalt',11,5.5,3,9), ('seal',12,8.5,2,10), ('rim',14,10.5,1,11))
    m.group('03  Каменная арка')
    for x in (2.75,13.25):
        for mat,y,w,h,d in [('strata',11.5,3.5,2,8),('gash',13.5,2.5,9,6),
                            ('iron',22.5,3,1,7),('chip',23.5,3.5,2,8)]:
            m.box(mat,x,y,8,w,h,d)
        m.ends('ash',x,14.5,4.875,.75,7,.5)
        m.box('basalt',x,25.5,8,4,2,9)
        m.box('chip',x,27.5,8,2,1.5,6)
    m.layers(('seal',7,25.5,2,8), ('strata',8,27.5,2,8), ('rim',6,29.5,1,6),
             ('chip',3,30.5,1.5,4), ('jet',2,23.5,2,6))
    m.group('04  Капли тени')
    m.layers(('jet',1,12,1,1), ('jet',.5,22,1,.5))
    m.ends('jet',8,25,3.5,2,3,2)


def slabs(m):
    m.group('02  Сдвиги')
    m.layers(('jet',6,5.5,22,6))
    for i,(x,y,w,h,d) in enumerate([(7,5.5,13,3,11),(9,9.5,12,3,10),(6,13.5,12,3,10),
                                  (10,17.5,12,3,10),(7,21.5,13,3,10),(9,25.5,11,3,9)]):
        m.box('strata' if i%2 else 'basalt',x,y,8,w,h,d)
        m.box('rim' if i%2 else 'iron',x,y+h,8,w-1,.5,d-.5)
    m.group('03  Венец')
    m.box('gash',8,29,8,7,2,7)
    m.box('chip',7,31,8,4,1,5)
    m.group('04  Шпонки')
    for x,y in [(3,6),(13,10),(2,14),(14,18),(2.5,22),(13,26)]:
        m.ends('iron',x,y,2.75,1.5,2,1.5)


def generate():
    folder = ASSETS / 'textures/block/void'
    textures = []
    for name,image in [('stone',STONE),('seals',signs(False)),('wake',signs(True)),('shroud',shroud()),('knot',knot())]:
        path = folder / (name+'.png')
        image.save(path)
        if name in ('stone','seals'):
            source = 'data:image/png;base64,' + b64encode(path.read_bytes()).decode()
            textures.append(dict(name=path.name,folder='block/void',namespace='veldar_graves',id=str(len(textures)),
                                 width=image.width,height=image.height,uv_width=64,uv_height=64,
                                 uuid=uid(name),source=source,mode='bitmap',visible=True,saved=True))

    for form, sculpt in zip(FORMS, (roots,crown,boundary,fragments,window,slabs), strict=True):
        m = Monument(form)
        m.foundation()
        sculpt(m)
        m.sign()
        m.export(textures)

    variants = {}
    for name in (*LEGACY,*FORMS):
        for half in ('lower','upper'):
            model = LEGACY.get(name,name)
            variants[f'appearance={name},half={half}'] = {'model':f'veldar_graves:block/void/{model}_{half}'}
    (ASSETS / 'blockstates/death_obelisk.json').write_text(json.dumps(dict(variants=variants),indent=2)+'\n')


if __name__ == '__main__':
    generate()
