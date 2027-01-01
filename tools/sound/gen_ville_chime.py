"""빌레 알림음(res/raw/ville_chime.wav)을 만든다. 올라가는 두 음(미-시), 종소리처럼 잦아든다.

사용: python3 tools/sound/gen_ville_chime.py
"""
import math, pathlib, struct, wave

RATE = 32000
OUT = pathlib.Path(__file__).resolve().parents[2] / "app/src/main/res/raw/ville_chime.wav"
NOTES = [(0.0, 659.26), (0.16, 987.77)]
PARTIALS = [(1, 1.0, 5.0), (2, 0.35, 8.0), (3.01, 0.12, 14.0)]  # 배음, 크기, 잦아드는 빠르기
LENGTH = 0.95

samples = []
for i in range(int(RATE * LENGTH)):
    t = i / RATE
    v = 0.0
    for start, hz in NOTES:
        d = t - start
        if d < 0:
            continue
        attack = min(1.0, d / 0.006)
        v += attack * sum(a * math.exp(-k * d) * math.sin(2 * math.pi * hz * n * d) for n, a, k in PARTIALS)
    samples.append(v * min(1.0, (LENGTH - t) / 0.05))
peak = max(abs(s) for s in samples)
OUT.parent.mkdir(parents=True, exist_ok=True)
with wave.open(str(OUT), "wb") as w:
    w.setnchannels(1); w.setsampwidth(2); w.setframerate(RATE)
    w.writeframes(b"".join(struct.pack("<h", int(s / peak * 0.8 * 32767)) for s in samples))
