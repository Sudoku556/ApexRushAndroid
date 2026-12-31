"""Bakes the APEX RUSH world into assets/world.bin (format APX2) + map/audio/icons for the Android build.
python3 tools/export_assets.py     (needs numpy + pillow)"""
import os, sys, struct, wave, shutil, random, math
import numpy as np
from PIL import Image, ImageDraw
HERE = os.path.dirname(os.path.abspath(__file__)); ROOT = os.path.dirname(HERE)
sys.path.insert(0, HERE)
import geo
geo.INSTANCE_TREES = True

OUT = os.path.join(ROOT, 'assets'); os.makedirs(OUT, exist_ok=True)
DIFFUSE, PAINT, ASPHALT, METAL, GLASS, EMISSIVE, WATER = 255, 236, 200, 176, 152, 128, 64

def near(c, ref, tol=0.016):
    return abs(c[0] - ref[0]) < tol and abs(c[1] - ref[1]) < tol and abs(c[2] - ref[2]) < tol

def classify(c, car=False):
    a = c[3]
    if abs(a - 0.5) < 0.01: return EMISSIVE
    if abs(a - 0.925) < 0.01: return PAINT
    if car and c[0] > 0.999 and c[1] > 0.999 and c[2] > 0.999: return PAINT
    if near(c, (0.12, 0.38, 0.58)): return WATER
    if near(c, (0.15, 0.15, 0.17)): return ASPHALT
    if near(c, (0.07, 0.10, 0.15)): return GLASS
    for ref in ((0.78, 0.79, 0.84), (0.7, 0.7, 0.74), (0.55, 0.56, 0.6), (0.35, 0.35, 0.38)):
        if car and near(c, ref): return METAL
    return DIFFUSE

def vdata(d, with_uv, car=False):
    n = len(d['vertices'])
    dt = [('p', '<f4', 3), ('n', 'i1', 4), ('c', 'u1', 4)] + ([('uv', '<f4', 2)] if with_uv else [])
    a = np.zeros(n, dtype=dt)
    a['p'] = np.asarray(d['vertices'], dtype=np.float32)
    nr = np.asarray(d['normals'], dtype=np.float32)
    a['n'][:, :3] = np.clip(np.round(nr * 127), -127, 127).astype(np.int8)
    col = np.clip(np.asarray(d['colors'], dtype=np.float32), 0, 1)
    mat = np.fromiter((classify(c, car) for c in col), dtype=np.uint8, count=n)
    a['c'][:, :3] = np.clip(col[:, :3] * 255 + 0.5, 0, 255).astype(np.uint8)
    a['c'][:, 3] = mat
    if with_uv:
        a['uv'] = np.asarray(d['uvs'], dtype=np.float32)
    return a.tobytes(), n

def idata(d):
    t = np.asarray(d['triangles'], dtype=np.uint32).reshape(-1)
    assert t.max() < 65536
    return t.astype('<u2').tobytes(), len(t)

def pstr(s):
    b = s.encode('utf-8'); return struct.pack('<i', len(b)) + b

# ---------------------------------------------------------------- trees
def icosphere(sub):
    t = (1 + 5 ** 0.5) / 2
    V = [(-1, t, 0), (1, t, 0), (-1, -t, 0), (1, -t, 0), (0, -1, t), (0, 1, t), (0, -1, -t), (0, 1, -t), (t, 0, -1), (t, 0, 1), (-t, 0, -1), (-t, 0, 1)]
    V = [tuple(np.array(v) / np.linalg.norm(v)) for v in V]
    F = [(0, 11, 5), (0, 5, 1), (0, 1, 7), (0, 7, 10), (0, 10, 11), (1, 5, 9), (5, 11, 4), (11, 10, 2), (10, 7, 6), (7, 1, 8),
         (3, 9, 4), (3, 4, 2), (3, 2, 6), (3, 6, 8), (3, 8, 9), (4, 9, 5), (2, 4, 11), (6, 2, 10), (8, 6, 7), (9, 8, 1)]
    cache = {}
    def mid(a, b):
        k = (min(a, b), max(a, b))
        if k not in cache:
            m = np.array(V[a]) + np.array(V[b]); V.append(tuple(m / np.linalg.norm(m))); cache[k] = len(V) - 1
        return cache[k]
    for _ in range(sub):
        nf = []
        for a, b, c in F:
            ab, bc, ca = mid(a, b), mid(b, c), mid(c, a)
            nf += [(a, ab, ca), (b, bc, ab), (c, ca, bc), (ab, bc, ca)]
        F = nf
    return np.array(V), F

def _tube(add, pts, rads, seg, col0, col1):
    # smooth multi-ring swept tube along pts
    tv, tn, tc, tt = [], [], [], []
    n = len(pts)
    for i, (px, py, pz) in enumerate(pts):
        t = i / max(1, n - 1)
        r = rads[i]
        c = (col0[0]*(1-t)+col1[0]*t, col0[1]*(1-t)+col1[1]*t, col0[2]*(1-t)+col1[2]*t, 1.0)
        if i == 0:
            dx, dy, dz = pts[1][0]-px, pts[1][1]-py, pts[1][2]-pz
        elif i == n - 1:
            dx, dy, dz = px-pts[i-1][0], py-pts[i-1][1], pz-pts[i-1][2]
        else:
            dx, dy, dz = pts[i+1][0]-pts[i-1][0], pts[i+1][1]-pts[i-1][1], pts[i+1][2]-pts[i-1][2]
        tl = max(1e-6, math.sqrt(dx*dx+dy*dy+dz*dz))
        tx, ty, tz = dx/tl, dy/tl, dz/tl
        up = (1, 0, 0) if abs(ty) > 0.92 else (0, 1, 0)
        ux = ty*up[2]-tz*up[1]; uy = tz*up[0]-tx*up[2]; uz = tx*up[1]-ty*up[0]
        ul = max(1e-6, math.sqrt(ux*ux+uy*uy+uz*uz))
        ux, uy, uz = ux/ul, uy/ul, uz/ul
        vx = ty*uz-tz*uy; vy = tz*ux-tx*uz; vz = tx*uy-ty*ux
        for j in range(seg):
            a = 2*math.pi*j/seg; ca, sa = math.cos(a), math.sin(a)
            nx = ux*ca + vx*sa; ny = uy*ca + vy*sa; nz = uz*ca + vz*sa
            tv.append((px+nx*r, py+ny*r, pz+nz*r))
            tn.append((nx, ny, nz))
            tc.append(c)
    for i in range(n - 1):
        b0, b1 = i*seg, (i+1)*seg
        for j in range(seg):
            j1 = (j + 1) % seg
            tt.append((b0+j, b1+j, b1+j1))
            tt.append((b0+j, b1+j1, b0+j1))
    add(tv, tn, tc, tt)

def tree_model(hi, seed):
    rnd = random.Random(seed)
    verts, norms, cols, tris = [], [], [], []
    def add(v, n, c, t):
        o = len(verts); verts.extend(v); norms.extend(n); cols.extend(c); tris.extend((a + o, b + o, d + o) for a, b, d in t)
    bark0, bark1 = (0.24, 0.16, 0.10), (0.36, 0.25, 0.16)
    if hi:
        # Ultra-poly trunk with root flare, slight organic curve, forked primary & secondary branches
        t_pts = [(0.0, 0.0, 0.0), (0.02, 0.55, -0.01), (0.06, 1.35, 0.03), (0.02, 2.25, 0.06),
                 (-0.04, 3.05, 0.02), (0.0, 3.85, -0.02), (0.03, 4.55, 0.0)]
        t_rads = [0.36, 0.26, 0.22, 0.19, 0.16, 0.12, 0.07]
        _tube(add, t_pts, t_rads, 12, bark0, bark1)
        # Root flares
        for j in range(4):
            ang = j * math.pi * 0.5 + 0.35
            ca, sa = math.cos(ang), math.sin(ang)
            _tube(add, [(ca*0.14, 0.45, sa*0.14), (ca*0.34, 0.12, sa*0.34), (ca*0.52, 0.0, sa*0.52)],
                  [0.11, 0.08, 0.03], 6, bark0, bark1)
        # Primary forked branches
        branches = [
            [(0.02, 2.55, 0.04), (0.65, 3.15, 0.35), (1.35, 3.70, 0.62)],
            [(-0.02, 2.75, 0.02), (-0.72, 3.30, 0.25), (-1.42, 3.85, 0.52)],
            [(0.0, 2.95, 0.0), (0.28, 3.55, -0.78), (0.55, 4.10, -1.45)],
            [(-0.02, 3.15, -0.02), (-0.48, 3.75, -0.68), (-1.05, 4.25, -1.25)],
            [(0.01, 3.65, 0.0), (0.52, 4.35, 0.08), (0.95, 4.95, 0.22)],
        ]
        for br in branches:
            _tube(add, br, [0.11, 0.075, 0.04], 7, bark0, bark1)
        # Dense layered foliage clusters (18 organically displaced icosphere(2) puffs)
        blobs = [
            (0.0, 5.10, 0.0, 1.55, 1.25), (0.15, 5.85, -0.10, 1.20, 1.05),
            (-0.45, 5.65, 0.25, 1.05, 0.90), (0.52, 5.45, -0.32, 1.08, 0.92),
            (1.38, 3.92, 0.65, 1.22, 0.98), (1.05, 4.45, 0.92, 0.95, 0.80),
            (1.62, 4.32, 0.15, 0.98, 0.82), (-1.42, 4.02, 0.55, 1.25, 1.00),
            (-1.05, 4.55, 0.88, 0.98, 0.84), (-1.68, 4.42, -0.08, 1.02, 0.85),
            (0.58, 4.25, -1.45, 1.18, 0.95), (1.12, 4.60, -1.02, 0.96, 0.82),
            (0.08, 4.72, -1.55, 0.92, 0.78), (-1.08, 4.35, -1.25, 1.20, 0.98),
            (-0.62, 4.92, -1.18, 0.95, 0.82), (-1.42, 4.75, -0.78, 0.92, 0.78),
            (0.88, 5.05, 0.22, 1.15, 0.96), (-0.42, 4.38, 1.12, 1.12, 0.92),
        ]
        sub = 2
    else:
        _tube(add, [(0, 0, 0), (0, 2.2, 0), (0, 3.8, 0)], [0.26, 0.18, 0.10], 6, bark0, bark1)
        blobs = [
            (0.0, 4.6, 0.0, 1.9, 1.65), (1.05, 4.1, 0.45, 1.25, 1.1),
            (-1.0, 4.15, 0.35, 1.25, 1.1), (0.35, 4.2, -1.0, 1.2, 1.05),
            (0.0, 5.65, 0.0, 1.15, 1.0),
        ]
        sub = 1
    for k, (bx, by, bz, rx, ry) in enumerate(blobs):
        V, F = icosphere(sub)
        nz = np.array([[
            math.sin(v[0]*6.7 + k*1.3) * math.cos(v[2]*5.9 + k*2.1) * 0.14
            + math.sin(v[1]*9.3 + k*0.7) * 0.07 for v in V
        ]]).T
        P = V * (1.0 + nz)
        green = (0.11 + rnd.random()*0.07, 0.34 + rnd.random()*0.15, 0.12 + rnd.random()*0.06)
        cv, cn, cc = [], [], []
        for p, v in zip(P, V):
            cv.append((bx + p[0]*rx, by + p[1]*ry, bz + p[2]*rx))
            cn.append(tuple(v))
            ao = 0.60 + 0.40 * max(0.0, min(1.0, (by + p[1]*ry - 3.0) / 3.4))
            shade = ao * (0.76 + 0.24 * (v[1]*0.5 + 0.5))
            cc.append((green[0]*shade, green[1]*shade, green[2]*shade, 1.0))
        add(cv, cn, cc, F)
    return dict(vertices=verts, normals=norms, colors=cols, triangles=tris, uvs=[(0.03, 0.03)] * len(verts))

# ---------------------------------------------------------------- custom vehicles (motorcycle & plane)
def _add_box(add, cx, cy, cz, sx, sy, sz, col):
    hx, hy, hz = sx*0.5, sy*0.5, sz*0.5
    faces = [
        ((0,0,1),  [(-hx,-hy,hz),(hx,-hy,hz),(hx,hy,hz),(-hx,hy,hz)]),
        ((0,0,-1), [(hx,-hy,-hz),(-hx,-hy,-hz),(-hx,hy,-hz),(hx,hy,-hz)]),
        ((1,0,0),  [(hx,-hy,hz),(hx,-hy,-hz),(hx,hy,-hz),(hx,hy,hz)]),
        ((-1,0,0), [(-hx,-hy,-hz),(-hx,-hy,hz),(-hx,hy,hz),(-hx,hy,-hz)]),
        ((0,1,0),  [(-hx,hy,hz),(hx,hy,hz),(hx,hy,-hz),(-hx,hy,-hz)]),
        ((0,-1,0), [(-hx,-hy,-hz),(hx,-hy,-hz),(hx,-hy,hz),(-hx,-hy,hz)]),
    ]
    v, n, c, t = [], [], [], []
    for nm, pts in faces:
        o = len(v)
        for px, py, pz in pts:
            v.append((cx+px, cy+py, cz+pz)); n.append(nm); c.append(col)
        t += [(o, o+1, o+2), (o, o+2, o+3)]
    add(v, n, c, t)

def _add_wheel(add, cx, cy, cz, rad, width, seg=14):
    dark = (0.10, 0.10, 0.12, 1.0); rim = (0.78, 0.79, 0.84, 1.0)
    hw = width * 0.5
    v, n, c, t = [], [], [], []
    for j in range(seg):
        a = 2*math.pi*j/seg; dy, dz = math.cos(a), math.sin(a)
        v += [(cx-hw, cy+dy*rad, cz+dz*rad), (cx+hw, cy+dy*rad, cz+dz*rad)]
        n += [(0, dy, dz), (0, dy, dz)]
        c += [dark, dark]
    for j in range(seg):
        a0, a1 = 2*j, 2*((j+1)%seg)
        t += [(a0, a1, a1+1), (a0, a1+1, a0+1)]
    # hub caps
    ir = rad * 0.58
    for sx in (-1, 1):
        o = len(v)
        v.append((cx + sx*hw*1.02, cy, cz)); n.append((sx, 0, 0)); c.append(rim)
        for j in range(seg):
            a = 2*math.pi*j/seg; dy, dz = math.cos(a), math.sin(a)
            v.append((cx + sx*hw*1.02, cy+dy*ir, cz+dz*ir)); n.append((sx, 0, 0)); c.append(rim)
        for j in range(seg):
            j1 = (j+1)%seg
            if sx > 0: t.append((o, o+1+j, o+1+j1))
            else:      t.append((o, o+1+j1, o+1+j))
    add(v, n, c, t)

def motorcycle_model():
    verts, norms, cols, tris = [], [], [], []
    def add(v, n, c, t):
        o = len(verts); verts.extend(v); norms.extend(n); cols.extend(c); tris.extend((a+o, b+o, d+o) for a, b, d in t)
    PAINT = (1.0, 1.0, 1.0, 0.925)
    DARK  = (0.12, 0.12, 0.14, 1.0)
    METAL = (0.78, 0.79, 0.84, 1.0)
    GLASS = (0.07, 0.10, 0.15, 1.0)
    HEAD  = (1.0, 0.96, 0.82, 0.5)
    TAIL  = (1.0, 0.14, 0.10, 0.5)
    _add_wheel(add, 0, 0.38,  0.86, 0.38, 0.18, 16)
    _add_wheel(add, 0, 0.38, -0.82, 0.38, 0.22, 16)
    _add_box(add, 0, 0.68, -0.02, 0.34, 0.42, 1.05, DARK)
    _add_box(add, 0, 0.98,  0.22, 0.40, 0.30, 0.70, PAINT)
    _add_box(add, 0, 0.92,  0.72, 0.44, 0.34, 0.56, PAINT)
    _add_box(add, 0, 1.15,  0.80, 0.36, 0.24, 0.22, GLASS)
    _add_box(add, 0, 0.86, -0.45, 0.34, 0.14, 0.66, DARK)
    _add_box(add, 0, 0.94, -0.88, 0.30, 0.18, 0.48, PAINT)
    # forks & handlebars
    _add_box(add, -0.13, 0.68, 0.78, 0.05, 0.68, 0.06, METAL)
    _add_box(add,  0.13, 0.68, 0.78, 0.05, 0.68, 0.06, METAL)
    _add_box(add,  0.00, 1.10, 0.58, 0.82, 0.05, 0.06, METAL)
    # exhausts
    _add_box(add, -0.22, 0.48, -0.58, 0.09, 0.10, 0.78, METAL)
    _add_box(add,  0.22, 0.48, -0.58, 0.09, 0.10, 0.78, METAL)
    # lights
    _add_box(add, 0, 0.92,  1.01, 0.22, 0.14, 0.05, HEAD)
    _add_box(add, 0, 0.95, -1.13, 0.22, 0.09, 0.05, TAIL)
    # rider silhouette on bike
    _add_box(add, 0, 1.24, -0.18, 0.38, 0.46, 0.34, (0.18, 0.22, 0.32, 1.0))
    _add_box(add, 0, 1.56,  0.06, 0.26, 0.26, 0.28, PAINT)
    _add_box(add, 0, 1.56,  0.18, 0.24, 0.11, 0.06, GLASS)
    return dict(vertices=verts, normals=norms, colors=cols, triangles=tris, uvs=[(0.03, 0.03)] * len(verts))

def plane_model():
    verts, norms, cols, tris = [], [], [], []
    def add(v, n, c, t):
        o = len(verts); verts.extend(v); norms.extend(n); cols.extend(c); tris.extend((a+o, b+o, d+o) for a, b, d in t)
    PAINT = (1.0, 1.0, 1.0, 0.925)
    METAL = (0.78, 0.79, 0.84, 1.0)
    DARK  = (0.14, 0.14, 0.17, 1.0)
    GLASS = (0.07, 0.10, 0.15, 1.0)
    NAV_L = (1.0, 0.12, 0.10, 0.5)
    NAV_R = (0.12, 1.0, 0.22, 0.5)
    HEAD  = (1.0, 0.96, 0.82, 0.5)
    # fuselage
    _add_box(add, 0, 1.15,  0.40, 0.86, 0.82, 3.60, PAINT)
    _add_box(add, 0, 1.18,  2.45, 0.58, 0.56, 0.65, METAL)
    _add_box(add, 0, 1.22, -2.05, 0.56, 0.56, 1.65, PAINT)
    _add_box(add, 0, 1.26, -3.15, 0.34, 0.36, 0.75, PAINT)
    # cockpit canopy
    _add_box(add, 0, 1.68,  0.25, 0.68, 0.42, 1.45, GLASS)
    # main wings
    _add_box(add, 0, 1.08,  0.42, 8.20, 0.16, 1.35, PAINT)
    _add_box(add, -4.15, 1.12, 0.42, 0.28, 0.22, 1.25, NAV_L)
    _add_box(add,  4.15, 1.12, 0.42, 0.28, 0.22, 1.25, NAV_R)
    # tail horizontal + vertical stabilizers
    _add_box(add, 0, 1.30, -3.15, 3.10, 0.12, 0.82, PAINT)
    _add_box(add, 0, 1.98, -3.20, 0.14, 1.25, 0.95, PAINT)
    _add_box(add, 0, 2.60, -3.20, 0.18, 0.14, 0.50, HEAD)
    # landing gear
    _add_box(add, -0.78, 0.62,  0.65, 0.08, 0.92, 0.10, METAL)
    _add_box(add,  0.78, 0.62,  0.65, 0.08, 0.92, 0.10, METAL)
    _add_wheel(add, -0.78, 0.24,  0.65, 0.24, 0.14, 12)
    _add_wheel(add,  0.78, 0.24,  0.65, 0.24, 0.14, 12)
    _add_wheel(add,  0.00, 0.20, -2.95, 0.16, 0.10, 10)
    # nose propeller hub + blades
    _add_box(add, 0, 1.18, 2.86, 0.24, 0.24, 0.28, DARK)
    _add_box(add, 0, 1.18, 2.94, 2.05, 0.14, 0.06, DARK)
    return dict(vertices=verts, normals=norms, colors=cols, triangles=tris, uvs=[(0.03, 0.03)] * len(verts))


# ---------------------------------------------------------------- ultra-poly player characters
def _add_ellipsoid(add, cx, cy, cz, rx, ry, rz, col, sub=2):
    V, F = icosphere(sub)
    cv = [(cx + v[0]*rx, cy + v[1]*ry, cz + v[2]*rz) for v in V]
    cn = [tuple(v) for v in V]
    cc = []
    for v in V:
        shade = 0.78 + 0.22 * (v[1]*0.5 + 0.5)
        cc.append((col[0]*shade, col[1]*shade, col[2]*shade, col[3]))
    add(cv, cn, cc, F)

def ultra_player_model(shirt, pants, skin, hair, shoe, accent):
    verts, norms, cols, tris = [], [], [], []
    def add(v, n, c, t):
        o = len(verts); verts.extend(v); norms.extend(n); cols.extend(c); tris.extend((a+o, b+o, d+o) for a, b, d in t)
    dark = (0.09, 0.09, 0.11, 1.0)
    white = (0.94, 0.94, 0.96, 1.0)

    # Legs (smooth tapered swept tubes with knee contour)
    for sx in (-1, 1):
        lx = sx * 0.145
        _tube(add, [(lx, 0.16, 0.0), (lx, 0.42, 0.02), (lx, 0.68, 0.0), (lx, 0.94, 0.0)],
              [0.088, 0.098, 0.112, 0.125], 12, pants, pants)
        # Rounded knee highlight cap
        _add_ellipsoid(add, lx, 0.48, 0.04, 0.085, 0.095, 0.085, pants, sub=1)
        # Sneakers (sole + upper + toe cap)
        _add_ellipsoid(add, lx, 0.085, 0.06, 0.095, 0.075, 0.175, shoe, sub=2)
        _add_ellipsoid(add, lx, 0.032, 0.06, 0.102, 0.032, 0.185, white, sub=1)
        _add_ellipsoid(add, lx, 0.135, -0.02, 0.082, 0.055, 0.095, accent, sub=1)

    # Pelvis / hips & belt
    _add_ellipsoid(add, 0.0, 0.92, 0.0, 0.25, 0.13, 0.16, pants, sub=2)
    _tube(add, [(0.0, 0.96, 0.0), (0.0, 1.03, 0.0)], [0.228, 0.228], 16, dark, dark)
    _add_ellipsoid(add, 0.0, 0.995, 0.165, 0.055, 0.042, 0.035, (0.82, 0.80, 0.72, 1.0), sub=1)

    # Sculpted torso / jacket
    _tube(add, [(0.0, 1.01, 0.0), (0.0, 1.24, 0.01), (0.0, 1.46, 0.0), (0.0, 1.56, -0.01)],
          [0.215, 0.245, 0.275, 0.185], 16, shirt, shirt)
    _add_ellipsoid(add, 0.0, 1.32, 0.02, 0.255, 0.25, 0.175, shirt, sub=2)
    # Jacket collar & chest zipper stripe
    _tube(add, [(0.0, 1.53, 0.0), (0.0, 1.60, 0.0)], [0.135, 0.125], 14, accent, accent)
    _add_box(add, 0.0, 1.28, 0.185, 0.045, 0.46, 0.03, accent)
    # Sleek backpack
    _add_ellipsoid(add, 0.0, 1.30, -0.20, 0.19, 0.23, 0.10, dark, sub=2)
    _add_ellipsoid(add, 0.0, 1.32, -0.26, 0.14, 0.14, 0.05, accent, sub=1)

    # Shoulders, upper/lower arms, cuffs & hands
    for sx in (-1, 1):
        _add_ellipsoid(add, sx * 0.295, 1.45, 0.0, 0.115, 0.115, 0.115, shirt, sub=2)
        _tube(add, [(sx*0.31, 1.44, 0.0), (sx*0.36, 1.24, 0.02), (sx*0.37, 1.04, 0.05)],
              [0.088, 0.076, 0.068], 12, shirt, shirt)
        # Cuff
        _tube(add, [(sx*0.37, 1.06, 0.05), (sx*0.375, 1.00, 0.055)], [0.072, 0.070], 10, accent, accent)
        # Rounded hand
        _add_ellipsoid(add, sx*0.38, 0.94, 0.06, 0.062, 0.078, 0.065, skin, sub=2)

    # Neck
    _tube(add, [(0.0, 1.54, 0.0), (0.0, 1.66, 0.0)], [0.095, 0.092], 12, skin, skin)

    # Sculpted head
    _add_ellipsoid(add, 0.0, 1.81, 0.01, 0.182, 0.205, 0.192, skin, sub=2)
    # Ears
    for sx in (-1, 1):
        _add_ellipsoid(add, sx * 0.185, 1.80, -0.01, 0.036, 0.055, 0.042, skin, sub=1)
    # Nose
    _add_ellipsoid(add, 0.0, 1.79, 0.198, 0.026, 0.036, 0.038, skin, sub=1)
    # Eyes (sclera + dark iris)
    for sx in (-1, 1):
        _add_ellipsoid(add, sx * 0.068, 1.84, 0.172, 0.032, 0.026, 0.020, white, sub=1)
        _add_ellipsoid(add, sx * 0.068, 1.84, 0.188, 0.017, 0.019, 0.012, dark, sub=1)
    # Layered hair dome + front fringe tufts
    _add_ellipsoid(add, 0.0, 1.90, -0.015, 0.196, 0.155, 0.206, hair, sub=2)
    _add_ellipsoid(add, 0.0, 1.85, -0.14, 0.182, 0.145, 0.095, hair, sub=2)
    _add_ellipsoid(add, -0.075, 1.95, 0.125, 0.095, 0.065, 0.085, hair, sub=1)
    _add_ellipsoid(add,  0.070, 1.95, 0.130, 0.090, 0.062, 0.082, hair, sub=1)

    return dict(vertices=verts, normals=norms, colors=cols, triangles=tris, uvs=[(0.03, 0.03)] * len(verts))

# ---------------------------------------------------------------- main
def main():
    w = geo.build_world(bake=False)
    f = bytearray()
    f += b'APX2' + struct.pack('<if', 2, w['bound'])
    chunks = [(0, c) for c in w['G']] + [(1, c) for c in w['B']]
    f += struct.pack('<i', len(chunks))
    for typ, d in chunks:
        vb, nv = vdata(d, typ == 1); ib, ni = idata(d)
        v = np.asarray(d['vertices'], dtype=np.float32)
        bb = [float(x) for x in v.min(0)] + [float(x) for x in v.max(0)]
        f += struct.pack('<iii6f', typ, nv, ni, *bb) + vb + ib
    boxes = np.asarray(w['boxes'], dtype='<f4')
    f += struct.pack('<i', len(boxes)) + boxes.tobytes()
    f += struct.pack('<i', len(w['cities']))
    for c in w['cities']:
        f += pstr(c['name']) + struct.pack('<3f', c['cx'], c['cz'], c['half'])
    f += struct.pack('<i', len(w['bridges']))
    for b in w['bridges']:
        f += pstr(b['name']) + struct.pack('<i3f', 0 if b['axis'] == 'x' else 1, b['c'], b['a0'], b['a1'])
    f += struct.pack('<i', len(w['roads']))
    for r in w['roads']:
        f += struct.pack('<i3f', 0 if r['along'] == 'x' else 1, r['c'], r['a0'], r['a1'])
    paths = np.asarray(w['paths'], dtype='<f4')
    f += struct.pack('<i', len(paths)) + paths.tobytes()
    trees = np.asarray(w['trees'], dtype='<f4').reshape(-1, 2)
    f += struct.pack('<i', len(trees)) + trees.tobytes()
    lamps = np.asarray(w['lamps'], dtype='<f4').reshape(-1, 2)
    f += struct.pack('<i', len(lamps)) + lamps.tobytes()

    models = []
    white = (1, 1, 1, 1)
    for si, sp in enumerate(geo.CAR_SPECS):
        models.append((f'car_{si}', geo.car_data(sp, white, (1, 1, 1), 2, bake=False), True))
        models.append((f'traffic_{si}', geo.car_data(sp, white, (1, 1, 1), 1, bake=False), True))
    rnd = random.Random(3)
    for k in range(8):
        models.append((f'person_{k}', geo.person_data(
            (rnd.random() * .9 + .1, rnd.random() * .9 + .1, rnd.random() * .9 + .1, 1),
            rnd.choice([(.15, .17, .3, 1), (.2, .2, .22, 1), (.35, .28, .2, 1)]),
            rnd.choice([(.9, .72, .6, 1), (.7, .5, .38, 1), (.45, .3, .22, 1)]),
            rnd.choice([(.1, .07, .04, 1), (.5, .3, .1, 1), (.8, .7, .4, 1)]), bake=False), False))
    player_palettes = [
        ((0.52, 0.14, 0.88, 1), (0.11, 0.11, 0.15, 1), (0.88, 0.71, 0.57, 1), (0.10, 0.08, 0.12, 1), (0.14, 0.14, 0.16, 1), (0.78, 0.32, 1.00, 1)),
        ((0.88, 0.16, 0.18, 1), (0.14, 0.16, 0.24, 1), (0.74, 0.52, 0.39, 1), (0.08, 0.06, 0.05, 1), (0.18, 0.18, 0.20, 1), (1.00, 0.62, 0.16, 1)),
        ((0.08, 0.44, 0.90, 1), (0.15, 0.15, 0.18, 1), (0.93, 0.76, 0.63, 1), (0.28, 0.16, 0.08, 1), (0.12, 0.20, 0.38, 1), (0.25, 0.85, 1.00, 1)),
        ((0.12, 0.66, 0.32, 1), (0.18, 0.18, 0.16, 1), (0.58, 0.38, 0.26, 1), (0.06, 0.06, 0.06, 1), (0.16, 0.16, 0.16, 1), (0.82, 0.96, 0.26, 1)),
        ((0.96, 0.45, 0.10, 1), (0.12, 0.16, 0.28, 1), (0.84, 0.64, 0.48, 1), (0.42, 0.26, 0.10, 1), (0.22, 0.14, 0.10, 1), (1.00, 0.86, 0.22, 1)),
        ((0.14, 0.16, 0.20, 1), (0.10, 0.10, 0.12, 1), (0.90, 0.73, 0.60, 1), (0.72, 0.72, 0.76, 1), (0.12, 0.12, 0.14, 1), (1.00, 0.28, 0.42, 1)),
        ((0.92, 0.92, 0.95, 1), (0.18, 0.20, 0.28, 1), (0.70, 0.48, 0.34, 1), (0.12, 0.09, 0.06, 1), (0.16, 0.16, 0.18, 1), (0.16, 0.78, 0.92, 1)),
        ((0.90, 0.20, 0.56, 1), (0.14, 0.12, 0.18, 1), (0.92, 0.74, 0.62, 1), (0.16, 0.08, 0.14, 1), (0.18, 0.14, 0.20, 1), (1.00, 0.72, 0.88, 1)),
    ]
    for pi, pal in enumerate(player_palettes):
        models.append((f'player_{pi}', ultra_player_model(*pal), False))
    models.append(('moto_0', motorcycle_model(), True))
    models.append(('plane_0', plane_model(), True))
    models.append(('tree_hi', tree_model(True, 11), False))
    models.append(('tree_lo', tree_model(False, 12), False))
    f += struct.pack('<i', len(models))
    for name, d, car in models:
        vb, nv = vdata(d, False, car); ib, ni = idata(d)
        f += pstr(name) + struct.pack('<ii', nv, ni) + vb + ib
    open(os.path.join(OUT, 'world.bin'), 'wb').write(bytes(f))
    print('world.bin', len(f) // 1000, 'KB;', len(chunks), 'chunks,', len(boxes), 'boxes,', len(trees), 'trees,', len(lamps), 'lamps,', len(models), 'models')
    for name, d, car in models:
        if name in ('car_0', 'traffic_0', 'player_0', 'moto_0', 'plane_0', 'tree_hi', 'tree_lo'): print('  ', name, len(d['vertices']), 'verts')

    # map image (1024)
    size = 1024; R = w['bound'] + 20.0; RW = w['RW']; sc = size / (2 * R)
    X = lambda x: (x + R) * sc; Y = lambda z: (R - z) * sc
    img = Image.new('RGB', (size, size), (38, 66, 34)); d = ImageDraw.Draw(img)
    for (x0, z0, x1, z1) in w['waters']:
        d.rectangle([X(x0), Y(z1), X(x1), Y(z0)], fill=(30, 96, 146))
    for c in w['cities']:
        e = c['half'] + RW / 2
        d.rectangle([X(c['cx'] - e), Y(c['cz'] + e), X(c['cx'] + e), Y(c['cz'] - e)], fill=(96, 98, 102))
    for r in w['roads']:
        hw = RW / 2
        if r['along'] == 'z': d.rectangle([X(r['c'] - hw), Y(r['a1']), X(r['c'] + hw), Y(r['a0'])], fill=(46, 46, 52))
        else:                 d.rectangle([X(r['a0']), Y(r['c'] + hw), X(r['a1']), Y(r['c'] - hw)], fill=(46, 46, 52))
    for br in w['bridges']:
        hw = RW / 2 + 2
        if br['axis'] == 'x': d.rectangle([X(br['a0']), Y(br['c'] + hw), X(br['a1']), Y(br['c'] - hw)], fill=(214, 96, 40))
        else:                 d.rectangle([X(br['c'] - hw), Y(br['a1']), X(br['c'] + hw), Y(br['a0'])], fill=(214, 96, 40))
    for lot in w['lots']:
        v = min(235, 120 + int(lot['h'] * 2.2))
        d.rectangle([X(lot['cx'] - lot['fx'] / 2), Y(lot['cz'] + lot['fz'] / 2), X(lot['cx'] + lot['fx'] / 2), Y(lot['cz'] - lot['fz'] / 2)], fill=(v, v - 12, v - 28))
    img.save(os.path.join(OUT, 'map.png'), optimize=True)

    if not os.path.exists(os.path.join(OUT, 'radio_0.wav')):
        import sfx, make_assets as ma
        tmp = os.path.join(ROOT, 'build_tmp'); sfx.ensure(tmp)
        for n in ('engine.wav', 'crash.wav'):
            shutil.copy(os.path.join(tmp, 'assets', 'sfx', n), os.path.join(OUT, n))
        shutil.rmtree(tmp, ignore_errors=True)
        for i, st in enumerate(ma.STYLES):
            data, bpm = ma.build_track(st, seed=2000 + i, secs=100)
            mono = data.astype(np.float32).mean(axis=1); n = len(mono) // 2 * 2
            m = ((mono[:n:2] + mono[1:n:2]) / 2).astype('<i2')
            with wave.open(os.path.join(OUT, f'radio_{i}.wav'), 'wb') as wv:
                wv.setnchannels(1); wv.setsampwidth(2); wv.setframerate(22050); wv.writeframes(m.tobytes())
    src = Image.open(os.path.join(HERE, 'icon.png')).convert('RGBA')
    for dirn, px in (('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)):
        src.resize((px, px), Image.LANCZOS).save(os.path.join(ROOT, 'res', f'mipmap-{dirn}', 'ic_launcher.png'))
    print('done')

if __name__ == '__main__':
    main()
