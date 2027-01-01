"""빌레 그림들이 같이 쓰는 조명과 재질. 얼굴(render.py)과 위성(satellite.py)이 같은 빛을 받게 한다."""
import numpy as np


def unit(v): return v / np.maximum(np.linalg.norm(v, axis=-1, keepdims=True), 1e-6)
def step(a, b, x): t = np.clip((x - a) / (b - a), 0, 1); return t * t * (3 - 2 * t)
def mix(a, b, t): return a + (b - a) * t
def rgb(*c): return np.array(c, float)
def dot(a, b): return np.sum(a * b, -1)
def srgb(c): c = np.clip(c, 0, 1); return np.where(c <= .0031308, c * 12.92, 1.055 * c ** (1 / 2.4) - .055)
def film(c): return np.where(c < .7, c, .7 + .3 * (1 - np.exp(-(c - .7) / .3)))  # 밝은 곳이 하얗게 뭉개지지 않게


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


CERAMIC = rgb(.93, .925, .91)
