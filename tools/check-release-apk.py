#!/usr/bin/env python3
"""릴리스 APK 검사: 네이티브 라이브러리가 이름으로 찾는 자바 클래스를 R8이 빼지 않았는지 본다.

빠지면 빌드는 되지만 음성 기능을 쓰는 순간 앱이 꺼진다. 사용: check-release-apk.py [apk]
"""
import glob
import io
import re
import sys
import zipfile

PACKAGES = rb"(?:com/k2fsa|ai/onnxruntime)/[A-Za-z0-9_/$]+"  # JNI 라이브러리를 새로 넣으면 여기에도
# ML Kit 글자 인식기는 클래스 이름이 따로 안 적혀 있고 함수 이름에만 들어 있다.
BRIDGES = rb"Java_(com_google_android_libraries_vision_visionkit_pipeline_alt_[A-Za-z0-9]+)_[A-Za-z]"

apk_path = sys.argv[1] if len(sys.argv) > 1 else "app/build/outputs/apk/release/app-release.apk"
with zipfile.ZipFile(apk_path) as apk:
    names = apk.namelist()
    dex = b"".join(apk.read(n) for n in names if re.fullmatch(r"classes\d*\.dex", n))
    wanted = set()
    bridges = set()  # 네이티브 함수 이름(Java_패키지_클래스_메서드)으로 이어지는 클래스
    for n in names:
        if n.startswith("lib/arm64-v8a/") and n.endswith(".so"):
            lib = apk.read(n)
            wanted |= set(re.findall(PACKAGES, lib))
            bridges |= {m.replace(b"_", b"/") for m in re.findall(BRIDGES, lib)}
    profile = "assets/dexopt/baseline.prof" in names

# 라이브러리 원본에도 없는 이름은 우리가 뺀 게 아니다.
original = set()
for aar in glob.glob("app/libs/*.aar"):
    with zipfile.ZipFile(aar) as z:
        with zipfile.ZipFile(io.BytesIO(z.read("classes.jar"))) as jar:
            original |= {n[:-6].encode() for n in jar.namelist() if n.endswith(".class")}

if not bridges:
    sys.exit("ML Kit 네이티브 함수를 하나도 못 찾음: 검사가 무의미하다")
missing = sorted(b for b in bridges if b"L" + b + b";" not in dex) + sorted(w for w in wanted if b"L" + w + b";" not in dex and (w in original or w.startswith(b"ai/")))
if not wanted:
    sys.exit("네이티브 라이브러리에서 클래스 이름을 하나도 못 찾음: 검사가 무의미하다")
if missing:
    sys.exit("R8이 뺀 JNI 클래스(app/proguard-rules.pro에 keep 필요): " + ", ".join(m.decode() for m in missing))
if not profile:
    sys.exit("baseline.prof가 없음")
print(f"릴리스 APK 정상: JNI 클래스 {len(wanted) + len(bridges)}개 확인")
