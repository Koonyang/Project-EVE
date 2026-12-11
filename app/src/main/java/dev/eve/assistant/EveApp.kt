package dev.eve.assistant

import android.app.Application
import dev.eve.assistant.data.SecureSettings
import eve.core.ConfirmGate
import dev.eve.assistant.ui.ChatController
import kotlinx.coroutines.MainScope

class EveApp : Application() {
    val settings by lazy { SecureSettings(this) }
    val gate by lazy { ConfirmGate() }
    val controller by lazy { ChatController(this, settings, gate, MainScope()) }
}
