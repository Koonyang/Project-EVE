# 안 쓰는 코드를 빼고 최적화만 한다. 이름은 바꾸지 않는다:
# 설정 > 업데이트의 오류 기록을 그대로 읽을 수 있고, 이름에 기대는 코드가 깨질 일도 없다.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# 네이티브(JNI) 코드가 이름으로 찾는 클래스와 필드. 빼면 음성 기능을 쓸 때 앱이 꺼진다.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class ai.onnxruntime.** { *; }
# 글자 인식기(ML Kit)의 네이티브 코드가 결과를 돌려줄 때 부르는 메서드들
-keep class com.google.android.libraries.vision.visionkit.pipeline.** { *; }

# commons-compress가 있으면 쓰는 선택 라이브러리(bzip2/tar만 쓰므로 필요 없음)
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
# jsoup·okhttp가 안드로이드 밖에서만 쓰는 것
-dontwarn com.google.re2j.**
-dontwarn org.jspecify.annotations.**
