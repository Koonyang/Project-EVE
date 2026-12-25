package dev.eve.assistant

import androidx.work.Configuration

/** 폰에서는 시작 때 저절로 준비되는 WorkManager를 테스트에서도 쓸 수 있게 한 앱. */
class TestApp : EveApp(), Configuration.Provider {
    init { FakeKeyStore.install() }
    override val workManagerConfiguration get() = Configuration.Builder().build()
}
