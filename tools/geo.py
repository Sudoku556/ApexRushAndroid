"""Pure-python geometry (no engine imports): smooth lofted cars, city, people."""
import math, random

def _norm(v):
    l = math.sqrt(v[0] ** 2 + v[1] ** 2 + v[2] ** 2) or 1.0
    return (v[0] / l, v[1] / l, v[2] / l)

def sstep(a, b, x):
    if a == b:
        return 0.0 if x < a else 1.0
    t = min(1.0, max(0.0, (x - a) / (b - a)))
    return t * t * (3 - 2 * t)

def _sgn(x):
    return 1.0 if x >= 0 else -1.0

class MB:
    def __init__(self):
        self.v, self.t, self.uv, self.n, self.c = [], [], [], [], []
    def add(self, v, t, n, c, uv=None):
        o = len(self.v)
        self.v.extend(v); self.n.extend(n); self.c.extend(c)
        self.uv.extend(uv if uv is not None else [(0.03, 0.03)] * len(v))
        self.t.extend((a + o, b + o, d + o) for a, b, d in t)
    def data(self):
        return dict(vertices=self.v, triangles=self.t, uvs=self.uv, normals=self.n, colors=self.c)
    def shade(self, L, amb, k, spec=0.0, tint=(1, 1, 1)):
        """bake simple lighting into vertex colours"""
        L = _norm(L)
        V = _norm((0.0, 0.45, -1.0))
        H = _norm((L[0] + V[0], L[1] + V[1], L[2] + V[2]))
        for i, (n, c) in enumerate(zip(self.n, self.c)):
            d = max(0.0, n[0] * L[0] + n[1] * L[1] + n[2] * L[2])
            f = amb + k * d
            s = 0.0
            if spec:
                s = spec * max(0.0, n[0] * H[0] + n[1] * H[1] + n[2] * H[2]) ** 28
            self.c[i] = (min(1.0, c[0] * f * tint[0] + s), min(1.0, c[1] * f * tint[1] + s),
                         min(1.0, c[2] * f * tint[2] + s), c[3])

class CMB:
    """chunked mesh builder: same API as MB, but splits geometry into spatial chunks"""
    def __init__(self, cell=96.0):
        self.cell = cell; self.chunks = {}; self.at = None
    def add(self, v, t, n, c, uv=None):
        if self.at is None:
            x, z = v[0][0], v[0][2]
        else:
            x, z = self.at
        key = (int(x // self.cell), int(z // self.cell))
        self.chunks.setdefault(key, MB()).add(v, t, n, c, uv)
    def shade(self, *a, **k):
        for m in self.chunks.values():
            m.shade(*a, **k)
    def merge(self, other):
        for key, m in other.chunks.items():
            self.chunks.setdefault(key, MB()).add(m.v, m.t, m.n, [(c[0], c[1], c[2], 0.5) for c in m.c], m.uv)
    def data(self):
        return [m.data() for m in self.chunks.values()]

def add_data(mb, data, x, y, z, rot_deg):
    if hasattr(mb, 'at'): mb.at = (x, z)
    r = math.radians(rot_deg); c, sn = math.cos(r), math.sin(r)
    V = [(x + p[0] * c + p[2] * sn, y + p[1], z - p[0] * sn + p[2] * c) for p in data['vertices']]
    N = [(n[0] * c + n[2] * sn, n[1], -n[0] * sn + n[2] * c) for n in data['normals']]
    mb.add(V, data['triangles'], N, data['colors'], data['uvs'])

_FACES = [
    ((1, 0, 0),  [(1, -1, -1), (1, 1, -1), (1, 1, 1), (1, -1, 1)]),
    ((-1, 0, 0), [(-1, -1, 1), (-1, 1, 1), (-1, 1, -1), (-1, -1, -1)]),
    ((0, 1, 0),  [(-1, 1, -1), (-1, 1, 1), (1, 1, 1), (1, 1, -1)]),
    ((0, -1, 0), [(-1, -1, 1), (-1, -1, -1), (1, -1, -1), (1, -1, 1)]),
    ((0, 0, 1),  [(1, -1, 1), (1, 1, 1), (-1, 1, 1), (-1, -1, 1)]),
    ((0, 0, -1), [(-1, -1, -1), (-1, 1, -1), (1, 1, -1), (1, -1, -1)]),
]

def box(mb, c, s, col, tile=None):
    cx, cy, cz = c; sx, sy, sz = s
    if hasattr(mb, 'at'): mb.at = (cx, cz)
    for n, corners in _FACES:
        vs, uvs = [], []
        for (a, b, d) in corners:
            vs.append((cx + a * sx / 2, cy + b * sy / 2, cz + d * sz / 2))
            if tile and n[1] == 0:
                horiz = d if n[0] != 0 else a
                ext = sz if n[0] != 0 else sx
                uvs.append(((horiz + 1) / 2 * ext / tile[0], (b + 1) / 2 * sy / tile[1]))
            else:
                uvs.append((0.03, 0.03))
        mb.add(vs, [(0, 1, 2), (0, 2, 3)], [n] * 4, [col] * 4, uvs)

def cylx(mb, cx, cy, cz, r, width, col, seg=22):
    v, t, n, c = [], [], [], []
    for j in range(seg):
        a = 2 * math.pi * j / seg
        y, z = math.cos(a), math.sin(a)
        v.append((cx - width / 2, cy + r * y, cz + r * z)); n.append((0, y, z)); c.append(col)
        v.append((cx + width / 2, cy + r * y, cz + r * z)); n.append((0, y, z)); c.append(col)
    for j in range(seg):
        a0, a1 = 2 * j, (2 * ((j + 1) % seg))
        t += [(a0, a0 + 1, a1 + 1), (a0, a1 + 1, a1)]
    o = len(v)
    for side in (-1, 1):
        base = len(v)
        v.append((cx + side * width / 2, cy, cz)); n.append((side, 0, 0)); c.append(col)
        for j in range(seg):
            a = 2 * math.pi * j / seg
            v.append((cx + side * width / 2, cy + r * math.cos(a), cz + r * math.sin(a)))
            n.append((side, 0, 0)); c.append(col)
        for j in range(seg):
            t.append((base, base + 1 + j, base + 1 + (j + 1) % seg))
    mb.add(v, t, n, c)

def octa(mb, cx, cy, cz, rx, ry, rz, col):
    if hasattr(mb, 'at'): mb.at = (cx, cz)
    for sx in (-1, 1):
        for sy in (-1, 1):
            for sz in (-1, 1):
                vs = [(cx + sx * rx, cy, cz), (cx, cy + sy * ry, cz), (cx, cy, cz + sz * rz)]
                nn = _norm((sx / rx, sy / ry, sz / rz))
                mb.add(vs, [(0, 1, 2)], [nn] * 3, [col] * 3)

def loft(mb, L, zc, shape, color, n=48, M=28, p=3.2, nzk=1.0):
    """smooth superellipse loft along z. shape(t)->(halfwidth, y0, y1); color(t,ca,sa)->rgba"""
    V, N, C, T = [], [], [], []
    yc_list = []
    for i in range(n + 1):
        t = i / n
        w, y0, y1 = shape(t)
        w = max(w, 1e-3)
        yc = (y0 + y1) / 2
        hh = max((y1 - y0) / 2, 1e-3)
        yc_list.append(yc)
        z = zc + (t - 0.5) * L
        for j in range(M):
            a = 2 * math.pi * j / M
            ca, sa = math.cos(a), math.sin(a)
            x = w * _sgn(ca) * abs(ca) ** (2 / p)
            y = yc + hh * _sgn(sa) * abs(sa) ** (2 / p)
            nx = _sgn(ca) * abs(ca) ** (2 - 2 / p) / w
            ny = _sgn(sa) * abs(sa) ** (2 - 2 / p) / hh
            nz = (2 * t - 1) ** 3 * nzk * 0.9
            V.append((x, y, z)); N.append(_norm((nx, ny, nz))); C.append(color(t, ca, sa))
    for i in range(n):
        for j in range(M):
            j2 = (j + 1) % M
            a, b = i * M + j, i * M + j2
            c, d = (i + 1) * M + j2, (i + 1) * M + j
            T += [(a, b, c), (a, c, d)]
    for end, nzv in ((0, -1.0), (n, 1.0)):
        t = end / n
        w, y0, y1 = shape(t)
        ci = len(V)
        V.append((0.0, yc_list[end], zc + (t - 0.5) * L)); N.append((0, 0, nzv)); C.append(color(t, 0.0, 0.0))
        for j in range(M):
            T.append((ci, end * M + j, end * M + (j + 1) % M))
    mb.add(V, T, N, C)

CAR_SPECS = [
    dict(name='Supercar',    L=4.5, W=1.95, bh=0.46, ch=0.40, cl=1.75, cz=-0.25, r=0.36, hood=0.14, rear=0.05, cabw=0.74, p=3.6, wing=True,  splitter=True,  stripe=False, glow=False),
    dict(name='Muscle',      L=4.9, W=2.00, bh=0.72, ch=0.56, cl=2.00, cz=-0.55, r=0.42, hood=0.04, rear=0.02, cabw=0.80, p=3.0, wing=False, splitter=False, stripe=True,  glow=False),
    dict(name='Tuner',       L=4.1, W=1.82, bh=0.62, ch=0.58, cl=2.00, cz=-0.15, r=0.36, hood=0.10, rear=0.04, cabw=0.82, p=3.2, wing=True,  splitter=True,  stripe=False, glow=True),
    dict(name='Hypercar',    L=4.7, W=2.10, bh=0.40, ch=0.36, cl=1.55, cz=-0.40, r=0.37, hood=0.12, rear=0.04, cabw=0.70, p=3.8, wing=True,  splitter=True,  stripe=True,  glow=True),
    dict(name='Rally Truck', L=4.7, W=2.00, bh=0.88, ch=0.70, cl=2.05, cz=-0.40, r=0.56, hood=0.05, rear=0.02, cabw=0.80, p=2.8, wing=False, splitter=False, stripe=False, glow=False, lightbar=True),
    dict(name='Sedan',       L=4.6, W=1.85, bh=0.66, ch=0.52, cl=2.30, cz=-0.25, r=0.38, hood=0.08, rear=0.05, cabw=0.80, p=3.1, wing=False, splitter=False, stripe=False, glow=False),
]

def cylz(mb, cx, cy, cz, r, length, col, seg=14):
    v, t, n, c = [], [], [], []
    for j in range(seg):
        a = 2 * math.pi * j / seg
        x, y = math.cos(a), math.sin(a)
        v.append((cx + r * x, cy + r * y, cz - length / 2)); n.append((x, y, 0)); c.append(col)
        v.append((cx + r * x, cy + r * y, cz + length / 2)); n.append((x, y, 0)); c.append(col)
    for j in range(seg):
        a0, a1 = 2 * j, 2 * ((j + 1) % seg)
        t += [(a0, a0 + 1, a1 + 1), (a0, a1 + 1, a1)]
    mb.add(v, t, n, c)

def spokes(mb, cx, cy, cz, r0, r1, width, col, count=5, side=1):
    # flat radial blades in the wheel plane (y-z), slightly proud of the rim face
    for k in range(count):
        a = 2 * math.pi * k / count
        ca, sa = math.cos(a), math.sin(a)
        pa, pb = -sa * 0.07 * r1, ca * 0.07 * r1
        x = cx + side * width / 2
        v = [(x, cy + ca * r0 - pa, cz + sa * r0 - pb), (x, cy + ca * r0 + pa, cz + sa * r0 + pb),
             (x, cy + ca * r1 + pa, cz + sa * r1 + pb), (x, cy + ca * r1 - pa, cz + sa * r1 - pb)]
        mb.add(v, [(0, 1, 2), (0, 2, 3)], [(side, 0, 0)] * 4, [col] * 4)

def build_car_body(mb, sp, col, lod=0):
    L, W, r = sp['L'], sp['W'], sp['r']
    clr = sp.get('clear', 0.17)
    belt = clr + sp['bh']; ch = sp['ch']
    cabw = W * sp['cabw']; cabl = sp['cl']; cabz = sp['cz']
    dark = (0.05, 0.05, 0.06, 1.0)
    glass = (0.07, 0.10, 0.15, 1.0)

    def body_shape(t):
        u = abs(2 * t - 1)
        taper = max(1 - u ** 5, 0.0) ** 0.5
        w = W / 2 * max(taper, 0.05)
        y0 = clr + 0.07 * u ** 3
        y1 = belt - sp['hood'] * sstep(0.55, 1.0, t) - sp['rear'] * sstep(0.35, 0.0, t)
        y1 = y0 + (y1 - y0) * (0.35 + 0.65 * taper)
        return w, y0, max(y1, y0 + 0.12)

    def body_color(t, ca, sa):
        if sa < -0.55:
            return dark
        k = 1.0 + 0.10 * max(0.0, sa)
        return (min(1, col[0] * k), min(1, col[1] * k), min(1, col[2] * k), 1.0)

    loft(mb, L, 0.0, body_shape, body_color, n=(22 if lod == 1 else 150 if lod == 2 else 64), M=(14 if lod == 1 else 72 if lod == 2 else 32), p=sp['p'], nzk=1.0)

    def cab_shape(t):
        u = 2 * t - 1
        au = abs(u)
        e = 1.8 if u > 0 else 2.7        # raked windshield, steeper rear glass
        w = cabw / 2 * (1 - 0.28 * au ** 2) * max(1 - au ** 6, 0.0) ** 0.5
        y1 = belt + ch * max(1 - au ** e, 0.0) ** 0.55 + 0.03
        return w, belt - 0.05, y1

    def cab_color(t, ca, sa):
        return col if sa > 0.55 else glass

    loft(mb, cabl, cabz, cab_shape, cab_color, n=(14 if lod == 1 else 90 if lod == 2 else 40), M=(12 if lod == 1 else 48 if lod == 2 else 26), p=2.7, nzk=0.8)

    wz = L / 2 - r - 0.40
    for sx in (-1, 1):
        for z in (wz, -wz):
            cylx(mb, sx * (W / 2 - 0.17), r, z, r, 0.34, (0.03, 0.03, 0.035, 1.0), seg=(10 if lod == 1 else 48 if lod == 2 else 22))
            cylx(mb, sx * (W / 2 - 0.15), r, z, r * 0.62, 0.34, (0.78, 0.79, 0.84, 1.0), seg=(10 if lod == 1 else 48 if lod == 2 else 22))
    if lod == 2:
        metal = (0.78, 0.79, 0.84, 1.0)
        for sx in (-1, 1):
            for z in (wz, -wz):
                xo = sx * (W / 2 - 0.17 + 0.17)
                spokes(mb, sx * (W / 2 - 0.15), r, z, r * 0.14, r * 0.60, 0.34, metal, 5, sx)
                cylx(mb, sx * (W / 2 - 0.30), r, z, r * 0.50, 0.04, (0.35, 0.35, 0.38, 1.0), seg=36)        # brake disc
                box(mb, (sx * (W / 2 - 0.30), r + r * 0.42, z), (0.07, r * 0.28, r * 0.34), (0.85, 0.1, 0.1, 1.0))  # caliper
        for sx in (-1, 1):                                                       # grille slats, plate, skirts, diffuser
            for k in range(5):
                box(mb, (sx * 0.0 + (k - 2) * W * 0.07, clr + 0.30, L / 2 * 0.925), (0.03, 0.14, 0.05), (0.55, 0.56, 0.6, 1.0))
        box(mb, (0, clr + 0.18, -L / 2 + 0.02), (0.52, 0.12, 0.02), (0.92, 0.92, 0.9, 1.0))       # rear plate
        box(mb, (0, clr + 0.18, L / 2 * 0.99), (0.52, 0.12, 0.02), (0.92, 0.92, 0.9, 1.0))        # front plate
        for sx in (-1, 1):
            box(mb, (sx * (W / 2 - 0.03), clr + 0.10, 0.0), (0.05, 0.10, L * 0.45), dark)          # side skirts
            cylz(mb, sx * 0.42, clr + 0.12, -L / 2 + 0.04, 0.065, 0.28, (0.7, 0.7, 0.74, 1.0), seg=14)  # exhaust tips
        box(mb, (0, clr + 0.08, -L / 2 + 0.2), (W * 0.7, 0.06, 0.5), dark)                        # diffuser
        box(mb, (0, belt + ch + 0.10, cabz - cabl * 0.35), (0.04, 0.22, 0.04), dark)               # antenna
    for sx in ((-1, 1) if lod != 1 else ()):   # mirrors
        box(mb, (sx * (cabw / 2 + 0.10), belt + 0.16, cabz + cabl * 0.28), (0.14, 0.10, 0.18), col)
        box(mb, (sx * (W / 2 - 0.02), clr + bh_mid(sp), 0.2), (0.06, sp['bh'] * 0.35, 0.9), dark)  # side intake
    box(mb, (0, clr + 0.30, L / 2 * 0.93), (W * 0.42, 0.16, 0.10), dark)                        # grille
    for sx in (-1, 1):
        box(mb, (sx * 0.42, clr + 0.10, -L / 2 + 0.05), (0.14, 0.14, 0.22), (0.35, 0.35, 0.38, 1.0))  # exhaust
    if sp['splitter']:
        box(mb, (0, clr + 0.02, L / 2 * 0.96), (W * 0.98, 0.04, 0.35), dark)
    if sp['wing']:
        for sx in (-1, 1):
            box(mb, (sx * W * 0.30, belt + 0.20, -L / 2 + 0.38), (0.07, 0.42, 0.10), dark)
        box(mb, (0, belt + 0.44, -L / 2 + 0.38), (W * 0.92, 0.05, 0.46), dark)
    if sp['stripe']:
        for sx in (-1, 1):
            box(mb, (sx * 0.17, belt + ch + 0.045, cabz - 0.05), (0.15, 0.012, cabl * 0.55), (0.95, 0.95, 0.97, 1.0))
    if sp.get('lightbar'):
        box(mb, (0, belt + ch + 0.12, cabz + cabl * 0.30), (W * 0.55, 0.10, 0.16), dark)

def bh_mid(sp):
    return sp['bh'] * 0.5

def build_car_lights(mb, sp):
    L, W = sp['L'], sp['W']
    clr = sp.get('clear', 0.17); belt = clr + sp['bh']
    def zf(x):
        u = max(0.0, 1 - (2 * abs(x) / W) ** 2) ** 0.2
        return u * L / 2
    for sx in (-1, 1):
        x = sx * W * 0.30
        box(mb, (x, clr + sp['bh'] * 0.62, zf(x) - 0.08), (0.46, 0.12, 0.16), (1.0, 0.97, 0.85, 1.0))
        box(mb, (x, clr + sp['bh'] * 0.60, -zf(x) + 0.08), (0.46, 0.10, 0.14), (1.0, 0.06, 0.05, 1.0))
    if sp['glow']:
        box(mb, (0, 0.10, 0), (W * 0.9, 0.03, L * 0.78), (0.0, 0.85, 1.0, 1.0))
    if sp.get('lightbar'):
        cabz, cabl, ch = sp['cz'], sp['cl'], sp['ch']
        box(mb, (0, belt + ch + 0.18, cabz + cabl * 0.30), (W * 0.5, 0.06, 0.12), (1.0, 0.98, 0.9, 1.0))

CAR_LIGHT = (0.35, 1.0, -0.15)

def car_data(sp, col, tint=(1, 1, 1), lod=0, bake=True):
    mb = MB()
    build_car_body(mb, sp, col, lod)
    if bake:
        mb.shade(CAR_LIGHT, 0.50, 0.62, spec=0.45, tint=tint)
    build_car_lights(mb, sp)
    return mb.data()

def person_data(shirt, pants, skin, hair, tint=(1, 1, 1), bake=True):
    mb = MB()
    box(mb, (-0.11, 0.42, 0), (0.17, 0.84, 0.2), pants)
    box(mb, (0.11, 0.42, 0), (0.17, 0.84, 0.2), pants)
    box(mb, (0, 1.12, 0), (0.46, 0.62, 0.26), shirt)
    box(mb, (-0.30, 1.10, 0), (0.12, 0.6, 0.16), shirt)
    box(mb, (0.30, 1.10, 0), (0.12, 0.6, 0.16), shirt)
    box(mb, (0, 1.62, 0), (0.26, 0.28, 0.26), skin)
    box(mb, (0, 1.74, -0.01), (0.28, 0.12, 0.28), hair)
    if bake:
        mb.shade((0.4, 1.0, -0.2), 0.6, 0.5, tint=tint)
    return mb.data()

PALETTE = [(0.78, 0.74, 0.68), (0.70, 0.72, 0.78), (0.62, 0.55, 0.50), (0.80, 0.80, 0.82),
           (0.55, 0.60, 0.66), (0.74, 0.62, 0.52), (0.60, 0.64, 0.58), (0.85, 0.82, 0.74)]

NEON = [(1.0, 0.15, 0.45, 1.0), (0.1, 0.9, 1.0, 1.0), (1.0, 0.75, 0.1, 1.0), (0.4, 1.0, 0.3, 1.0), (0.8, 0.3, 1.0, 1.0), (1.0, 0.4, 0.1, 1.0)]
AWN = [(0.75, 0.12, 0.12, 1.0), (0.12, 0.3, 0.7, 1.0), (0.15, 0.55, 0.25, 1.0), (0.85, 0.55, 0.1, 1.0), (0.9, 0.9, 0.88, 1.0)]

def _dim(c, k):
    return (min(1, c[0] * k), min(1, c[1] * k), min(1, c[2] * k), 1.0)

def _building(B, E, rnd, cx, cz, fx, fz, h, col, downtown):
    """detailed procedural building: storefront podium, tiers, ledges, pilasters, signs, roof gear"""
    y0 = 0.2
    ph = 4.2
    base = _dim(col, 0.78)
    box(B, (cx, y0 + ph / 2, cz), (fx + 0.4, ph, fz + 0.4), base, tile=(16, 14))
    glass = (0.10, 0.14, 0.20, 1.0)
    for sx, sz, w, d in ((0, 1, fx, fz), (0, -1, fx, fz), (1, 0, fz, fx), (-1, 0, fz, fx)):
        ox, oz = sx * (fx / 2 + 0.24), sz * (fz / 2 + 0.24)
        gx, gz = (w * 0.8, 0.06) if sz else (0.06, w * 0.8)
        if not _LITE[0]:
            box(B, (cx + ox, y0 + 1.7, cz + oz), (gx, 2.5, gz), glass)
            ax, az = (w * 0.86, 1.4) if sz else (1.4, w * 0.86)
            aoff = 0.7
            box(B, (cx + ox + sx * aoff, y0 + 3.3, cz + oz + sz * aoff), (ax, 0.12, az), rnd.choice(AWN))
        if rnd.random() < (0.45 if _LITE[0] else 0.8):
            sg = rnd.choice(NEON)
            sxx, szz = (w * 0.34, 0.1) if sz else (0.1, w * 0.34)
            box(E, (cx + ox * 1.01, y0 + 3.9, cz + oz * 1.01), (sxx, 0.55, szz), sg)
    top_y = y0 + ph
    kind = 'tiered' if (downtown and h > 22) else rnd.choice(('slab', 'slab', 'tiered', 'low'))
    if h < 14:
        kind = 'low'
    if kind == 'low':
        box(B, (cx, top_y + h / 2, cz), (fx, h, fz), col, tile=(16, 14))
        top = top_y + h
        for sx, sz in ((0, 1), (0, -1), (1, 0), (-1, 0)):      # parapet
            px, pz = cx + sx * (fx / 2 - 0.15), cz + sz * (fz / 2 - 0.15)
            box(B, (px, top + 0.35, pz), ((0.3, fz) if sx else (fx, 0.3))[0] if False else (0.3 if sx else fx, 0.7, fz if sx else 0.3), _dim(col, 0.85))
    elif kind == 'slab':
        box(B, (cx, top_y + h / 2, cz), (fx, h, fz), col, tile=(16, 14))
        top = top_y + h
        yy = top_y + 7.0
        while yy < top - 2:
            box(B, (cx, yy, cz), (fx + 0.35, 0.28, fz + 0.35), _dim(col, 1.12))
            yy += 7.0
        for px in ((-1, 1) if not _LITE[0] else ()):
            for pz in (-1, 1):
                box(B, (cx + px * fx / 2, top_y + h / 2, cz + pz * fz / 2), (0.55, h, 0.55), _dim(col, 0.7))
    else:  # tiered
        w1x, w1z = fx * 0.84, fz * 0.84
        h1 = h * 0.62
        box(B, (cx, top_y + h1 / 2, cz), (w1x, h1, w1z), col, tile=(16, 14))
        box(B, (cx, top_y + h1 + 0.2, cz), (w1x + 0.5, 0.4, w1z + 0.5), _dim(col, 1.15))
        h2 = h - h1
        w2x, w2z = fx * 0.56, fz * 0.56
        box(B, (cx, top_y + h1 + 0.4 + h2 / 2, cz), (w2x, h2, w2z), _dim(col, 0.95), tile=(16, 14))
        top = top_y + h1 + 0.4 + h2
        if h > 30:
            box(B, (cx, top + 5, cz), (0.25, 10, 0.25), (0.3, 0.3, 0.33, 1.0))
            box(E, (cx, top + 10.2, cz), (0.5, 0.5, 0.5), (1.0, 0.1, 0.1, 1.0))
    # roof gear
    if not _LITE[0]:
        box(B, (cx + fx * 0.15, top + 0.7, cz - fz * 0.1), (fx * 0.22, 1.4, fz * 0.18), (0.4, 0.4, 0.43, 1.0))
    if rnd.random() < (0.0 if _LITE[0] else 0.35):
        box(B, (cx - fx * 0.2, top + 1.4, cz + fz * 0.15), (2.0, 2.8, 2.0), (0.45, 0.32, 0.22, 1.0))
        octa(B, cx - fx * 0.2, top + 3.2, cz + fz * 0.15, 1.2, 0.7, 1.2, (0.35, 0.25, 0.18, 1.0))
    if downtown and h > 18 and rnd.random() < 0.5:
        sg = rnd.choice(NEON)
        box(B, (cx, top + 2.4, cz + fz * 0.35), (fx * 0.55, 0.3, 0.3), (0.2, 0.2, 0.22, 1.0))
        box(E, (cx, top + 3.6, cz + fz * 0.35 + 0.05), (fx * 0.5, 2.2, 0.15), sg)
    return top

class OffMB:
    """wraps a builder and shifts everything by (ox, oz) so a city can be built around its own origin"""
    def __init__(self, base, ox, oz):
        self.base, self.ox, self.oz = base, ox, oz
    @property
    def at(self):
        return self.base.at
    @at.setter
    def at(self, v):
        self.base.at = (v[0] + self.ox, v[1] + self.oz)
    def add(self, v, t, n, c, uv=None):
        self.base.add([(p[0] + self.ox, p[1], p[2] + self.oz) for p in v], t, n, c, uv)

def _near_cross(v, P, RW):
    m = (v + P / 2) % P - P / 2
    return abs(m) < RW / 2 + 1.5

def _add_city(Gb, Bb, EGb, EBb, ox, oz, N, rnd, P=72.0, RW=16.0):
    G, B, EG, EB = OffMB(Gb, ox, oz), OffMB(Bb, ox, oz), OffMB(EGb, ox, oz), OffMB(EBb, ox, oz)
    half = N * P / 2
    asphalt = (0.15, 0.15, 0.17, 1.0)
    curb = (0.58, 0.58, 0.58, 1.0)
    lines = [i * P for i in range(-N // 2, N // 2 + 1)]
    for c in lines:
        box(G, (c, 0.0, 0), (RW, 0.06, half * 2 + RW), asphalt)
        box(G, (0, 0.0, c), (half * 2 + RW, 0.06, RW), asphalt)

    def near_cross(v):
        m = (v + P / 2) % P - P / 2
        return abs(m) < RW / 2 + 1.5
    dash = (0.85, 0.75, 0.2, 1.0)
    edge = (0.8, 0.8, 0.8, 1.0)
    for c in lines:
        z = -half + 4
        while z < half:
            if not near_cross(z):
                box(G, (c, 0.045, z), (0.25, 0.02, 3.5), dash)
                box(G, (z, 0.045, c), (3.5, 0.02, 0.25), dash)
            z += 8
        for sd in (-1, 1):       # edge lines
            box(G, (c + sd * (RW / 2 - 0.5), 0.045, 0), (0.14, 0.02, half * 2), edge)
            box(G, (0, 0.045, c + sd * (RW / 2 - 0.5)), (half * 2, 0.02, 0.14), edge)
    white = (0.92, 0.92, 0.92, 1.0)
    prop_boxes = []
    for a_ in lines:
        for b_ in lines:
            d = RW / 2 + 1.6
            for sg in (-1, 1):
                for m in range(0 if _LITE[0] else 5):
                    o = -6.4 + m * 3.2
                    box(G, (a_ + o, 0.047, b_ + sg * d), (0.8, 0.02, 2.6), white)
                    box(G, (a_ + sg * d, 0.047, b_ + o), (2.6, 0.02, 0.8), white)
            for sx in (-1, 1):   # traffic lights on corners
                for sz in (-1, 1):
                    px, pz = a_ + sx * (RW / 2 + 0.9), b_ + sz * (RW / 2 + 0.9)
                    box(G, (px, 2.8, pz), (0.2, 5.6, 0.2), (0.18, 0.18, 0.2, 1.0))
                    box(G, (px, 5.5, pz), (0.5, 1.3, 0.5), (0.08, 0.08, 0.09, 1.0))
                    lc = rnd.choice(((1.0, 0.1, 0.1, 1.0), (0.1, 1.0, 0.2, 1.0), (1.0, 0.8, 0.1, 1.0)))
                    for fx_, fz_ in ((0, 1), (0, -1), (1, 0), (-1, 0)):
                        box(EG, (px + fx_ * 0.27, 5.5, pz + fz_ * 0.27), (0.12 if fx_ else 0.3, 0.3, 0.3 if fx_ else 0.12), lc)
                    prop_boxes.append((px - 0.45, pz - 0.45, px + 0.45, pz + 0.45))

    boxes, lots, paths, bld_boxes = [], [], [], []
    Bw = P - RW
    lampc = (0.2, 0.2, 0.22, 1.0)
    for i in range(-N // 2, N // 2):
        for j in range(-N // 2, N // 2):
            bx, bz = i * P + P / 2, j * P + P / 2
            box(G, (bx, 0.1, bz), (Bw, 0.2, Bw), curb)
            x0, z0, x1, z1 = bx - Bw / 2, bz - Bw / 2, bx + Bw / 2, bz + Bw / 2
            paths.append((x0 + 2.4, z0 + 2.4, x1 - 2.4, z1 - 2.4))
            dist = math.hypot(bx, bz) / half
            for lx in (-1, 1):
                for lz in (-1, 1):
                    cx, cz = bx + lx * 12.75, bz + lz * 12.75
                    if rnd.random() < 0.12 and dist > 0.3:
                        box(G, (cx, 0.215, cz), (22, 0.03, 22), (0.3, 0.52, 0.26, 1.0))
                        for _ in range(3):
                            tx, tz = cx + rnd.uniform(-7, 7), cz + rnd.uniform(-7, 7)
                            _tree(G, tx, tz)
                            prop_boxes.append((tx - 0.65, tz - 0.65, tx + 0.65, tz + 0.65))
                        continue
                    fx, fz = rnd.uniform(15, 21), rnd.uniform(15, 21)
                    h = rnd.uniform(9, 24) * (1 + 2.4 * max(0.0, 1 - dist * 1.2) ** 1.4)
                    pal = rnd.choice(PALETTE)
                    col = (pal[0], pal[1], pal[2], 1.0)
                    top = _building(B, EB, rnd, cx, cz, fx, fz, h, col, dist < 0.5)
                    bb = (cx - fx / 2 - 0.2, cz - fz / 2 - 0.2, cx + fx / 2 + 0.2, cz + fz / 2 + 0.2)
                    boxes.append(bb); bld_boxes.append(bb)
                    lots.append(dict(cx=cx, cz=cz, fx=fx, fz=fz, h=top))
            # street furniture along the edges
            for e in range(4):
                def pt(s, inset):
                    if e == 0:   return x0 + s, z0 + inset
                    if e == 1:   return x0 + s, z1 - inset
                    if e == 2:   return x0 + inset, z0 + s
                    return x1 - inset, z0 + s
                s_ = 8.0
                while s_ < Bw - 6:
                    px, pz = pt(s_, 1.0)
                    _tree(G, px, pz)
                    prop_boxes.append((px - 0.6, pz - 0.6, px + 0.6, pz + 0.6))
                    s_ += 16.0
                s_ = 16.0
                while s_ < Bw - 6:
                    px, pz = pt(s_, 0.6)
                    LAMPS.append((px + ox, pz + oz))
                    box(G, (px, 3.4, pz), (0.15, 6.4, 0.15), lampc)
                    box(G, (px, 6.5, pz), (0.9, 0.2, 0.4), (0.3, 0.3, 0.32, 1.0))
                    box(EG, (px, 6.38, pz), (0.7, 0.06, 0.25), (1.0, 0.92, 0.7, 1.0))
                    prop_boxes.append((px - 0.35, pz - 0.35, px + 0.35, pz + 0.35))
                    s_ += 32.0
                for _ in range(0 if _LITE[0] else 2):    # bins / hydrants / benches
                    s_ = rnd.uniform(6, Bw - 6)
                    px, pz = pt(s_, 1.9)
                    r_ = rnd.random()
                    if r_ < 0.4:
                        box(G, (px, 0.65, pz), (0.5, 0.9, 0.5), (0.15, 0.4, 0.2, 1.0))
                        prop_boxes.append((px - 0.4, pz - 0.4, px + 0.4, pz + 0.4))
                    elif r_ < 0.7:
                        box(G, (px, 0.55, pz), (0.28, 0.7, 0.28), (0.8, 0.1, 0.1, 1.0))
                        prop_boxes.append((px - 0.35, pz - 0.35, px + 0.35, pz + 0.35))
                    else:
                        box(G, (px, 0.55, pz), (1.6 if e < 2 else 0.5, 0.12, 0.5 if e < 2 else 1.6), (0.4, 0.28, 0.16, 1.0))
                        box(G, (px, 0.8, pz + (0.2 if e < 2 else 0)), (1.6 if e < 2 else 0.1, 0.4, 0.1 if e < 2 else 1.6), (0.4, 0.28, 0.16, 1.0))
                        prop_boxes.append((px - (0.9 if e < 2 else 0.4), pz - (0.4 if e < 2 else 0.9), px + (0.9 if e < 2 else 0.4), pz + (0.4 if e < 2 else 0.9)))
                if rnd.random() < 0.18:                  # bus stop
                    px, pz = pt(Bw / 2, 2.2)
                    ex, ez = (1, 0) if e < 2 else (0, 1)
                    for o in (-1.3, 1.3):
                        box(G, (px + ex * o, 1.2, pz + ez * o), (0.1, 2.4, 0.1), (0.25, 0.25, 0.28, 1.0))
                    box(G, (px, 2.45, pz), (3.2 if ex else 1.4, 0.12, 1.4 if ex else 3.2), (0.2, 0.3, 0.45, 1.0))
                    box(EG, (px, 1.6, pz + (0.0)), (0.9 if ex else 0.08, 1.3, 0.08 if ex else 0.9), (0.5, 0.85, 1.0, 1.0))
                    prop_boxes.append((px - 1.6, pz - 1.6, px + 1.6, pz + 1.6))

    sh = lambda b: (b[0] + ox, b[1] + oz, b[2] + ox, b[3] + oz)
    return dict(boxes=[sh(b) for b in boxes], prop_boxes=[sh(b) for b in prop_boxes], bld_boxes=[sh(b) for b in bld_boxes],
                lots=[dict(cx=l['cx'] + ox, cz=l['cz'] + oz, fx=l['fx'], fz=l['fz'], h=l['h']) for l in lots],
                paths=[sh(b) for b in paths], lines=lines, half=half, cx=ox, cz=oz)

# ---------------------------------------------------------------- the world: 4 cities, 3 rivers, 3 bridges
_LITE = [False]
EXT = 1100.0
BOUND = 980.0
CITIES = [dict(name='Apex City', cx=0.0, cz=0.0, N=6, parked=45),
          dict(name='Harbor Town', cx=640.0, cz=0.0, N=4, parked=22),
          dict(name='Northgate', cx=0.0, cz=640.0, N=4, parked=22),
          dict(name='Sunport', cx=0.0, cz=-700.0, N=6, parked=40)]
BRIDGES = [dict(name='Harbor Bridge', kind='suspension', axis='x', c=0.0, a0=300.0, a1=400.0),
           dict(name='Northgate Bridge', kind='arch', axis='z', c=0.0, a0=300.0, a1=400.0),
           dict(name='Sunport Bridge', kind='stayed', axis='z', c=0.0, a0=-400.0, a1=-300.0)]
ASPH = (0.15, 0.15, 0.17, 1.0)
DASH = (0.85, 0.75, 0.2, 1.0)
CONC = (0.62, 0.62, 0.64, 1.0)

def _bridge(G, EG, pb, br, RW):
    ax, c0, a0, a1, kind = br['axis'], br['c'], br['a0'], br['a1'], br['kind']
    L, mid = a1 - a0, (a0 + a1) / 2
    dw = RW + 3.0
    def Bx(a, y, off, la, ly, lc, col, mb=G):
        if ax == 'x':
            box(mb, (a, y, c0 + off), (la, ly, lc), col)
        else:
            box(mb, (c0 + off, y, a), (lc, ly, la), col)
    steel = {'suspension': (0.80, 0.22, 0.12, 1.0), 'arch': (0.85, 0.85, 0.88, 1.0), 'stayed': (0.92, 0.92, 0.9, 1.0)}[kind]
    Bx(mid, -0.18, 0, L, 0.3, dw, CONC)
    Bx(mid, 0.0, 0, L, 0.06, RW, ASPH)
    a = a0 + 4
    while a < a1 - 4:
        Bx(a, 0.045, 0, 3.5, 0.02, 0.25, DASH); a += 8
    for sd in (-1, 1):
        off = sd * (dw / 2 - 0.2)
        Bx(mid, 0.45, off, L, 0.9, 0.35, (0.78, 0.78, 0.8, 1.0))
        pb.append((a0, c0 + off - 0.25, a1, c0 + off + 0.25) if ax == 'x' else (c0 + off - 0.25, a0, c0 + off + 0.25, a1))
    a = a0 + 20
    while a < a1 - 10:
        Bx(a, -5.5, 0, 3.0, 11.0, dw - 4, CONC); a += 30
    side = dw / 2 + 1.2
    def line(p0, p1, off, th=0.3):
        n = max(2, int(math.hypot(p1[0] - p0[0], p1[1] - p0[1]) / 1.6))
        for j in range(n + 1):
            u = j / n
            Bx(p0[0] + (p1[0] - p0[0]) * u, p0[1] + (p1[1] - p0[1]) * u, off, 1.9, th, th, steel)
    if kind == 'suspension':
        t1, t2, H = a0 + L * 0.2, a0 + L * 0.8, 30.0
        for t in (t1, t2):
            for sd in (-1, 1):
                Bx(t, H / 2, sd * side, 2.2, H, 2.2, steel)
            Bx(t, H - 2, 0, 1.6, 1.4, dw + 4, steel)
            Bx(t, H * 0.55, 0, 1.4, 1.2, dw + 4, steel)
        def cy(a):
            if a < t1:
                u = (a - a0) / (t1 - a0); return 5 + (H - 5) * (1 - (1 - u) ** 2)
            if a > t2:
                u = (a1 - a) / (a1 - t2); return 5 + (H - 5) * (1 - (1 - u) ** 2)
            u = (a - mid) / ((t2 - t1) / 2); return 7 + (H - 7) * u * u
        a = a0
        k_ = 0
        while a <= a1:
            y = cy(a)
            for sd in (-1, 1):
                Bx(a, y, sd * side, 2.2, 0.42, 0.42, steel)
                if k_ % 5 == 0:
                    Bx(a, (y + 0.9) / 2, sd * side, 0.12, y - 0.9, 0.12, (0.7, 0.7, 0.72, 1.0))
            a += 1.5
            k_ += 1
    elif kind == 'stayed':
        H = 36.0
        for sd in (-1, 1):
            Bx(mid, H / 2, sd * side, 2.4, H, 2.4, steel)
        Bx(mid, H - 1, 0, 2.0, 1.4, dw + 4, steel)
        for sd in (-1, 1):
            for d in (-42, -34, -26, -18, -10, 10, 18, 26, 34, 42):
                line((mid, H - 2), (mid + d, 1.2), sd * side, 0.22)
    else:  # arch
        H = 24.0
        a = a0 + 2
        while a <= a1 - 2:
            y = 1.0 + H * (1 - ((a - mid) / (L / 2)) ** 2)
            for sd in (-1, 1):
                Bx(a, y, sd * side, 3.4, 1.0, 1.0, steel)
                if int(a - a0) % 9 < 2:
                    Bx(a, (y + 0.9) / 2, sd * side, 0.14, y - 0.9, 0.14, (0.7, 0.7, 0.72, 1.0))
            if int(a - a0) % 18 < 2:
                Bx(a, y, 0, 0.8, 0.8, dw + 2, steel)
            a += 3.0

def _highway(G, EG, pb, hw, RW, bridge, rnd):
    ax, c0, a0, a1 = hw['axis'], hw['c'], hw['a0'], hw['a1']
    def span(s0, s1):
        L, mid = s1 - s0, (s0 + s1) / 2
        def Bx(a, y, off, la, ly, lc, col, mb=G):
            if ax == 'x':
                box(mb, (a, y, c0 + off), (la, ly, lc), col)
            else:
                box(mb, (c0 + off, y, a), (lc, ly, la), col)
        Bx(mid, 0.0, 0, L, 0.06, RW, ASPH)
        a = s0 + 4
        while a < s1 - 4:
            Bx(a, 0.045, 0, 3.5, 0.02, 0.25, DASH); a += 8
        for sd in (-1, 1):
            Bx(mid, 0.045, sd * (RW / 2 - 0.5), L, 0.02, 0.14, (0.8, 0.8, 0.8, 1.0))
        a = s0 + 30
        while a < s1 - 10:
            for sd in (-1, 1):
                off = sd * (RW / 2 + 1.0)
                LAMPS.append((a, c0 + off) if ax == 'x' else (c0 + off, a))
                Bx(a, 3.4, off, 0.15, 6.4, 0.15, (0.2, 0.2, 0.22, 1.0))
                Bx(a, 6.5, off, 0.4, 0.2, 0.9, (0.3, 0.3, 0.32, 1.0))
                Bx(a, 6.38, off, 0.25, 0.06, 0.7, (1.0, 0.92, 0.7, 1.0), EG)
                pb.append((a - 0.35, c0 + off - 0.35, a + 0.35, c0 + off + 0.35) if ax == 'x' else (c0 + off - 0.35, a - 0.35, c0 + off + 0.35, a + 0.35))
            a += 60
    b0, b1 = bridge
    span(a0, b0); span(b1, a1)

def build_world(seed=7, light=(0.5, 0.85, 0.3), amb=0.55, k=0.55, tint=(1, 1, 1), lite=False, bake=True):
    _LITE[0] = bool(lite)
    del TREES[:]; del LAMPS[:]
    rnd = random.Random(seed)
    P, RW = 72.0, 16.0
    G, B, EG, EB = CMB(), CMB(), CMB(), CMB()
    grass = (0.26, 0.44, 0.21, 1.0)
    water = (0.12, 0.38, 0.58, 1.0)
    XE = [-EXT, 300.0, 400.0, EXT]
    ZE = [-EXT, -400.0, -300.0, 300.0, 400.0, EXT]
    corridors = [('x', 300.0, 0.0), ('x', 400.0, 0.0), ('z', 300.0, 0.0), ('z', 400.0, 0.0), ('z', -300.0, 0.0), ('z', -400.0, 0.0)]
    prop_boxes, waters, lands = [], [], []
    for xi in range(3):
        for zi in range(5):
            x0, x1, z0, z1 = XE[xi], XE[xi + 1], ZE[zi], ZE[zi + 1]
            cx, cz, w, d = (x0 + x1) / 2, (z0 + z1) / 2, x1 - x0, z1 - z0
            if xi % 2 == 0 and zi % 2 == 0:
                box(G, (cx, -6.0, cz), (w, 12.0, d), grass)
                lands.append((xi, zi, x0, z0, x1, z1))
            else:
                box(G, (cx, -6.1, cz), (w, 11.0, d), water)
                waters.append((x0, z0, x1, z1))
    def pieces(axis, c, a0, a1):
        iv = [(a0, a1)]
        for ax_, cc, g in corridors:
            if ax_ == axis and abs(cc - c) < 1e-6:
                g0, g1 = g - 10.0, g + 10.0
                nxt = []
                for s_, e_ in iv:
                    if g1 <= s_ or g0 >= e_:
                        nxt.append((s_, e_)); continue
                    if s_ < g0: nxt.append((s_, g0))
                    if g1 < e_: nxt.append((g1, e_))
                iv = nxt
        return iv
    wallc = (0.52, 0.52, 0.55, 1.0)
    for xi, zi, x0, z0, x1, z1 in lands:
        sides = []
        if xi > 0: sides.append(('x', x0, z0, z1, 1))
        if xi < 2: sides.append(('x', x1, z0, z1, -1))
        if zi > 0: sides.append(('z', z0, x0, x1, 1))
        if zi < 4: sides.append(('z', z1, x0, x1, -1))
        for axis, c, a0, a1, inward in sides:
            lo, hi = (c, c + 1.5) if inward > 0 else (c - 1.5, c)
            for s_, e_ in pieces(axis, c, a0, a1):
                if axis == 'x':
                    bb = (lo, s_, hi, e_); box(G, ((lo + hi) / 2, 0.3, (s_ + e_) / 2), (1.5, 0.6, e_ - s_), wallc)
                else:
                    bb = (s_, lo, e_, hi); box(G, ((s_ + e_) / 2, 0.3, (lo + hi) / 2), (e_ - s_, 0.6, 1.5), wallc)
                prop_boxes.append(bb)

    cities = []
    for cdef in CITIES:
        ct = _add_city(G, B, EG, EB, cdef['cx'], cdef['cz'], cdef['N'], rnd, P, RW)
        ct.update(name=cdef['name'], parked=(cdef['parked'] // 5 if _LITE[0] else cdef['parked']))
        cities.append(ct)
    byname = {c['name']: c for c in cities}
    A_, Hb, Nt, Sp = byname['Apex City'], byname['Harbor Town'], byname['Northgate'], byname['Sunport']
    e = RW / 2
    highways = [dict(axis='x', c=0.0, a0=A_['half'] + e, a1=Hb['cx'] - Hb['half'] - e, bridge=(300.0, 400.0)),
                dict(axis='z', c=0.0, a0=A_['half'] + e, a1=Nt['cz'] - Nt['half'] - e, bridge=(300.0, 400.0)),
                dict(axis='z', c=0.0, a0=Sp['cz'] + Sp['half'] + e, a1=-A_['half'] - e, bridge=(-400.0, -300.0))]
    for hw in highways:
        _highway(G, EG, prop_boxes, hw, RW, hw['bridge'], rnd)
    for br in BRIDGES:
        _bridge(G, EG, prop_boxes, br, RW)

    # countryside trees
    def blocked(x, z):
        for c in cities:
            if abs(x - c['cx']) < c['half'] + 45 and abs(z - c['cz']) < c['half'] + 45:
                return True
        for hw in highways:
            if hw['axis'] == 'x' and abs(z - hw['c']) < 16 and hw['a0'] - 5 < x < hw['a1'] + 5: return True
            if hw['axis'] == 'z' and abs(x - hw['c']) < 16 and min(hw['a0'], hw['a1']) - 5 < z < max(hw['a0'], hw['a1']) + 5: return True
        return False
    for xi, zi, x0, z0, x1, z1 in lands:
        for _ in range(14 if _LITE[0] else 55):
            x = rnd.uniform(max(x0, -BOUND) + 8, min(x1, BOUND) - 8)
            z = rnd.uniform(max(z0, -BOUND) + 8, min(z1, BOUND) - 8)
            if blocked(x, z):
                continue
            _tree(G, x, z)
            prop_boxes.append((x - 0.65, z - 0.65, x + 0.65, z + 0.65))

    if bake:
        G.shade(light, amb, k, tint=tint)
        B.shade(light, amb, k, tint=tint)
    G.merge(EG)
    B.merge(EB)

    # parked cars (low detail) on every city's streets
    lod_cache = {}
    for ct in cities:
        n = 0
        for Ln in ct['lines']:
            for vertical in (True, False):
                for sd in (-1, 1):
                    t = -ct['half'] + 10
                    while t < ct['half'] - 10 and n < ct['parked']:
                        t += rnd.uniform(10, 26)
                        if _near_cross(t, P, RW) or rnd.random() < 0.5:
                            continue
                        idx = rnd.randrange(len(CAR_SPECS))
                        cc = rnd.choice(((0.85, 0.05, 0.05, 1), (0.05, 0.25, 0.9, 1), (0.95, 0.75, 0.05, 1), (0.9, 0.9, 0.93, 1),
                                         (0.05, 0.05, 0.06, 1), (0.5, 0.5, 0.55, 1)))
                        if (idx, cc) not in lod_cache:
                            if bake:
                                lod_cache[(idx, cc)] = car_data(CAR_SPECS[idx], cc, tint, lod=1, bake=True)
                            else:
                                dd = car_data(CAR_SPECS[idx], (1, 1, 1, 1), tint, lod=1, bake=False)
                                dd['colors'] = [((cc[0], cc[1], cc[2], 0.925) if c[0] > 0.999 and c[1] > 0.999 and c[2] > 0.999 else c) for c in dd['colors']]
                                lod_cache[(idx, cc)] = dd
                        off = sd * (RW / 2 - 1.5)
                        Ls = CAR_SPECS[idx]['L'] / 2
                        if vertical:
                            x, z, rot = ct['cx'] + Ln + off, ct['cz'] + t, (0 if sd > 0 else 180)
                            ext = (x - 1.05, z - Ls, x + 1.05, z + Ls)
                        else:
                            x, z, rot = ct['cx'] + t, ct['cz'] + Ln + off, (90 if sd > 0 else 270)
                            ext = (x - Ls, z - 1.05, x + Ls, z + 1.05)
                        add_data(G, lod_cache[(idx, cc)], x, 0.03, z, rot)
                        prop_boxes.append(ext)
                        n += 1

    roads = []
    for ct in cities:
        h = ct['half'] + RW / 2
        for Ln in ct['lines']:
            roads.append(dict(along='z', c=ct['cx'] + Ln, a0=ct['cz'] - h, a1=ct['cz'] + h))
            roads.append(dict(along='x', c=ct['cz'] + Ln, a0=ct['cx'] - h, a1=ct['cx'] + h))
    for hw in highways:
        roads.append(dict(along=('x' if hw['axis'] == 'x' else 'z'), c=hw['c'], a0=min(hw['a0'], hw['a1']), a1=max(hw['a0'], hw['a1'])))
    all_boxes = list(prop_boxes)
    for ct in cities:
        all_boxes += ct['boxes'] + ct['prop_boxes']      # buildings AND trees/lamps/signals/bus stops/bins
        prop_boxes += ct['prop_boxes']
    prop_all = list(prop_boxes)
    return dict(G=G.data(), B=B.data(), boxes=all_boxes + [], prop_boxes=prop_all,
                bld_boxes=[b for ct in cities for b in ct['bld_boxes']],
                lots=[l for ct in cities for l in ct['lots']], paths=[p for ct in cities for p in ct['paths']],
                trees=list(TREES), lamps=list(LAMPS), roads=roads, cities=[dict(name=c['name'], cx=c['cx'], cz=c['cz'], half=c['half']) for c in cities],
                waters=waters, bridges=BRIDGES, highways=highways, bound=BOUND, P=P, RW=RW,
                half=BOUND, lines=[])

INSTANCE_TREES = False
TREES, LAMPS = [], []

def _tree(mb, x, z):
    if INSTANCE_TREES:
        TREES.append((x + getattr(mb, 'ox', 0.0), z + getattr(mb, 'oz', 0.0)))
        return
    box(mb, (x, 1.1, z), (0.35, 2.2, 0.35), (0.35, 0.25, 0.15, 1.0))
    octa(mb, x, 3.5, z, 1.7, 2.0, 1.7, (0.16, 0.42, 0.18, 1.0))
    if not _LITE[0]:
        octa(mb, x, 5.0, z, 1.2, 1.6, 1.2, (0.2, 0.5, 0.22, 1.0))
