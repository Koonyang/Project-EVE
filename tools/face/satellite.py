#!/usr/bin/env python3
"""홈 위젯의 그림(전지판 날개를 단 빌레)을 저장한다. 날개는 얼굴과 같은 조명·재질로 계산하고, 얼굴은 docs/ville-face.png를 얹는다.
얼굴을 바꾸면 render.py 다음에 이것도 돌린다. 몸은 그림 한가운데에 있고, 크기(FACE)를 바꾸면 StretchBar.kt의 WIDGET_R도 바꾼다.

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
TILT = -9  # 얼굴의 기울기와 같다
FACE = 160  # 얼굴 그림을 줄인 한 변(px)
yy, xx = np.mgrid[0:N, 0:N]
SX, SY = (xx + .5) / K - SIDE / 2, (yy + .5) / K - SIDE / 2  # 화면 좌표. 아래가 +


def turn(x, y, deg):
    a = np.radians(deg)
    return x * np.cos(a) + y * np.sin(a), -x * np.sin(a) + y * np.cos(a)


X, Y = turn(SX, SY, TILT)


def cover(d): return np.clip(-d * K / SS + .5, 0, 1)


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


GRAIN = noise(.3, 1)
image = np.zeros((N, N, 4))  # 미리 곱한 색


def lay(col, a):
    a = a[..., None]
    image[..., :3] = image[..., :3] * (1 - a) + col * a
    image[..., 3:] = image[..., 3:] * (1 - a) + a


def shadow(d, reach, k):
    """이미 그려진 것 위에만 지는 그늘."""
    image[..., :3] *= (1 - k * np.exp(-np.clip(d, 0, None) / reach))[..., None]


R = FACE * 70 / 176 * SIDE / OUT  # render.py의 반지름 70, 한 변 176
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

# ---- 몸: 앱 아이콘과 같은 빌레 얼굴(render.py가 구운 그림). 여기서는 날개에 지는 그늘만 그린다 ----
shadow(rr - R, 1.8, .45)

a = image[..., 3:]
c = srgb(film(image[..., :3] / np.maximum(a, 1e-4))) * a
im = np.concatenate([c, a], -1).reshape(OUT, SS, OUT, SS, 4).mean((1, 3))
im[..., :3] /= np.maximum(im[..., 3:], 1e-4)
im = Image.fromarray(np.clip(im * 255 + .5, 0, 255).astype(np.uint8), "RGBA")
face = Image.open(Path(__file__).parents[2] / "docs/ville-face.png").convert("RGBA").resize((FACE, FACE), Image.LANCZOS)
im.alpha_composite(face, ((OUT - FACE) // 2, round(OUT / 2 - FACE * .56)))
edge = np.asarray(im)[..., 3] / 255
print("가장자리:", max(edge[0].max(), edge[-1].max(), edge[:, 0].max(), edge[:, -1].max()), "차지:", [int(v) for v in (np.where(edge.max(0) > .5)[0][[0, -1]].tolist() + np.where(edge.max(1) > .5)[0][[0, -1]].tolist())])
folder = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parents[2] / "app/src/main/res/drawable-xxxhdpi"
folder.mkdir(parents=True, exist_ok=True)
im.save(folder / "ville_satellite.webp", quality=95, method=6, exact=False)
