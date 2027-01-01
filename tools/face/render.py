#!/usr/bin/env python3
"""빌레 얼굴의 재질을 계산해 app의 그림 층(귀·몸·바이저)으로 저장한다. 눈은 움직여서 앱이 그린다.
앱 아이콘에 쓸 눈까지 그린 얼굴은 docs/ville-face.png로 저장한다(아이콘 굽기: tools/icons/render-launcher.js).

모양과 좌표는 VilleFaceArt.kt와 같다(한 변 176, 원점은 구체 가운데). 바꾸면 둘 다 바꾼다.
필요: pip install numpy scipy pillow / 실행: python3 tools/face/render.py
"""
import sys
from pathlib import Path
import numpy as np
from PIL import Image
from scipy.ndimage import distance_transform_edt as edt, gaussian_filter as blur

SIDE, OUT, SS = 176, 528, 3
N = OUT * SS
K = N / SIDE
R = 70.0
yy, xx = np.mgrid[0:N, 0:N]
X = (xx + .5) / K - SIDE / 2
Y = (yy + .5) / K - SIDE * .56  # 아래가 +


def unit(v): return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-6)
def step(a, b, x): t = np.clip((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t)
def mix(a, b, t): return a + (b - a) * t
def rgb(*c): return np.array(c, float)
def dot(a, b): return np.sum(a * b, -1)
def srgb(c): c = np.clip(c, 0, 1); return np.where(c <= .0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - .055)
def film(c): return np.where(c < .7, c, .7 + .3 * (1 - np.exp(-(c - .7) / .3)))  # 밝은 곳이 하얗게 뭉개지지 않게


def noise(sigma, seed):
    n = blur(np.random.default_rng(seed).standard_normal((N, N)), sigma * K)
    return n / n.std()


# ---- 스튜디오 조명: 왼쪽 위 큰 소프트박스, 오른쪽 뒤 차가운 띠, 아래에서 올라오는 하늘색 빛 ----
def area(d, at, w, h, rough):
    f = unit(rgb(*at)); u = unit(np.cross([0, 1, 0], f)); v = np.cross(f, u)
    z = dot(d, f); s = .03 + rough * .9
    a, b = dot(d, u) / np.maximum(z, .05), dot(d, v) / np.maximum(z, .05)
    m = step(w + s, w - s, np.abs(a)) * step(h + s, h - s, np.abs(b))
    return (m * step(0, .25, z) / (1 + rough * 2.2))[..., None]


KEY, RIM = (-.52, .66, .58), (.93, .12, -.2)
TOP = (-.47, .86, -.12)  # 이마에 맺히는 소프트박스


def env(d, rough):
    sky = mix(rgb(.16, .17, .19), rgb(.62, .64, .68), step(-.7, .9, d[..., 1])[..., None])
    return (sky + area(d, KEY, .42, .34, rough) * rgb(2.4, 2.35, 2.2) + area(d, TOP, .40, .30, rough) * rgb(21, 20.5, 19.5) + area(d, RIM, .16, 1.1, rough) * rgb(2.6, 3.1, 3.8)
            + area(d, (-.1, -.93, .1), 1., .5, rough + .2) * rgb(.6, 1.25, 1.75))


def shade(n, albedo, rough, coat, ao):
    """거친 바탕 + 얇은 유약. coat는 유약의 세기."""
    v = rgb(0, 0, 1)
    refl = 2 * n[..., 2:3] * n - v
    fres = .04 + .96 * (1 - np.clip(n[..., 2:3], 0, 1)) ** 5
    key = np.clip((dot(n, unit(rgb(*KEY))) + .28) / 1.28, 0, 1)[..., None] ** 1.25
    rim = np.clip(dot(n, unit(rgb(*RIM))), 0, 1)[..., None]
    up = np.clip(-n[..., 1:2], 0, 1) ** 1.5
    hemi = mix(rgb(.42, .435, .46), rgb(.64, .64, .645), (n[..., 1:2] + 1) / 2)
    light = hemi + key * rgb(.62, .605, .58) + rim * rgb(.10, .13, .17) + up * rgb(.06, .19, .27)
    return albedo * light * ao + (env(refl, rough) * (.05 + .25 * fres) + env(refl, .05) * fres * coat) * ao ** .7


def bump(n, h, k):
    gy, gx = np.gradient(h, 1 / K)
    return unit(n - k * np.stack([gx, -gy, 0 * gx], -1))


CERAMIC = rgb(.93, .925, .91)
GRAIN = noise(.22, 1)          # 무광 도자기의 고운 알갱이
WAVE = noise(5, 2)             # 손으로 빚은 듯한 아주 옅은 굴곡

# ---- 바이저 모양 ----
LIP = 2.6


def slant(deg):
    """바이저 가운데가 원점이고 [deg]만큼 기운 좌표."""
    a = np.radians(deg)
    px, py = X - 7, Y + 6
    return px * np.cos(a) - py * np.sin(a), px * np.sin(a) + py * np.cos(a)


VX, VY = slant(9)


# ---- 몸 ----
rr = np.hypot(X, Y)
nz = np.sqrt(np.maximum(1 - (rr / R) ** 2, 0))
SPHERE = unit(np.stack([X / R, -Y / R, nz], -1))
ball_n = bump(bump(SPHERE, GRAIN, .006), WAVE, .05)
edge = mix(1, .80, step(.80, 1., rr / R))[..., None]
ball = shade(ball_n, CERAMIC * (1 + .010 * GRAIN[..., None]), .34 + .02 * np.clip(WAVE, -2, 2), .55, edge)
# 늘어나는 바의 몸. 알갱이가 있으면 늘어나며 잔줄이 되니 매끈하게 한다.
smooth = shade(SPHERE, CERAMIC, .34, .55, edge)
ball_a = np.clip((R - rr) * K / SS + .5, 0, 1)

# ---- 바이저: 몸에 드리운 그늘 → 깎인 테두리 → 유리 ----
def make_visor(VX, VY, shadow):
    """[shadow]는 그늘이 지는 곳. 유리의 반폭은 51 × 27(FaceScreen.kt와 같다)."""
    qx, qy = np.abs(VX) - (51 - 24), np.abs(VY + 1) - (27 - 24)
    GLASS = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - 24  # 0보다 작으면 유리
    gy, gx = np.gradient(GLASS, 1 / K)
    out = np.stack([gx, -gy, 0 * gx], -1)
    t = np.clip(GLASS / LIP, 0, 1)[..., None]
    lip_n = unit(SPHERE + out * mix(-1.25, .75, step(.15, .95, t)))
    lip = shade(lip_n, CERAMIC * .93, .22, .8, mix(.55, 1., step(0, .5, t)))
    bow = unit(np.stack([VX / 95, -(VY + 1) / 60, np.ones_like(X)], -1))
    glass_n = unit(mix(bow, out, .75 * step(-3.2, 0, GLASS)[..., None]))
    g_ref = 2 * glass_n[..., 2:3] * glass_n - rgb(0, 0, 1)
    g_f = .045 + .955 * (1 - np.clip(glass_n[..., 2:3], 0, 1)) ** 5
    deep = mix(rgb(.0012, .0016, .003), rgb(.013, .017, .028), step(-22, 27, VY)[..., None])
    # 위쪽 테두리가 유리에 드리운 그늘과, 유리에 비친 창문빛
    sheen = step(-26, -17, VY - .0035 * (VX + 8) ** 2 + 0) * step(-3, -19, VY - .0035 * (VX + 8) ** 2) * step(47, -30, VX) * step(-2.5, -6, GLASS)
    glass = deep + env(g_ref, .05) * g_f * .55 + sheen[..., None] * rgb(.045, .052, .064)
    glass *= mix(.35, 1., step(0, -3, GLASS))[..., None]
    pane = np.clip(-GLASS * K / SS + .5, 0, 1)[..., None]
    ring = np.clip((LIP - GLASS) * K / SS + .5, 0, 1)
    visor = mix(lip, glass, pane)
    off = np.clip(GLASS - LIP, 0, None)
    soft = .30 * np.exp(-off / 2.2) + .10 * np.exp(-off / 7)
    soft *= shadow
    visor_a = ring + soft * (1 - ring)
    visor = visor * (ring / np.maximum(visor_a, 1e-6))[..., None] + rgb(.10, .095, .09) * ((1 - ring) * soft / np.maximum(visor_a, 1e-6))[..., None]
    return visor, visor_a


visor, visor_a = make_visor(VX, VY, ball_a * step(68.5, 64, rr))
# 늘어나는 바의 화면. 기울지 않았고, 늘여 그리기 좋게 유리 둘레 12만 남기고 자른다.
screen, screen_a = make_visor(*slant(0), step(12, 9, np.maximum(np.abs(X - 7) - 51, np.abs(Y + 7) - 27)))


# ---- 귀 ----
def quad(p0, p1, p2, n=60):
    s = np.linspace(0, 1, n)[:, None]
    return (1 - s) ** 2 * np.array(p0) + 2 * s * (1 - s) * np.array(p1) + s * s * np.array(p2)


def inside(poly, px, py):
    c = np.zeros_like(px, bool)
    for (x1, y1), (x2, y2) in zip(poly, np.roll(poly, -1, 0)):
        if y1 == y2: continue
        c ^= ((y1 > py) != (y2 > py)) & (px < (x2 - x1) * (py - y1) / (y2 - y1) + x1)
    return c


OUTER = np.vstack([quad((-11, 6), (-13, -22), (0, -30)), quad((0, -30), (13, -22), (11, 6))])
INNER = np.vstack([quad((-5, -4), (-5, -19.5), (0, -24)), quad((0, -24), (5, -19.5), (5, -4))])
ears, ears_a = np.zeros((N, N, 3)), np.zeros((N, N))
for deg in (-56, 36):
    r = np.radians(deg)
    ex, ey = X * np.cos(r) + Y * np.sin(r), -X * np.sin(r) + Y * np.cos(r) + 60
    o, i = inside(OUTER, ex, ey), inside(INNER, ex, ey)
    d = edt(o) / K
    di = edt(i) / K - edt(~i) / K
    hgt = 5.5 * np.sqrt(np.clip(1 - (1 - np.clip(d / 6.5, 0, 1)) ** 2, 0, 1))
    hgt = blur(hgt, .5 * K) - 2.6 * step(-1.0, 1.2, blur(di, .3 * K))
    gy_, gx_ = np.gradient(hgt, 1 / K)
    n = unit(np.stack([-gx_, gy_, np.full_like(X, .9)], -1))
    n = bump(n, GRAIN, .006)
    near = mix(.5, 1., step(0, 9, rr - R))[..., None]
    col = shade(n, CERAMIC, .34, .5, near)
    # 귀 안쪽은 앱 아이콘처럼 은은히 빛나는 하늘색
    glow = mix(rgb(.03, .10, .16), rgb(.20, .62, .95), step(.2, 3.2, di)[..., None]) * mix(.55, 1., near)
    col = mix(col, glow + env(2 * n[..., 2:3] * n - rgb(0, 0, 1), .2) * .03, step(-.25, .35, di)[..., None])
    ears[o], ears_a[o] = col[o], 1


def save(name, col, alpha, folder, lossless=False, crop=None):
    c = srgb(film(col)) * alpha[..., None]
    box = lambda m: m.reshape(OUT, SS, OUT, SS, -1).mean((1, 3))
    c, al = box(c), box(alpha)
    c = np.where(al > 1e-4, c / np.maximum(al, 1e-4), 0)
    im = np.concatenate([c, al], -1) * 255
    if not lossless: im[..., :3] += np.random.default_rng(3).uniform(-.5, .5, im.shape[:2])[..., None]  # 띠 무늬 방지
    if crop: im = im[crop]
    Image.fromarray(np.clip(im + .5, 0, 255).astype(np.uint8), "RGBA").save(folder / f"{name}.webp", quality=92, method=6, exact=False, lossless=lossless)


folder = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parents[2] / "app/src/main/res/drawable-nodpi"
folder.mkdir(parents=True, exist_ok=True)
save("ville_ears", ears, ears_a, folder)
save("ville_ball", ball, ball_a, folder)
save("ville_body", smooth, ball_a, folder, lossless=True)
save("ville_visor", visor, visor_a, folder)
k = OUT // SIDE
left, top = round((SIDE / 2 + 7 - 63) * k), round((SIDE * .56 - 7 - 39) * k)
save("ville_screen", screen, screen_a, folder, crop=np.s_[top:top + 78 * k, left:left + 126 * k])


# ---- 앱 아이콘용 얼굴. 눈은 VilleFaceArt.visor와 같게 그린다 ----
def over(dst, color, alpha):
    dst[..., :3] = dst[..., :3] * (1 - alpha[..., None]) + np.array(color) / 255 * alpha[..., None]  # 미리 곱한 색
    dst[..., 3] = dst[..., 3] * (1 - alpha) + alpha


def eye(x, w, h):
    r = min(w, h) / 2
    qx, qy = np.abs(VX - x) - (w / 2 - r), np.abs(VY + 2) - (h / 2 - r)
    d = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - r
    return np.clip(-d * K / SS + .5, 0, 1)


face = np.zeros((N, N, 4))
for col, al in ((ears, ears_a), (ball, ball_a), (visor, visor_a)):
    over(face, srgb(film(col)) * 255, al)
iris = mix(rgb(0xBF, 0xE2, 0xFF), rgb(0x6D, 0xB8, 0xF8), np.clip((VY + 15) / 26, 0, 1)[..., None])
for x in (-13, 21):
    for i in range(7, 0, -1): over(face, (0xA1, 0xD1, 0xFC), eye(x, 14 + i * 2, 26 + i * 2) * 0x12 / 255)
    over(face, iris, eye(x, 14, 26))
    over(face, (0xEA, 0xF6, 0xFF), eye(x, 8, 20))
face = face.reshape(OUT, SS, OUT, SS, 4).mean((1, 3))
face[..., :3] /= np.maximum(face[..., 3:], 1e-4)
docs = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parents[2] / "docs"
Image.fromarray(np.clip(face * 255 + .5, 0, 255).astype(np.uint8), "RGBA").save(docs / "ville-face.png", optimize=True)
