"""알림 아이콘(ic_stat_working / ic_stat_resting) 벡터를 생성한다.

docs/icon-preview.html 의 #work / #rest 심볼과 같은 도형. Android 벡터는 mask·점선을 못 써서
모니터 구멍은 evenOdd 로, 꺼진 링의 점선은 짧은 호 여러 개로 직접 만든다.
사용: python3 tools/icons/gen_stat_icons.py
"""
import math, pathlib

RES = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/res/drawable"
PIVOT = (11.7, 10.3)
TILT = -9  # 몸을 위성 쪽으로 살짝 돌린 각도


def f(v):
    return f"{v:.2f}".rstrip("0").rstrip(".")


def rot(x, y, deg=TILT, c=PIVOT):
    a = math.radians(deg)
    dx, dy = x - c[0], y - c[1]
    return c[0] + dx * math.cos(a) - dy * math.sin(a), c[1] + dx * math.sin(a) + dy * math.cos(a)


def rrect(x, y, w, h, r, tilt=True):
    """둥근 사각형(기울임 적용). 시계 방향."""
    pts = [  # (점, 다음 모서리 호 끝점)
        ((x + r, y), (x + w - r, y)), ((x + w, y + r), (x + w, y + h - r)),
        ((x + w - r, y + h), (x + r, y + h)), ((x, y + h - r), (x, y + r)),
    ]
    t = (lambda p: rot(*p)) if tilt else (lambda p: p)
    s = ""
    for i, (a, b) in enumerate(pts):
        a, b = t(a), t(b)
        s += ("M" if i == 0 else "L") + f"{f(a[0])},{f(a[1])}L{f(b[0])},{f(b[1])}"
        n = t(pts[(i + 1) % 4][0])
        s += f"A{f(r)},{f(r)} 0 0,1 {f(n[0])},{f(n[1])}"
    return s + "Z"


def circle(cx, cy, r):
    return f"M{f(cx - r)},{f(cy)}A{f(r)},{f(r)} 0 1,1 {f(cx + r)},{f(cy)}A{f(r)},{f(r)} 0 1,1 {f(cx - r)},{f(cy)}Z"


def ellipse_dashes(cx, cy, rx, ry, dash, gap, steps=720):
    """타원 둘레를 dash/gap 길이로 끊은 폴리라인 묶음."""
    pts = [(cx + rx * math.cos(2 * math.pi * i / steps), cy + ry * math.sin(2 * math.pi * i / steps)) for i in range(steps + 1)]
    out, cur, acc, on = "", [], 0.0, True
    for p, q in zip(pts, pts[1:]):
        seg = math.dist(p, q)
        if on:
            cur.append(p)
        acc += seg
        if acc >= (dash if on else gap):
            if on:
                cur.append(q)
                out += "M" + "L".join(f"{f(a)},{f(b)}" for a, b in cur)
                cur = []
            on, acc = not on, 0.0
    if cur:
        out += "M" + "L".join(f"{f(a)},{f(b)}" for a, b in cur)
    return out


BODY = circle(11, 11, 7.2) + rrect(6.6, 7, 10.4, 6.8, 3)  # evenOdd: 모니터가 구멍
EARS = "M7.2,6.1Q3.4,3.6 3.1,5.6Q3,7.6 5,9.2Z" + "M13,5Q16.6,2.4 17.6,3.9Q18.2,5.6 16.1,7.4Z"
EYES_OPEN = rrect(9.2, 8.1, 1.4, 4.4, 0.7) + rrect(13, 8.1, 1.4, 4.4, 0.7)
EYES_CLOSED = "M8.9,10.7Q9.8,11.6 10.7,10.7M12.7,10.1Q13.6,11 14.5,10.1"
RING = "M4.8,21.2A6.2,1.5 0 1,1 17.2,21.2A6.2,1.5 0 1,1 4.8,21.2Z"
ZZ = "M18.6,1.2L22.2,1.2L18.6,5L22.2,5"
zz = "M20.6,7L22.8,7L20.6,9.3L22.8,9.3"

W = 'android:fillColor="#FFFFFFFF"'


def stroke(d, w, cap="round"):
    return f'    <path android:pathData="{d}" android:strokeColor="#FFFFFFFF" android:strokeWidth="{w}" android:strokeLineCap="{cap}" android:strokeLineJoin="round" />\n'


def fill(d, even=False):
    ft = ' android:fillType="evenOdd"' if even else ""
    return f'    <path android:pathData="{d}" {W}{ft} />\n'


def vector(body):
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- tools/icons/gen_stat_icons.py 로 생성. 직접 고치지 말 것. -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp"\n'
            '    android:viewportWidth="24" android:viewportHeight="24">\n' + body + '</vector>\n')


working = (fill(BODY, True) + fill(EARS) + fill(EYES_OPEN)
           + stroke(RING, 1.2) + fill(circle(20.4, 5.6, 1.9)))
resting = (fill(BODY, True) + fill(EARS) + stroke(EYES_CLOSED, 0.8)
           + stroke(ellipse_dashes(11, 21.2, 6.2, 1.5, 1.4, 1.3), 1.2, "butt")
           + fill(circle(20.6, 20.4, 1.9)) + stroke(ZZ, 1.15) + stroke(zz, 0.85))

RES.mkdir(parents=True, exist_ok=True)
(RES / "ic_stat_working.xml").write_text(vector(working))
(RES / "ic_stat_resting.xml").write_text(vector(resting))

# 런처 테마 아이콘(Android 13+)용 모노크롬 레이어: 108dp 캔버스 가운데에 일하는 중 실루엣
mono = vector(working).replace('android:width="24dp" android:height="24dp"', 'android:width="108dp" android:height="108dp"')
mono = mono.replace('android:viewportWidth="24" android:viewportHeight="24">\n',
                    'android:viewportWidth="24" android:viewportHeight="24">\n  <group android:scaleX="0.6" android:scaleY="0.6" android:translateX="4.8" android:translateY="4.8">\n')
mono = mono.replace('</vector>', '  </group>\n</vector>').replace('#FFFFFFFF', '#FF000000')
(RES / "ic_launcher_monochrome.xml").write_text(mono)
print("ok")
