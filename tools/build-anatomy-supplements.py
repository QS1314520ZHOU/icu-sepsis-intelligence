#!/usr/bin/env python3
"""Build derived supplement GLBs for icu-sepsis-intelligence anatomy viewer.

Sources (downloaded separately, CC BY 4.0, see docs/63-anatomy-3d.md):
- HRA 3D Reference Organ lung male/female v1.4 GLB (humanatlas.io)
- BodyParts3D 4.0 OBJ elements (dbarchive.biosciencedbc.jp)

Geometry is copied verbatim: lung parenchyma segment meshes are merged per lobe
(index offset only, no vertex change); vessel OBJ vertices/normals are stored in
original BodyParts3D millimetre coordinates. All alignment transforms live in
frontend/src/anatomy/anatomy-structure-registry.ts and are applied at load time.
"""
import hashlib, json, struct, sys
from pathlib import Path

def sha256(p): return hashlib.sha256(Path(p).read_bytes()).hexdigest()

def read_glb(path):
    d = Path(path).read_bytes()
    ln = struct.unpack('<I', d[12:16])[0]
    g = json.loads(d[20:20+ln])
    off = 20 + ln
    bln = struct.unpack('<I', d[off:off+4])[0]
    return g, d[off+8:off+8+bln]

def accessor_data(g, buf, idx):
    acc = g['accessors'][idx]
    view = g['bufferViews'][acc['bufferView']]
    start = view.get('byteOffset', 0) + acc.get('byteOffset', 0)
    comp = {5126: ('f', 4), 5123: ('H', 2), 5125: ('I', 4)}[acc['componentType']]
    ncomp = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3}[acc['type']]
    count = acc['count'] * ncomp
    stride = view.get('byteStride')
    if stride and stride != comp[1] * ncomp:
        out = []
        for i in range(acc['count']):
            out.extend(struct.unpack_from('<' + comp[0]*ncomp, buf, start + i*stride))
        return out
    return list(struct.unpack_from('<' + comp[0]*count, buf, start))

def write_glb(path, meshes):
    """meshes: list of (name, positions flat f32, normals flat f32, indices list)"""
    bin_parts, views, accessors, gltf_meshes, nodes = [], [], [], [], []
    offset = 0
    def add_view(data, target):
        nonlocal offset
        pad = (4 - offset % 4) % 4
        if pad:
            bin_parts.append(b'\x00' * pad); offset += pad
        views.append({'buffer': 0, 'byteOffset': offset, 'byteLength': len(data), 'target': target})
        bin_parts.append(data); offset += len(data)
        return len(views) - 1
    for name, pos, nor, idx in meshes:
        pos_b = struct.pack('<%df' % len(pos), *pos)
        nor_b = struct.pack('<%df' % len(nor), *nor)
        idx_b = struct.pack('<%dI' % len(idx), *idx)
        pv = add_view(pos_b, 34962); nv = add_view(nor_b, 34962); iv = add_view(idx_b, 34963)
        xs, ys, zs = pos[0::3], pos[1::3], pos[2::3]
        accessors.append({'bufferView': pv, 'componentType': 5126, 'count': len(pos)//3,
                          'type': 'VEC3', 'min': [min(xs), min(ys), min(zs)], 'max': [max(xs), max(ys), max(zs)]})
        accessors.append({'bufferView': nv, 'componentType': 5126, 'count': len(nor)//3, 'type': 'VEC3'})
        accessors.append({'bufferView': iv, 'componentType': 5125, 'count': len(idx), 'type': 'SCALAR'})
        base = len(accessors) - 3
        gltf_meshes.append({'name': name, 'primitives': [
            {'attributes': {'POSITION': base, 'NORMAL': base+1}, 'indices': base+2, 'mode': 4}]})
        nodes.append({'name': name, 'mesh': len(gltf_meshes)-1})
    bin_data = b''.join(bin_parts)
    gltf = {'asset': {'version': '2.0', 'generator': 'icu-sepsis anatomy supplement builder (geometry verbatim from CC BY 4.0 sources)'},
            'scene': 0, 'scenes': [{'nodes': list(range(len(nodes)))}],
            'nodes': nodes, 'meshes': gltf_meshes, 'accessors': accessors,
            'bufferViews': views, 'buffers': [{'byteLength': len(bin_data)}]}
    js = json.dumps(gltf, separators=(',', ':')).encode()
    js += b' ' * ((4 - len(js) % 4) % 4)
    total = 12 + 8 + len(js) + 8 + len(bin_data)
    out = struct.pack('<III', 0x46546C67, 2, total)
    out += struct.pack('<II', len(js), 0x4E4F534A) + js
    out += struct.pack('<II', len(bin_data), 0x004E4942) + bin_data
    Path(path).write_bytes(out)
    return len(out)

# ---------- HRA lung parenchyma ----------
LOBE_OF = [
    ('lung_upper_l', ('upper_lobe', 'L_lung_upper')),   # matched below by explicit rules
]
def lobe_key(node_name, ancestors):
    n = node_name.lower()
    anc = ' '.join(ancestors).lower()
    if 'hilum' in n and 'lobe' not in anc and 'upper' not in n and 'lower' not in n and 'middle' not in n:
        return 'lung_hilum_l' if n.endswith('_l') else 'lung_hilum_r'
    for lobe in ('upper', 'middle', 'lower'):
        if f'{lobe}_lobe' in anc or f'{lobe}_lobe' in n or f'hilum_{lobe}' in n:
            side = 'l' if ('_l' in anc or anc.endswith('l') or '_l_' in anc or 'left' in anc or n.endswith('_l')) else 'r'
            # ancestors contain e.g. VH_M_lungs_L_upper_lobe / VH_F_L_lung_upper_lobe
            if '_l_' in anc or 'lungs_l' in anc or '_l_lung' in anc: side = 'l'
            if '_r_' in anc or 'lungs_r' in anc or '_r_lung' in anc: side = 'r'
            return f'lung_{lobe}_{side}'
    return None

def build_lung(src, dst):
    g, buf = read_glb(src)
    parent = {}
    for i, n in enumerate(g['nodes']):
        for c in n.get('children', []): parent[c] = i
    def ancestors(i):
        out = []
        while i in parent:
            i = parent[i]; out.append(g['nodes'][i].get('name', ''))
        return out
    groups = {}
    for i, n in enumerate(g['nodes']):
        if 'mesh' not in n: continue
        anc = ancestors(i)
        if not any('lungs' in a.lower() or 'lung' in a.lower() for a in anc): continue
        if any('tracheobronchial' in a.lower() for a in anc): continue
        key = lobe_key(n.get('name', ''), anc)
        assert key, (n.get('name'), anc)
        prim = g['meshes'][n['mesh']]['primitives'][0]
        pos = accessor_data(g, buf, prim['attributes']['POSITION'])
        nor = accessor_data(g, buf, prim['attributes']['NORMAL'])
        idx = accessor_data(g, buf, prim['indices'])
        grp = groups.setdefault(key, {'pos': [], 'nor': [], 'idx': [], 'src': []})
        base = len(grp['pos']) // 3
        grp['pos'].extend(pos); grp['nor'].extend(nor)
        grp['idx'].extend(i + base for i in idx)
        grp['src'].append(n.get('name'))
    order = ['lung_upper_l', 'lung_lower_l', 'lung_upper_r', 'lung_middle_r', 'lung_lower_r',
             'lung_hilum_l', 'lung_hilum_r']
    meshes = [(k, groups[k]['pos'], groups[k]['nor'], groups[k]['idx']) for k in order]
    size = write_glb(dst, meshes)
    print(dst, size, 'sha256', sha256(dst))
    for k in order:
        grp = groups[k]; pos = grp['pos']
        xs, ys, zs = pos[0::3], pos[1::3], pos[2::3]
        print(f"  {k}: src_meshes={len(grp['src'])} verts={len(pos)//3} tris={len(grp['idx'])//3} "
              f"x[{min(xs):.3f},{max(xs):.3f}] y[{min(ys):.3f},{max(ys):.3f}] z[{min(zs):.3f},{max(zs):.3f}]")
    allpos = [p for k in order for p in groups[k]['pos']]
    xs, ys, zs = allpos[0::3], allpos[1::3], allpos[2::3]
    print(f"  ALL x[{min(xs):.3f},{max(xs):.3f}] y[{min(ys):.3f},{max(ys):.3f}] z[{min(zs):.3f},{max(zs):.3f}] "
          f"size=({max(xs)-min(xs):.3f},{max(ys)-min(ys):.3f},{max(zs)-min(zs):.3f})")

# ---------- BodyParts3D vessels ----------
VESSELS = [
    ('portal_vein', ['FJ1853', 'FJ1893', 'FJ1913']),        # 肝门静脉主干 + 左/右门静脉
    ('hepatic_artery', ['FJ3078', 'FJ3081']),               # 肝总动脉 + 肝固有动脉
    ('hepatic_veins', ['FJ2416', 'FJ2414', 'FJ2415']),      # 肝右/中/左静脉
    ('renal_artery_l', ['FJ2046']),
    ('renal_artery_r', ['FJ2038']),
    ('renal_vein_l', ['FJ3477']),
    ('renal_vein_r', ['FJ3577']),
]
def parse_obj(path):
    pos, nor, idx = [], [], []
    for line in Path(path).read_text().splitlines():
        if line.startswith('v '):
            pos.extend(float(x) for x in line.split()[1:4])
        elif line.startswith('vn '):
            nor.extend(float(x) for x in line.split()[1:4])
        elif line.startswith('f '):
            for tok in line.split()[1:4]:
                idx.append(int(tok.split('/')[0]) - 1)
    assert len(pos) == len(nor), (path, len(pos), len(nor))
    return pos, nor, idx

def build_vessels(obj_dir, dst):
    meshes = []
    for name, files in VESSELS:
        pos, nor, idx = [], [], []
        for f in files:
            p, n, i = parse_obj(Path(obj_dir) / f'{f}.obj')
            base = len(pos) // 3
            pos.extend(p); nor.extend(n); idx.extend(j + base for j in i)
            print(f"  {name} <- {f}.obj sha256={sha256(Path(obj_dir)/f'{f}.obj')} verts={len(p)//3} tris={len(i)//3}")
        meshes.append((name, pos, nor, idx))
        xs, ys, zs = pos[0::3], pos[1::3], pos[2::3]
        print(f"  {name}: verts={len(pos)//3} tris={len(idx)//3} raw_mm x[{min(xs):.1f},{max(xs):.1f}] y[{min(ys):.1f},{max(ys):.1f}] z[{min(zs):.1f},{max(zs):.1f}]")
    size = write_glb(dst, meshes)
    print(dst, size, 'sha256', sha256(dst))

if __name__ == '__main__':
    research, out = Path(sys.argv[1]), Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    print('lung male src sha256', sha256(research/'hra/lung-male_v1.4_3d-vh-m-lung.glb'))
    build_lung(research/'hra/lung-male_v1.4_3d-vh-m-lung.glb', out/'lung-parenchyma-male.glb')
    print('lung female src sha256', sha256(research/'hra/lung-female_v1.4_3d-vh-f-lung.glb'))
    build_lung(research/'hra/lung-female_v1.4_3d-vh-f-lung.glb', out/'lung-parenchyma-female.glb')
    build_vessels(research/'bp3d/obj', out/'hepatic-renal-vessels.glb')
