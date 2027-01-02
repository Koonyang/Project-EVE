import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import java.net.URI
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

android {
    namespace = "dev.eve.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.eve.assistant"
        minSdk = 29
        targetSdk = 35
        // CI 실행 번호로 버전 증가 (업데이트 설치 시 다운그레이드 방지)
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "0.2.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
        // 폰(ARM)만. sherpa-onnx x86 라이브러리가 onnxruntime과 이름이 겹치고 APK도 커진다.
        ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a") }
    }

    // 고정 서명 키: 빌드마다 서명이 같아야 기존 앱 위에 업데이트로 설치된다.
    // 키는 저장소에 두지 않는다. CI는 GitHub Secrets(EVE_KEYSTORE_BASE64/EVE_KEYSTORE_PASSWORD)에서,
    // 로컬은 git에 안 올라가는 app/signing.properties(storeFile/storePassword/keyAlias/keyPassword)에서 읽는다.
    val ciStore = System.getenv("EVE_KEYSTORE_FILE")?.let { file(it) }?.takeIf { it.exists() }
    val localProps = rootProject.file("app/signing.properties").takeIf { it.exists() }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }
    if (System.getenv("CI") != null && ciStore == null) {
        throw GradleException("서명 키 없음: GitHub Secrets에 EVE_KEYSTORE_BASE64, EVE_KEYSTORE_PASSWORD를 등록하세요.")
    }
    signingConfigs {
        if (ciStore != null) create("eve") {
            storeFile = ciStore
            storePassword = System.getenv("EVE_KEYSTORE_PASSWORD")
            keyAlias = "eve"
            keyPassword = System.getenv("EVE_KEYSTORE_PASSWORD")
        } else if (localProps != null) create("eve") {
            storeFile = file(localProps.getProperty("storeFile"))
            storePassword = localProps.getProperty("storePassword")
            keyAlias = localProps.getProperty("keyAlias")
            keyPassword = localProps.getProperty("keyPassword")
        }
    }
    buildTypes {
        // 키가 없으면(로컬) 기본 디버그 키로 서명 — 기존 설치본 위에 업데이트는 안 됨.
        val eve = signingConfigs.findByName("eve")
        debug { eve?.let { signingConfig = it } }
        // 폰에 까는 빌드. debug는 최적화가 꺼져 화면이 눈에 띄게 느리다.
        release {
            signingConfig = eve ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // assembleRelease에 딸린 린트는 lintDebug와 같은 검사라 끈다(검증은 lintDebug로 한다).
    lint { checkReleaseBuilds = false }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "2g"
                it.maxParallelForks = 2
                // CI에서만 깨질 때 로그만 보고 까닭을 알 수 있게.
                it.testLogging.exceptionFormat = TestExceptionFormat.FULL
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    packaging {
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/{AL2.0,LGPL2.1}")
        jniLibs.excludes += setOf("lib/x86/**", "lib/x86_64/**")
    }
}

// 오프라인 음성(Supertonic)용 sherpa-onnx. onnxruntime을 정적 링크한 판이라 기존 onnxruntime과 충돌하지 않는다.
// 40MB라 저장소에 넣지 않고 빌드할 때 GitHub 릴리스에서 받아 둔다. 받은 파일은 SHA-256으로 검증한다.
// (설정 단계가 아니라 작업으로 받아야 configuration cache와 맞는다.)
val sherpaVersion = "2.0.4"
val sherpaSha256 = "0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087"
val sherpaAar = file("libs/sherpa-onnx-static-link-onnxruntime-$sherpaVersion.aar")
val downloadSherpa = tasks.register("downloadSherpa") {
    val out = sherpaAar
    val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/${out.name}"
    val expected = sherpaSha256
    // configuration cache: 스크립트 객체(uri(), 스크립트 함수)를 참조하지 않게 작업 안에서 모두 정의.
    val sha256 = { f: File ->
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        md.digest().joinToString("") { b -> "%02x".format(b) }
    }
    outputs.file(out)
    onlyIf { !out.exists() || sha256(out) != expected }
    doLast {
        out.parentFile.mkdirs()
        val tmp = File(out.path + ".part")
        URI(url).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
        val actual = sha256(tmp)
        if (actual != expected) {
            tmp.delete()
            throw GradleException("sherpa-onnx AAR 체크섬 불일치: $actual (기대값 $expected)")
        }
        out.delete()
        if (!tmp.renameTo(out)) throw GradleException("sherpa-onnx AAR 이동 실패: $out")
    }
}

dependencies {
    implementation(files(sherpaAar).builtBy(downloadSherpa))
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation(project(":core"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // baseline-prof.txt를 스토어 없이 깐 앱에도 적용해 준다(자주 쓰는 코드를 미리 컴파일).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")
    // 게임 화면의 숫자 읽기(모델을 앱에 담아 폰 안에서만 돈다)
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.20.0")

    // 폰 없이 도는 안드로이드 테스트(Robolectric). 안드로이드 이미지는 처음 한 번 메이븐에서 받는다.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation(kotlin("test-junit"))
}
