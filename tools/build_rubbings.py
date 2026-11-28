#!/usr/bin/env python3
"""Rubbing glyphs (v0.3, user 2026-11-25「改成公版拓本截字……长宽比例要对」).

    python3 tools/build_rubbings.py [stele ...] [--debug DIR]

Reads tools/rubbings/<stele>/index.json + <字>.png (single-character crops of public-domain rubbings / scrolls, ink
black on white, cut to the ink box, never stretched) and writes app/src/main/assets/rubbings/<stele>.json:

  chars.<字>.strokes[i].polys   the rubbing's own ink, split per stroke, in glyph units (1024 em, y up, like Make Me a
                                Hanzi; centre (512, 388)) -> the outline the app draws, traces and clips ink to
  chars.<字>.strokes[i].median  the Make Me a Hanzi median of stroke i, fitted onto the rubbing's ink (order and count
                                come from Make Me a Hanzi; position and shape from the rubbing) -> the ghost brush path

Proportions: one scale per stele (glyph units per source pixel = 820 / the stele's median character size), so every
character keeps the rubbing's width : height and its size relative to its neighbours on the stele (一 stays flat, 書 tall).
Only when a character would overflow the em (long side > 960) is it shrunk, uniformly.

Only numpy + Pillow (no scipy / OpenCV on the build machines).
"""
import json
import math
import os
import sys
from collections import deque

import numpy as np
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "tools", "rubbings")
OUT = os.path.join(ROOT, "app", "src", "main", "assets", "rubbings")
GLYPHS = os.path.join(ROOT, "app", "src", "main", "assets", "strokes", "glyphs.json")
TYPICAL_EM = 820.0
MAX_EM = 960.0


# ---------------------------------------------------------------- image basics

def otsu(a):
    h = np.bincount(a.ravel(), minlength=256).astype(float)
    p = h / h.sum()
    w = np.cumsum(p)
    mu = np.cumsum(p * np.arange(256))
    with np.errstate(divide="ignore", invalid="ignore"):
        s = (mu[-1] * w - mu) ** 2 / (w * (1 - w))
    return int(np.nanargmax(s))


def components(mask):
    """4-connected labels (0 = background) and their sizes."""
    h, w = mask.shape
    lab = np.zeros((h, w), np.int32)
    sizes = [0]
    ys, xs = np.nonzero(mask)
    n = 0
    for y0, x0 in zip(ys, xs):
        if lab[y0, x0]:
            continue
        n += 1
        lab[y0, x0] = n
        q = deque([(y0, x0)])
        c = 0
        while q:
            y, x = q.popleft()
            c += 1
            for yy, xx in ((y - 1, x), (y + 1, x), (y, x - 1), (y, x + 1)):
                if 0 <= yy < h and 0 <= xx < w and mask[yy, xx] and not lab[yy, xx]:
                    lab[yy, xx] = n
                    q.append((yy, xx))
        sizes.append(c)
    return lab, np.array(sizes)


def ink_mask(img):
    a = np.asarray(img.convert("L"), dtype=np.uint8)
    t = otsu(a)
    m = a < t
    lab, sz = components(m)
    keep = sz >= max(12, 0.004 * m.sum())
    keep[0] = False
    m = keep[lab]
    # fill small holes (pits in the stone), never the counters of 口 / 日
    bl, bsz = components(~m)
    h, w = m.shape
    border = set(np.unique(np.concatenate([bl[0], bl[-1], bl[:, 0], bl[:, -1]])))
    for i in range(1, len(bsz)):
        if i not in border and bsz[i] < 0.0015 * h * w:
            m[bl == i] = True
    return m


def edt1d(f):
    n = len(f)
    d = np.zeros(n)
    v = np.zeros(n, int)
    z = np.zeros(n + 1)
    k = 0
    v[0] = 0
    z[0] = -1e20
    z[1] = 1e20
    for q in range(1, n):
        while True:
            s = ((f[q] + q * q) - (f[v[k]] + v[k] * v[k])) / (2 * q - 2 * v[k])
            if s <= z[k]:
                k -= 1
                continue
            break
        k += 1
        v[k] = q
        z[k] = s
        z[k + 1] = 1e20
    k = 0
    for q in range(n):
        while z[k + 1] < q:
            k += 1
        d[q] = (q - v[k]) ** 2 + f[v[k]]
    return d


def edt(mask):
    """Exact Euclidean distance from each ink pixel to the nearest paper pixel (Felzenszwalb)."""
    big = 1e12
    f = np.where(mask, big, 0.0)
    g = np.array([edt1d(col) for col in f.T]).T
    d = np.array([edt1d(row) for row in g])
    return np.sqrt(d)


# ---------------------------------------------------------------- geometry

def resample(p, step):
    p = np.asarray(p, float)
    if len(p) < 2:
        return p
    seg = np.hypot(*np.diff(p, axis=0).T)
    s = np.concatenate([[0], np.cumsum(seg)])
    if s[-1] < 1e-6:
        return p[:1]
    n = max(2, int(round(s[-1] / step)) + 1)
    t = np.linspace(0, s[-1], n)
    return np.stack([np.interp(t, s, p[:, 0]), np.interp(t, s, p[:, 1])], 1)


def smooth(p, r):
    if len(p) < 3 or r <= 0:
        return p
    out = p.copy()
    for i in range(1, len(p) - 1):
        a, b = max(0, i - r), min(len(p), i + r + 1)
        out[i] = p[a:b].mean(0)
    return out


def sample(D, x, y):
    h, w = D.shape
    xi = np.clip(np.round(x).astype(int), 0, w - 1)
    yi = np.clip(np.round(y).astype(int), 0, h - 1)
    v = D[yi, xi]
    return np.where((x < 0) | (y < 0) | (x > w - 1) | (y > h - 1), 0.0, v)


def refine(med, D, wpx):
    """Moves a median (crop px, y down) onto the ridge of the ink's distance field as a whole: the per-point pulls are
    smoothed along the stroke and capped, so the line slides onto the stroke instead of hopping between ridges where
    strokes cross."""
    p0 = resample(med, 2.0)
    p = p0.copy()
    R = max(3.0, 0.9 * wpx)
    offs = np.linspace(-R, R, int(2 * R) + 1)
    for it in range(10):
        t = np.gradient(p, axis=0)
        t /= np.maximum(np.hypot(t[:, 0], t[:, 1]), 1e-6)[:, None]
        nrm = np.stack([-t[:, 1], t[:, 0]], 1)
        xs = p[:, 0:1] + nrm[:, 0:1] * offs
        ys = p[:, 1:2] + nrm[:, 1:2] * offs
        drift = np.hypot(*(p - p0).T)[:, None]
        v = sample(D, xs, ys) - 0.04 * np.abs(offs) - 0.02 * drift
        j = np.argmax(v, 1)
        ok = sample(D, xs[np.arange(len(p)), j], ys[np.arange(len(p)), j]) > 0.5
        mv = np.where(ok, offs[j], 0.0)
        mv = smooth(mv[:, None], 6)[:, 0]
        mv = np.clip(mv * 0.5, -0.3 * wpx, 0.3 * wpx)
        p = p + nrm * mv[:, None]
        p = smooth(p, 2)
    # an end that jumped across paper to some other ink: cut it off at the gap
    inside = sample(D, p[:, 0], p[:, 1]) > 0.5
    n = len(p)
    out = np.nonzero(~inside)[0]
    if len(out) and inside.any():
        lo, hi = 0, n
        for i in out:
            if i < 0.35 * n and inside[i + 1:].any():
                lo = max(lo, i + 1)
            if i > 0.65 * n and inside[:i].any():
                hi = min(hi, i)
        if hi - lo >= 3:
            p = p[lo:hi]
    # pull loose ends back into the ink
    for end in (0, -1):
        for _ in range(len(p) // 3):
            if sample(D, p[[end], 0], p[[end], 1])[0] > 0.5 or len(p) < 4:
                break
            p = p[1:] if end == 0 else p[:-1]
    return resample(p, 2.0)


def seg_dist(P, A, B):
    """Distances from points P (N,2) to segments A->B (M,2): (N,M)."""
    AB = B - A
    L = np.maximum((AB ** 2).sum(1), 1e-9)
    t = ((P[:, None, :] - A[None]) * AB[None]).sum(2) / L[None]
    t = np.clip(t, 0, 1)
    Q = A[None] + t[..., None] * AB[None]
    return np.hypot(*(P[:, None, :] - Q).transpose(2, 0, 1))


MOORE = [(-1, 0), (-1, 1), (0, 1), (1, 1), (1, 0), (1, -1), (0, -1), (-1, -1)]


def trace(mask):
    """Outer boundaries of each 8-connected blob of [mask] as pixel-centre polygons (x, y)."""
    h, w = mask.shape
    pad = np.zeros((h + 2, w + 2), bool)
    pad[1:-1, 1:-1] = mask
    seen = np.zeros_like(pad)
    polys = []
    for y0, x0 in zip(*np.nonzero(pad)):
        if seen[y0, x0] or pad[y0, x0 - 1]:
            continue
        # only start on a blob not traced yet: flood it to mark
        q = deque([(y0, x0)])
        seen[y0, x0] = True
        size = 0
        while q:
            y, x = q.popleft()
            size += 1
            for dy, dx in MOORE:
                yy, xx = y + dy, x + dx
                if pad[yy, xx] and not seen[yy, xx]:
                    seen[yy, xx] = True
                    q.append((yy, xx))
        if size < 6:
            continue
        # Moore-neighbour tracing from the leftmost pixel of the top row of this blob
        start = (y0, x0)
        b = (y0, x0 - 1)
        cur = start
        out = [cur]
        for _ in range(4 * (h + w) * 8):
            d = MOORE.index((b[0] - cur[0], b[1] - cur[1]))
            nxt = None
            for k in range(1, 9):
                dy, dx = MOORE[(d + k) % 8]
                c = (cur[0] + dy, cur[1] + dx)
                if pad[c]:
                    nxt = c
                    pdy, pdx = MOORE[(d + k - 1) % 8]
                    b = (cur[0] + pdy, cur[1] + pdx)
                    break
            if nxt is None:
                break
            cur = nxt
            if cur == start and len(out) > 2:
                break
            out.append(cur)
        if len(out) >= 4:
            polys.append(np.array([(x - 1, y - 1) for y, x in out], float))
    return polys


def simplify(p, eps):
    if len(p) < 4:
        return p
    keep = np.zeros(len(p), bool)
    keep[0] = keep[-1] = True
    st = [(0, len(p) - 1)]
    while st:
        a, b = st.pop()
        if b <= a + 1:
            continue
        A, B = p[a], p[b]
        d = np.abs(np.cross(B - A, p[a + 1:b] - A)) / max(np.hypot(*(B - A)), 1e-9)
        i = int(np.argmax(d))
        if d[i] > eps:
            keep[a + 1 + i] = True
            st += [(a, a + 1 + i), (a + 1 + i, b)]
    return p[keep]


def chaikin(p):
    q = np.roll(p, -1, 0)
    return np.concatenate([np.stack([0.75 * p + 0.25 * q, 0.25 * p + 0.75 * q], 1).reshape(-1, 2)])


# ---------------------------------------------------------------- registration

def ridge(D, m):
    """The ink's centre band: pixels whose distance to the paper is (nearly) a local maximum."""
    h, w = D.shape
    pad = np.pad(D, 1)
    mx = np.max([pad[1 + dy:h + 1 + dy, 1 + dx:w + 1 + dx] for dy in (-1, 0, 1) for dx in (-1, 0, 1)], 0)
    r = m & (D >= mx - 0.45) & (D >= 1.0)
    ys, xs = np.nonzero(r)
    return np.stack([xs, ys], 1).astype(float), D[ys, xs]


def nearest(P, Q):
    """For each point of P the index of and distance to the nearest point of Q."""
    idx = np.empty(len(P), int)
    dist = np.empty(len(P))
    for c in range(0, len(P), 2000):
        d = ((P[c:c + 2000, None, :] - Q[None]) ** 2).sum(2)
        j = d.argmin(1)
        idx[c:c + 2000] = j
        dist[c:c + 2000] = np.sqrt(d[np.arange(len(j)), j])
    return idx, dist


def solve_affine(src, dst, wts, prior=None, lam=0.0):
    """Weighted least-squares 2x3 affine src -> dst, pulled towards [prior] with weight [lam]."""
    if len(src) < 3:
        return prior.copy() if prior is not None else np.array([[1.0, 0, 0], [0, 1.0, 0]])
    X = np.hstack([src, np.ones((len(src), 1))])
    W = wts[:, None]
    A = X.T @ (X * W)
    B = X.T @ (dst * W)
    if prior is not None and lam > 0:
        A = A + lam * np.eye(3)
        B = B + lam * prior.T
    return np.linalg.solve(A + 1e-6 * np.eye(3), B).T


def apply_affine(M, p):
    return p @ M[:, :2].T + M[:, 2]


def corners(p, ang=50.0):
    """Indices where a polyline turns by more than [ang] degrees over about +-3 points (local maxima only)."""
    n = len(p)
    out = []
    a = np.zeros(n)
    for i in range(3, n - 3):
        u = p[i] - p[i - 3]
        v = p[i + 3] - p[i]
        a[i] = abs(math.degrees(math.atan2(u[0] * v[1] - u[1] * v[0], u @ v)))
    for i in range(3, n - 3):
        if a[i] > ang and a[i] == a[max(0, i - 3):i + 4].max():
            out.append(i)
    return out


def register(strokes, R, wpx, init):
    """Two-sided ICP of the median strokes onto the ink ridge R: a global affine first, then one affine per stroke
    kept near the global one. Median -> ridge pulls every stroke onto ink; ridge -> median makes sure no ink is left
    without a stroke (so a stroke can't sit on its neighbour's ink while its own stroke stays empty)."""
    S = [init(s) for s in strokes]
    owner = np.concatenate([np.full(len(s), i) for i, s in enumerate(S)])
    G = np.array([[1.0, 0, 0], [0, 1.0, 0]])
    base = np.concatenate(S)
    # global
    for it in range(25):
        cur = apply_affine(G, base)
        j, d1 = nearest(cur, R)
        k, d2 = nearest(R, cur)
        src = np.concatenate([base, base[k]])
        dst = np.concatenate([R[j], R])
        wt = np.concatenate([1.0 / (1 + (d1 / wpx) ** 2), 1.0 / (1 + (d2 / wpx) ** 2)])
        G = solve_affine(src, dst, wt)
    # per stroke
    Ms = [G.copy() for _ in S]
    scale = max(1.0, float(np.median(np.hypot(*(base - base.mean(0)).T))))
    for it in range(25):
        cur = np.concatenate([apply_affine(Ms[i], s) for i, s in enumerate(S)])
        j, d1 = nearest(cur, R)
        k, d2 = nearest(R, cur)
        for i, s in enumerate(S):
            a = owner == i
            b = owner[k] == i
            src = np.concatenate([base[a], base[k[b]]])
            dst = np.concatenate([R[j[a]], R[b]])
            wt = np.concatenate([1.0 / (1 + (d1[a] / wpx) ** 2), 0.7 / (1 + (d2[b] / wpx) ** 2)])
            Ms[i] = solve_affine(src, dst, wt, G, lam=4.0 * len(src) / scale)
    # per segment: cut each stroke at its corners and let every piece find its own ink, kept near its stroke's affine
    pieces = []  # (stroke, start, end)
    for i, s in enumerate(S):
        cuts = [0]
        for c in corners(s):
            if c - cuts[-1] >= 3:
                cuts.append(c)
        if len(s) - 1 - cuts[-1] < 3 and len(cuts) > 1:
            cuts.pop()
        cuts.append(len(s) - 1)
        for a, b in zip(cuts[:-1], cuts[1:]):
            pieces.append((i, a, b))
    if len(pieces) > len(S):
        Ps = [Ms[i].copy() for i, a, b in pieces]
        pid = np.concatenate([np.full(b - a + 1, n) for n, (i, a, b) in enumerate(pieces)])
        pbase = np.concatenate([S[i][a:b + 1] for i, a, b in pieces])
        for it in range(20):
            cur = np.concatenate([apply_affine(Ps[n], S[i][a:b + 1]) for n, (i, a, b) in enumerate(pieces)])
            j, d1 = nearest(cur, R)
            k, d2 = nearest(R, cur)
            for n, (i, a, b) in enumerate(pieces):
                sel = pid == n
                selr = pid[k] == n
                src = np.concatenate([pbase[sel], pbase[k[selr]]])
                dst = np.concatenate([R[j[sel]], R[selr]])
                wt = np.concatenate([1.0 / (1 + (d1[sel] / wpx) ** 2), 0.7 / (1 + (d2[selr] / wpx) ** 2)])
                Ps[n] = solve_affine(src, dst, wt, Ms[i], lam=3.0 * len(src) / scale)
        out = []
        for i, s in enumerate(S):
            acc = np.zeros_like(s)
            cnt = np.zeros(len(s))
            for n, (ii, a, b) in enumerate(pieces):
                if ii == i:
                    acc[a:b + 1] += apply_affine(Ps[n], s[a:b + 1])
                    cnt[a:b + 1] += 1
            out.append(acc / cnt[:, None])
    else:
        out = [apply_affine(Ms[i], s) for i, s in enumerate(S)]
    cur = np.concatenate(out)
    _, d1 = nearest(cur, R)
    _, d2 = nearest(R, cur)
    # a short stroke whose own affine collapsed it (a dot squeezed to a point) keeps the global placement
    glob = [apply_affine(G, s) for s in S]
    plen_ = lambda q: float(np.hypot(*np.diff(q, axis=0).T).sum()) if len(q) > 1 else 0.0
    out = [o if plen_(o) >= 0.4 * plen_(g) else g for o, g in zip(out, glob)]
    return out, float(np.mean(d1) / wpx), float(np.mean(d2) / wpx)


def register_cpd(strokes, R, wpx, init, beta_k=0.22, lam=3.0, iters=60):
    """Coherent point drift (Myronenko & Song 2010, non-rigid): the median points move together, as one smooth
    deformation, until the ink ridge is explained by them. Unlike the per-stroke ICP a stroke cannot wander off to a
    neighbour's ink on its own: strokes that are close move alike. Starts from the global affine ICP."""
    S = [init(s) for s in strokes]
    base = np.concatenate(S)
    G0 = np.array([[1.0, 0, 0], [0, 1.0, 0]])
    for it in range(25):
        cur = apply_affine(G0, base)
        j, d1 = nearest(cur, R)
        k, d2 = nearest(R, cur)
        src = np.concatenate([base, base[k]])
        dst = np.concatenate([R[j], R])
        wt = np.concatenate([1.0 / (1 + (d1 / wpx) ** 2), 1.0 / (1 + (d2 / wpx) ** 2)])
        G0 = solve_affine(src, dst, wt)
    Y = apply_affine(G0, base)
    X = R if len(R) <= 1800 else R[np.linspace(0, len(R) - 1, 1800).astype(int)]
    size = float(max(np.ptp(X[:, 0]), np.ptp(X[:, 1]), 1.0))
    T = Y.copy()
    for beta in (beta_k * size, 0.5 * beta_k * size):
        Y0 = T.copy()
        M, N = len(Y0), len(X)
        Gk = np.exp(-((Y0[:, None, :] - Y0[None]) ** 2).sum(2) / (2 * beta * beta))
        W = np.zeros((M, 2))
        sig2 = float(((X[None] - Y0[:, None]) ** 2).sum() / (2 * M * N))
        sig2 = min(sig2, (1.5 * wpx) ** 2)
        w = 0.1
        for it in range(iters):
            T = Y0 + Gk @ W
            d = ((X[None] - T[:, None]) ** 2).sum(2)
            Pm = np.exp(-d / (2 * sig2))
            c = 2 * math.pi * sig2 * w / (1 - w) * M / N
            Pm = Pm / (Pm.sum(0, keepdims=True) + c)
            P1 = Pm.sum(1)
            Np = P1.sum()
            if Np < 1e-6:
                break
            A = P1[:, None] * Gk + lam * sig2 * np.eye(M)
            B = Pm @ X - P1[:, None] * Y0
            W = np.linalg.solve(A, B)
            T = Y0 + Gk @ W
            Pt1 = Pm.sum(0)
            sig2 = float((Pt1 @ (X ** 2).sum(1) - 2 * (Pm @ X * T).sum() + P1 @ (T ** 2).sum(1)) / (2 * Np))
            if sig2 < (0.12 * wpx) ** 2:
                sig2 = (0.12 * wpx) ** 2
                break
    out = []
    a = 0
    for s in S:
        out.append(T[a:a + len(s)])
        a += len(s)
    cur = np.concatenate(out)
    _, d1 = nearest(cur, R)
    _, d2 = nearest(R, cur)
    return out, float(np.mean(d1) / wpx), float(np.mean(d2) / wpx)



# ---------------------------------------------------------------- one character

def build_char(png, meds_em, scale_em_per_crop_px):
    img = Image.open(png)
    m = ink_mask(img)
    ys, xs = np.nonzero(m)
    if len(xs) == 0:
        return None, "no ink"
    x0, x1, y0, y1 = xs.min(), xs.max() + 1, ys.min(), ys.max() + 1
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    k = scale_em_per_crop_px
    if max(x1 - x0, y1 - y0) * k > MAX_EM:
        k = MAX_EM / max(x1 - x0, y1 - y0)
    D = edt(m)
    wpx = 2 * float(np.percentile(D[m], 90))
    # stone specks the crop left (small, thin blobs; a real dot is small but thick) don't steer the registration;
    # they stay in the ink and are dropped later only if no stroke claims them
    blobs, bsz = components(m)
    solid = m.copy()
    for i in range(1, len(bsz)):
        dm = D[blobs == i].max()
        if dm < 0.3 * wpx or bsz[i] < 0.004 * m.sum() or (bsz[i] < 0.015 * m.sum() and dm < 0.42 * wpx):
            solid[blobs == i] = False
    # a small blob standing well away from all other ink is a speck too, however thick (a real dot of that size sits
    # among its strokes): left in, it drags a stroke's median out to it and stretches the character's box
    big = [i for i in range(1, len(bsz)) if solid[blobs == i].any() and bsz[i] >= 0.025 * m.sum()]
    if big:
        bm = np.isin(blobs, big)
        bys, bxs = np.nonzero(bm)
        for i in range(1, len(bsz)):
            if i in big or not solid[blobs == i].any():
                continue
            iy, ix = np.nonzero(blobs == i)
            gap = float(edt(~(solid & (blobs != i)))[iy, ix].min())
            outside = ix.min() > bxs.max() or ix.max() < bxs.min() or iy.min() > bys.max() or iy.max() < bys.min()
            if (bsz[i] < 0.012 * m.sum() and gap > 1.0 * wpx) or (outside and gap > 1.5 * wpx):
                solid[blobs == i] = False
    if solid.any():
        sy_, sx_ = np.nonzero(solid)
        x0, x1, y0, y1 = sx_.min(), sx_.max() + 1, sy_.min(), sy_.max() + 1
        cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
        k = scale_em_per_crop_px
        if max(x1 - x0, y1 - y0) * k > MAX_EM:
            k = MAX_EM / max(x1 - x0, y1 - y0)

    def to_em(p):
        return np.stack([512 + (p[:, 0] - cx) * k, 388 + (cy - p[:, 1]) * k], 1)

    # Make Me a Hanzi medians (y up) -> crop px: start from a per-axis fit of their box to the ink box shrunk by half
    # a stroke, then register onto the ink's centre band
    allm = np.concatenate([np.asarray(s, float) for s in meds_em])
    mx0, my0 = allm.min(0)
    mx1, my1 = allm.max(0)
    hw = 0.5 * wpx
    ix0, ix1, iy0, iy1 = x0 + hw, x1 - hw, y0 + hw, y1 - hw
    sx = (ix1 - ix0) / max(mx1 - mx0, 1)
    sy = (iy1 - iy0) / max(my1 - my0, 1)
    if mx1 - mx0 < 60:
        sx = sy
    if my1 - my0 < 60:
        sy = sx
    mcx, mcy = (mx0 + mx1) / 2, (my0 + my1) / 2
    icx, icy = (ix0 + ix1) / 2, (iy0 + iy1) / 2

    def init(s):
        s = resample(np.asarray(s, float), 6.0 / max(sx, sy, 1e-3))
        return np.stack([icx + (s[:, 0] - mcx) * sx, icy - (s[:, 1] - mcy) * sy], 1)

    R, _ = ridge(D, solid)
    if len(R) < 10:
        return None, "no ridge"
    def finish(reg, c1, c2):
        fitted = []
        for f in reg:
            g = refine(f, D, wpx)
            # a refinement that ate the stroke (ends trimmed to nothing) keeps the registered line
            fitted.append(g if len(g) >= 2 and np.hypot(*np.diff(g, axis=0).T).sum() >= 0.5 * np.hypot(*np.diff(f, axis=0).T).sum() else f)

        # split the ink: every ink pixel belongs to the stroke whose median is nearest
        P = np.stack([xs, ys], 1).astype(float)
        A = np.concatenate([f[:-1] for f in fitted])
        B = np.concatenate([f[1:] for f in fitted])
        owner = np.concatenate([np.full(len(f) - 1, i) for i, f in enumerate(fitted)])
        best = np.full(len(P), 1e18)
        lab = np.zeros(len(P), int)
        for c in range(0, len(P), 4000):
            d = seg_dist(P[c:c + 4000], A, B)
            j = d.argmin(1)
            best[c:c + 4000] = d[np.arange(len(j)), j]
            lab[c:c + 4000] = owner[j]
        # a stroke that won no ink (a neighbour's median sits closer everywhere) takes the ink right on its own median
        for i, f in enumerate(fitted):
            if (lab == i).any():
                continue
            A1, B1 = f[:-1], f[1:]
            if len(A1) == 0:
                continue
            di = np.concatenate([seg_dist(P[c:c + 4000], A1, B1).min(1) for c in range(0, len(P), 4000)])
            lab[di <= 0.45 * wpx] = i
        L = np.full(m.shape, -1, int)
        # specks on the stone: drop a whole blob only when all of it is far from every stroke
        blobs, _ = components(m)
        bl = blobs[ys, xs]
        close = np.zeros(bl.max() + 1, bool)
        np.maximum.at(close, bl, best <= 0.6 * wpx)
        # every substantial blob is the character's ink, whatever the fit says; a small thin one is kept only when it
        # hugs a substantial one (a weathered stroke breaking up) and some stroke claims it, else it is a speck
        Ds = edt(~solid) if solid.any() else np.zeros_like(D)
        hug = np.zeros(bl.max() + 1)
        np.maximum.at(hug, bl, -Ds[ys, xs])
        hugs = (-hug) <= 0.5 * wpx
        keep = solid[ys, xs] | (close[bl] & hugs[bl])
        L[ys[keep], xs[keep]] = lab[keep]

        # a median must not cross bare paper to reach a scrap of ink (or nothing) at one of its ends: the brush would
        # be dragged there. Cut such an end back to the stroke's main piece; the scrap stays the stroke's ink.
        # A gap between two real pieces of a weathered stroke is left alone.
        for i, fm in enumerate(fitted):
            mi = L == i
            tot = int(mi.sum())
            if tot == 0 or len(fm) < 2:
                continue
            cb, cs = components(mi)
            if len(cs) < 2:
                continue
            main = 1 + int(np.argmax(cs[1:]))
            fr = resample(fm, max(1.0, 0.15 * wpx))
            if len(fr) < 4:
                continue
            py, px_ = np.nonzero(mi)
            Pi = np.stack([px_, py], 1).astype(float)
            cid = cb[py, px_]
            if len(Pi) > 4000:
                pick = np.linspace(0, len(Pi) - 1, 4000).astype(int)
                Pi, cid = Pi[pick], cid[pick]
            jn, dd = nearest(fr, Pi)
            on = dd <= 0.6 * wpx
            comp = np.where(on, cid[jn], 0)
            onmain = np.nonzero(comp == main)[0]
            if len(onmain) == 0:
                continue
            step = float(np.hypot(*np.diff(fr, axis=0).T).mean())

            def scrap(sel):
                """The end [sel] of the median is to go: a long run off the ink in it, and little ink on it."""
                if len(sel) == 0:
                    return False
                run = 0
                worst = 0
                for o in on[sel]:
                    run = 0 if o else run + 1
                    worst = max(worst, run)
                if worst * step < 1.5 * wpx:
                    return False
                ids = set(int(c) for c in comp[sel] if c > 0 and c != main)
                return sum(int(cs[c]) for c in ids) < 0.12 * tot

            a, b = 0, len(fr) - 1
            if scrap(np.arange(0, onmain[0])):
                a = int(onmain[0])
            if scrap(np.arange(onmain[-1] + 1, len(fr))):
                b = int(onmain[-1])
            if (a, b) != (0, len(fr) - 1) and b - a >= 2 and (b - a) * step >= 0.5 * wpx:
                fitted[i] = fr[a:b + 1]

        strokes = []
        for i, f in enumerate(fitted):
            polys = []
            mi = L == i
            area = mi.sum()
            for poly in trace(mi):
                if len(poly) < max(8, 0.02 * math.sqrt(area) * 4):
                    continue
                poly = simplify(chaikin(chaikin(poly)), 0.6)
                if len(poly) >= 3:
                    polys.append(np.round(to_em(poly)).astype(int).tolist())
            strokes.append({"polys": polys, "median": np.round(to_em(resample(f, 6.0))).astype(int).tolist()})

        on = np.concatenate([sample(D, f[:, 0], f[:, 1]) > 0.5 for f in fitted])
        q = {
            "onInk": round(float(on.mean()), 3),
            "c1": round(c1, 3),
            "c2": round(c2, 3),
            "dropped": round(float(1 - keep.mean()), 3),
            "empty": [i for i, s in enumerate(strokes) if not s["polys"]],
        }
        # how well the split holds stroke by stroke: the longest run of a median off its own ink, ink far from the
        # median it was given to, strokes without ink
        offrun = 0.0
        for i, fm in enumerate(fitted):
            sel = keep & (lab == i)
            if not sel.any():
                continue
            Pi = P[sel]
            if len(Pi) > 3000:
                Pi = Pi[np.linspace(0, len(Pi) - 1, 3000).astype(int)]
            fr = resample(fm, max(1.0, 0.15 * wpx))
            _, dd = nearest(fr, Pi)
            run = 0
            w_ = 0
            for o in dd > 0.6 * wpx:
                run = run + 1 if o else 0
                w_ = max(w_, run)
            offrun = max(offrun, w_ * 0.15)
        far = float((best[keep] > 0.8 * wpx).mean()) if keep.any() else 1.0
        q["offRun"] = round(offrun, 2)
        q["far"] = round(far, 3)
        score = offrun + 12.0 * far + 2.0 * len(q["empty"]) + 2.0 * (1 - q["onInk"])
        return strokes, q, (m, L, fitted), score

    cands = [("icp", register(meds_em, R, wpx, init))]
    for bk in (0.22, 0.35):
        try:
            cands.append(("cpd%.2f" % bk, register_cpd(meds_em, R, wpx, init, beta_k=bk)))
        except np.linalg.LinAlgError:
            pass
    done = [(name, finish(*reg)) for name, reg in cands]
    name, (strokes, q, dbg, score) = min(done, key=lambda t: t[1][3])
    q["fit"] = name
    q["score"] = round(score, 2)
    box = [round(float(v)) for v in (512 + (x0 - cx) * k, 388 + (cy - y1) * k, 512 + (x1 - cx) * k, 388 + (cy - y0) * k)]
    return {"strokes": strokes, "box": box, "aspect": round((x1 - x0) / (y1 - y0), 3), "q": q}, dbg


def debug_png(path, ch, m, L, fitted):
    h, w = m.shape
    pal = np.array([(230, 60, 60), (60, 150, 230), (60, 180, 90), (230, 160, 40), (150, 80, 200), (40, 190, 190), (200, 90, 140), (120, 120, 40),
                    (90, 90, 220), (220, 120, 90), (60, 120, 120), (180, 60, 200), (100, 200, 60), (200, 200, 60)], np.uint8)
    rgb = np.full((h, w, 3), 255, np.uint8)
    ink = L >= 0
    rgb[ink] = pal[L[ink] % len(pal)]
    im = Image.fromarray(rgb)
    d = ImageDraw.Draw(im)
    for i, f in enumerate(fitted):
        d.line([tuple(p) for p in f], fill=(0, 0, 0), width=2)
        d.text(tuple(f[0] + 3), str(i + 1), fill=(0, 0, 0))
    im.save(path)


def main():
    args = sys.argv[1:]
    dbg = None
    if "--debug" in args:
        i = args.index("--debug")
        dbg = args[i + 1]
        del args[i:i + 2]
        os.makedirs(dbg, exist_ok=True)
    steles = args or sorted(d for d in os.listdir(SRC) if os.path.isfile(os.path.join(SRC, d, "index.json")))
    G = json.load(open(GLYPHS, encoding="utf-8"))["chars"]
    os.makedirs(OUT, exist_ok=True)
    for st in steles:
        idx = json.load(open(os.path.join(SRC, st, "index.json"), encoding="utf-8"))
        chars = idx["chars"]
        # one scale per stele: the median ink long side in source pixels -> TYPICAL_EM
        longs = {}
        for ch, c in chars.items():
            png = os.path.join(SRC, st, ch + ".png")
            if not os.path.exists(png):
                continue
            im = Image.open(png)
            src_w = c["box"][2] - c["box"][0]
            crop_per_src = im.width / max(src_w, 1)
            m = ink_mask(im)
            ys, xs = np.nonzero(m)
            if len(xs):
                longs[ch] = (max(xs.max() - xs.min() + 1, ys.max() - ys.min() + 1) / crop_per_src, crop_per_src)
        typical = float(np.median([v[0] for v in longs.values()]))
        out = {"_source": {k: v for k, v in idx.items() if k != "chars"},
               "_conversion": "tools/build_rubbings.py: ink of the single-character crop in tools/rubbings/%s, split per stroke "
                              "by the nearest Make Me a Hanzi median fitted onto the ink; one scale per stele (%.1f source px = %d units)"
                              % (st, typical, TYPICAL_EM),
               "chars": {}}
        bad = []
        for ch, (lng, crop_per_src) in sorted(longs.items()):
            if ch not in G:
                bad.append((ch, "no Make Me a Hanzi median"))
                continue
            k = TYPICAL_EM / typical / crop_per_src
            r, d = build_char(os.path.join(SRC, st, ch + ".png"), G[ch], k)
            if r is None:
                bad.append((ch, d))
                continue
            r["source"] = {kk: chars[ch].get(kk) for kk in ("page", "box", "srcSize", "form", "note") if kk in chars[ch]}
            if "source" in chars[ch]:
                r["source"]["file"] = chars[ch]["source"]
            out["chars"][ch] = r
            if dbg:
                debug_png(os.path.join(dbg, "%s_%s.png" % (st, ch)), ch, *d)
            if r["q"]["onInk"] < 0.9 or r["q"]["c1"] > 0.35 or r["q"]["c2"] > 0.35 or r["q"]["dropped"] > 0.02 or r["q"]["empty"]:
                bad.append((ch, "fit %s" % r["q"]))
        with open(os.path.join(OUT, st + ".json"), "w", encoding="utf-8") as f:
            json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
        print("%s: %d chars, typical %.1f px%s" % (st, len(out["chars"]), typical, "".join("\n  check %s %s" % b for b in bad)))


if __name__ == "__main__":
    main()
