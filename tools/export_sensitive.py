"""Export the in-game rest poses as editable Blockbench projects (Python 3, JDK 25)."""
import base64
import json
import math
from pathlib import Path
import subprocess
import tempfile
import uuid

ROOT = Path(__file__).resolve().parents[1]
OUTPUT = ROOT / 'art/blockbench/sensitive'
ATLAS = ROOT / 'src/main/resources/assets/veldar/textures/entity'
MESH = ROOT / 'src/client/java/dev/veldar/sensitive/SensitiveMesh.java'
NAMES = {'faceless': 'Пустолицый · ремесленник', 'trader': 'Пустолицый · торговец',
         'watchman': 'Дозорный', 'crawler': 'Ползун', 'folder': 'Складень', 'lost': 'Заблудший'}

# Evaluate the original loops, dimensions, UV offsets and pivots with a recording
# builder. This avoids a second, manually maintained set of geometry coordinates.
RECORDER = """
import java.util.*;
class Export {
    enum SensitiveKind { FACELESS, WATCHMAN, CRAWLER, FOLDER, LOST }
    record PartDefinition(String path) {
        PartDefinition addOrReplaceChild(String name, CubeListBuilder cubes, float[] pose) {
            String key = path + "/" + name;
            System.out.println("part " + key + " " + Arrays.toString(pose));
            for (float[] box : cubes.data) System.out.println("cube " + Arrays.toString(box));
            return new PartDefinition(key);
        }
    }
    static class PartPose {
        static float[] offsetAndRotation(float... values) { return values; }
    }
    static class CubeListBuilder {
        List<float[]> data = new ArrayList<>();
        int u, v;
        static CubeListBuilder create() { return new CubeListBuilder(); }
        CubeListBuilder texOffs(int x, int y) { u=x; v=y; return this; }
        void addBox(float x,float y,float z,float w,float h,float d) {
            data.add(new float[]{x,y,z,w,h,d,u,v});
        }
    }
    public static void main(String[] args) {
        for (var kind : SensitiveKind.values()) {
            System.out.println("model " + kind.name().toLowerCase(Locale.ROOT));
            SensitiveMesh.bake(kind);
        }
    }
"""
def capture():
    source = MESH.read_text()
    body = source[source.index('final class SensitiveMesh'):]
    body = body.replace('final class SensitiveMesh', 'static final class SensitiveMesh')
    body = body.replace('static ModelPart bake', 'static void bake')
    body = body.replace('MeshDefinition mesh = new MeshDefinition();', '')
    body = body.replace('var root = mesh.getRoot();', 'var root = new PartDefinition("");')
    body = body.replace('return LayerDefinition.create(mesh, 256, 128).bakeRoot();', '')
    with tempfile.TemporaryDirectory() as tmp:
        file = Path(tmp) / 'Export.java'
        file.write_text(RECORDER + body + '\n}')
        lines = subprocess.check_output(['java', str(file)], text=True).splitlines()
    models = {}
    for line in lines:
        tag, value = line.split(' ', 1)
        if tag == 'model':
            parts = models[value] = {}
        elif tag == 'part':
            path, pose = value.split(' ', 1)
            boxes = []
            parts[path] = (json.loads(pose), boxes)
        else:
            boxes.append(json.loads(value))
    return models


def ident(key):
    return str(uuid.uuid5(uuid.NAMESPACE_URL, 'veldar:sensitive/' + key))


def vec(*values):
    return [round(v, 5) for v in values]


def texture(name):
    data = base64.b64encode((ATLAS / name).read_bytes()).decode()
    return dict(name=name, uuid=ident(name), mode='bitmap', saved=False,
                width=256, height=128, uv_width=256, uv_height=128,
                source='data:image/png;base64,' + data)


def cube(key, origin, box):
    x, y, z, w, h, d, u, v = box
    a, b, c = origin
    # Java entity coordinates point down and towards the rear.
    start = vec(a+x, b-y-h, c-z-d)
    end = vec(a+x+w, b-y, c-z)
    tex = int(u >= 192 and v >= 96)
    def face(left, top, width, height):
        return dict(uv=vec(u+left, v+top, u+left+width, v+top+height), texture=tex)
    faces = dict(south=face(d,d,w,h), north=face(2*d+w,d,w,h),
                 west=face(0,d,d,h), east=face(d+w,d,d,h),
                 up=face(d,0,w,d), down=face(d+w,d,w,-d))
    return {'name': ('ether' if tex else key.split('/')[-2]) + '_' + key.split('/')[-1],
            'type': 'cube', 'uuid': ident(key), 'from': start, 'to': end,
            'origin': origin, 'box_uv': False, 'faces': faces, 'autouv': 0}


STAGES = (('', ''), ('_tainted', ' · Заражённый'), ('_warped', ' · Искажённый'))


def export(kind, parts, stage):
    suffix, caption = STAGES[stage]
    tree, elements = [], []
    nodes = {'': dict(origin=[0, 24, 0], children=tree)}
    for path, (pose, boxes) in parts.items():
        parent, name = path.rsplit('/', 1)
        if parent not in nodes or (name == 'smith' and kind == 'trader') or (name == 'trader' and kind == 'faceless'):
            continue
        if (name.startswith('blight1') and stage < 1) or (name.startswith('blight2') and stage < 2):
            continue
        x, y, z, pitch, yaw, roll = pose
        if name.startswith('knee'):
            side, leg = map(int, name[4:].split('_'))
            yaw = -.54 * side * leg
        a, b, c = nodes[parent]['origin']
        origin = vec(a+x, b-y, c-z)
        rot = vec(*map(math.degrees, (pitch, -yaw, -roll)))
        node = nodes[path] = dict(name=name, origin=origin, rotation=rot, uuid=ident(kind+path),
                                  children=[], isOpen=False, visibility=name != 'core')
        nodes[parent]['children'].append(node)
        for i, box in enumerate(boxes):
            element = cube(kind+path+'/'+str(i), origin, box)
            element['visibility'] = name != 'core'
            elements.append(element)
            node['children'].append(element['uuid'])
    project = dict(meta=dict(format_version='4.10', model_format='free', box_uv=False),
                   name=NAMES[kind] + caption, resolution=dict(width=256, height=128), elements=elements,
                   outliner=tree, textures=[texture('sensitive' + suffix + '.png'), texture('sensitive_ether.png')])
    assert len({e['uuid'] for e in elements}) == len(elements) > 0
    # Keep each cube on its own line so small geometry edits produce small diffs.
    def encode(value):
        return json.dumps(value, ensure_ascii=False, separators=(',', ':'))
    fields = []
    for key, value in project.items():
        data = '[\n' + ',\n'.join(map(encode, value)) + '\n]' if isinstance(value, list) else encode(value)
        fields.append(encode(key) + ':' + data)
    (OUTPUT / (kind+suffix+'.bbmodel')).write_text('{\n' + ',\n'.join(fields) + '\n}\n')
    print(kind+suffix, len(elements), 'cubes')


if __name__ == '__main__':
    OUTPUT.mkdir(parents=True, exist_ok=True)
    models = capture()
    for kind in NAMES:
        for stage in range(len(STAGES)):
            export(kind, models['faceless' if kind == 'trader' else kind], stage)
