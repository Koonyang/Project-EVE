#!/usr/bin/env python3
"""홈 위젯의 위성을 빌레 얼굴과 같은 조명·재질로 계산해 저장한다.
부품마다 높이에서 노멀을 뽑고(이음새·나사·알갱이), 거칠기를 달리 준다: 몸은 무광 도자기, 전지판과 렌즈는 유리, 축은 금속.

필요: pip install numpy scipy pillow / 실행: python3 tools/face/satellite.py
"""
import sys
from pathlib import Path
import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter as blur
from studio import CERAMIC, env, film, mix, rgb, shade, srgb, step, unit

# 56dp를 xxxhdpi(4배)로 굽는다. 위젯은 이보다 키우지 않으니 이 크기가 곧 홈 화면에서의 크기다.
SIDE, OUT, SS = 112, 224, 6
N = OUT * SS
K = N / SIDE
TILT = -14  # 살짝 갸웃
yy, xx = np.mgrid[0:N, 0:N]
SX, SY = (xx + .5) / K - SIDE / 2, (yy + .5) / K - SIDE / 2 - 10  # 화면 좌표. 아래가 +


def turn(x, y, deg):
    a = np.radians(deg)
    return x * np.cos(a) + y * np.sin(a), -x * np.sin(a) + y * np.cos(a)


X, Y = turn(SX, SY, TILT)


def cover(d): return np.clip(-d * K / SS + .5, 0, 1)
def groove(d, w): return np.exp(-(d / w) ** 2)


def box(x, y, w, h, r):
    """둥근 네모까지의 거리. 안쪽이 -."""
    qx, qy = np.abs(x) - (w - r), np.abs(y) - (h - r)
    return np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - r


def dome(d, r, top):
    """가장자리 [r]만큼이 둥글게 말려 올라가는 높이."""
    return top * np.sqrt(np.clip(1 - (1 - np.clip(-d / r, 0, 1)) ** 2, 0, 1))


def normal(h, soft=.25):
    gy, gx = np.gradient(blur(h, soft * K), 1 / K)
    return unit(np.stack([-gx, gy, np.ones_like(h)], -1))


def bump(n, h, k=1.):
    gy, gx = np.gradient(h, 1 / K)
    return unit(n - k * np.stack([gx, -gy, 0 * gx], -1))


def noise(sigma, seed):
    n = blur(np.random.default_rng(seed).standard_normal((N, N)), sigma * K)
    return n / n.std()


def glass(n, deep, rough=.05, gain=.6):
    f = .05 + .95 * (1 - np.clip(n[..., 2:3], 0, 1)) ** 5
    return deep + env(2 * n[..., 2:3] * n - rgb(0, 0, 1), rough) * f * gain


GRAIN, WAVE = noise(.3, 1), noise(3, 2)
image = np.zeros((N, N, 4))  # 미리 곱한 색


def lay(col, a):
    a = a[..., None]
    image[..., :3] = image[..., :3] * (1 - a) + col * a
    image[..., 3:] = image[..., 3:] * (1 - a) + a


def shadow(d, reach, k):
    """이미 그려진 것 위에만 지는 그늘."""
    image[..., :3] *= (1 - k * np.exp(-np.clip(d, 0, None) / reach))[..., None]


R = 29.0
rr = np.hypot(SX, SY)

# ---- 날개: 짧고 통통한 전지판. 끝을 살짝 들었다 ----
for side in (-1, 1):
    wx, wy = turn(X - side * 24, Y, -side * 9)
    wx = wx * side  # 바깥이 +
    # 금속 축: 반들거리는 고리 두 개
    rod = box(wx - 4, wy, 9, 3.4, 1)
    h = 3.4 * np.sqrt(np.clip(1 - (wy / 3.4) ** 2, 0, 1)) + .5 * np.sin(wx * 2.6)
    lay(shade(normal(h), rgb(.50, .57, .63), .16, 1., np.ones((N, N, 1))), cover(rod))
    px = wx - 17.5
    frame = box(px, wy, 11.5, 14.5, 5.5)
    shadow(frame, 1.2, .35)
    # 칸 네 개가 저마다 볼록한 사탕 같은 유리
    cell = box(np.abs(px) - 4.55, np.abs(wy) - 6.0, 3.95, 5.4, 2.1)
    h = dome(frame, 3.5, 3.2) - 1.1 * step(.7, -.3, cell)
    n = bump(normal(h), GRAIN, .012)
    lay(shade(n, CERAMIC, .32, .6, mix(.5, 1., step(-.2, .9, cell))[..., None]), cover(frame))
    n = normal(dome(cell, 3.2, 2.0), .3)
    lit = step(7, -8, wy + .35 * px * side)[..., None]
    deep = mix(rgb(.035, .16, .40), rgb(.16, .50, .86), lit)
    col = glass(n, deep * (.55 + .5 * np.clip(n[..., 1:2] + .75, 0, 1)), .12, .75)
    lay(col * mix(.45, 1., step(0, -1.1, cell))[..., None], cover(cell))

# ---- 안테나: 통통한 대와 빛나는 방울 ----
bend = 2.2 * np.clip((-Y - 26) / 14, 0, 1) ** 2
ax = X - bend
rod = box(ax, Y + 33, 1.7, 9, 1)
shadow(rod, 1, .2)
lay(shade(normal(1.7 * np.sqrt(np.clip(1 - (ax / 1.7) ** 2, 0, 1)), .12), rgb(.55, .62, .68), .18, 1., np.ones((N, N, 1))), cover(rod))
foot = box(X, Y + 28, 6, 4, 2.5)
lay(shade(normal(dome(foot, 3, 3)), CERAMIC, .3, .6, np.ones((N, N, 1))), cover(foot))
bx, by = turn(2.4, -43.5, -TILT)
qx, qy = (SX - bx) / 5.6, (SY - by) / 5.6
q = np.hypot(qx, qy)
halo = .42 * np.exp(-np.clip(q - 1, 0, None) * 2.6) * step(2.3, 1.2, q)
lay(np.broadcast_to(rgb(.36, .64, .97), (N, N, 3)), halo)
n = unit(np.stack([qx, -qy, np.sqrt(np.clip(1 - q * q, 0, 1))], -1))
lay(glass(n, mix(rgb(.10, .42, .86), rgb(.50, .82, 1.), np.clip(.5 + .5 * n[..., 1:2] + .25 * n[..., 2:3], 0, 1)), .1, .9), cover((q - 1) * 5.6))

# ---- 몸: 동그란 무광 도자기. 가운데 이음새 아래는 조금 더 거칠다 ----
shadow(rr - R, 1.8, .45)
nz = np.sqrt(np.clip(1 - (rr / R) ** 2, 0, 1))
sphere = unit(np.stack([SX / R, -SY / R, nz], -1))
LENS_Y = -1.5
ld = np.hypot(X, Y - LENS_Y)
# 구를 감싸 도는 이음새
lat = Y - 12.5 - 5.5 * np.sqrt(np.clip(1 - (X / R) ** 2, 0, 1))
seam = groove(lat, .55)
dots = np.zeros((N, N))
for a in (-44, 44):
    u, v = R * .80 * np.sin(np.radians(a)), -R * .80 * np.cos(np.radians(a))
    d = np.hypot(X - u, Y - v)
    dots += groove(d - 1.5, .5)
n = bump(bump(bump(sphere, blur(-seam - .8 * dots, .12 * K), .8), GRAIN, .014), WAVE, .07)
ao = mix(1, .78, step(.78, 1., rr / R)) * (1 - .38 * seam) * (1 - .3 * dots) * (1 - .35 * np.exp(-np.clip(ld - 17.5, 0, None) / 1.6))
low = step(-.2, .4, lat)[..., None]
albedo = mix(CERAMIC, rgb(.70, .83, .93), low) * (1 + .014 * GRAIN[..., None])
lay(shade(n, albedo, .32 + .14 * low[..., 0] + .03 * np.clip(WAVE, -2, 2), .6, ao[..., None]), cover(rr - R))

# ---- 렌즈: 도톰한 테두리 안의 크고 맑은 유리 ----
ring = ld - 17.5
h = 3.0 * np.sqrt(np.clip(1 - ((ld - 15.3) / 2.6) ** 2, 0, 1))
lay(shade(normal(h, .2), CERAMIC, .18, .9, mix(.55, 1., step(13.3, 14.6, ld))[..., None]), cover(ring))
g = 14.0
lx, ly = X / g, (Y - LENS_Y) / g
ld /= g
bow = unit(np.stack([.55 * lx, -.55 * ly, np.ones_like(X)], -1))
deep = mix(rgb(.002, .003, .007), rgb(.012, .018, .034), step(-.6, 1, ly)[..., None])
iris = step(.84, .70, ld) * mix(.10, 1., step(-.5, .7, ly))  # 아래에서 차오르는 빛
deep = mix(deep, mix(rgb(.06, .30, .70), rgb(.42, .80, 1.), step(-.2, .8, ly)[..., None]), iris[..., None])
deep = mix(deep, rgb(.003, .006, .014), (.9 * step(.66, .22, np.hypot(lx, ly + .16)))[..., None])
deep = deep * mix(.3, 1., step(1, .88, ld))[..., None]
lay(glass(bow, deep, .05, .55), cover((ld - 1) * g))
for (cx, cy, r, k) in ((-.30, -.36, .27, .97), (.33, .30, .12, .85)):  # 반짝이
    hx, hy = SX / g - cx, (SY - LENS_Y) / g - cy
    lay(np.broadcast_to(rgb(.96, .985, 1.), (N, N, 3)), k * cover((np.hypot(hx, hy) - r) * g))

a = image[..., 3:]
c = srgb(film(image[..., :3] / np.maximum(a, 1e-4))) * a
im = np.concatenate([c, a], -1).reshape(OUT, SS, OUT, SS, 4).mean((1, 3))
im[..., :3] /= np.maximum(im[..., 3:], 1e-4)
edge = im[..., 3]
print("가장자리:", max(edge[0].max(), edge[-1].max(), edge[:, 0].max(), edge[:, -1].max()), "차지:", [int(v) for v in (np.where(edge.max(0) > .5)[0][[0, -1]].tolist() + np.where(edge.max(1) > .5)[0][[0, -1]].tolist())])
folder = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parents[2] / "app/src/main/res/drawable-xxxhdpi"
folder.mkdir(parents=True, exist_ok=True)
Image.fromarray(np.clip(im * 255 + .5, 0, 255).astype(np.uint8), "RGBA").save(folder / "ville_satellite.webp", quality=95, method=6, exact=False)
