package dev.eve.assistant

import android.app.Application
import dev.eve.assistant.data.SecureSettings
import eve.core.ConfirmGate
import dev.eve.assistant.routine.RoutineRepository
import dev.eve.assistant.ui.ChatController
import kotlinx.coroutines.MainScope

class EveApp : Application() {
    val settings by lazy { SecureSettings(this) }
    val gate by lazy { ConfirmGate() }
    val routines by lazy { RoutineRepository(this) }
    val updater by lazy { dev.eve.assistant.update.AppUpdater(this, settings) }
    val controller by lazy { ChatController(this, settings, gate, routines, MainScope()) }
}
