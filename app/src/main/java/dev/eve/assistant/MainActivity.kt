package dev.eve.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.eve.assistant.ui.ChatScreen
import dev.eve.assistant.ui.ConfirmCard
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.ui.EnrollScreen
import dev.eve.assistant.ui.OnboardingScreen
import dev.eve.assistant.ui.SettingsScreen
import dev.eve.assistant.ui.RoutineScreen
import dev.eve.assistant.voice.VoiceHelper
import androidx.compose.runtime.collectAsState

class MainActivity : ComponentActivity() {
    private lateinit var voice: VoiceHelper

    override fun onResume() {
        super.onResume()
        voice.attach()
        if ((application as EveApp).settings.wakeEnabled) dev.eve.assistant.wake.WakeService.start(this)
        (application as EveApp).gate.setUiVisible(true)
    }

    override fun onPause() {
        voice.detach()
        (application as EveApp).gate.setUiVisible(false)
        super.onPause()
    }

    override fun onDestroy() {
        voice.shutdown()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as EveApp
        val controller = app.controller
        voice = VoiceHelper(this, controller)
        setContent {
            EveTheme {
                Surface(Modifier.fillMaxSize()) {
                    var tab by rememberSaveable {
                        mutableIntStateOf(if (app.settings.isConfigured) 0 else 3)
                    }
                    Column(Modifier.safeDrawingPadding()) {
                        TabRow(selectedTabIndex = tab) {
                            listOf("채팅", "루틴", "설정", "시작하기", "목소리").forEachIndexed { i, label ->
                                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
                            }
                        }
                        val content = Modifier.weight(1f).padding(16.dp)
                        when (tab) {
                            0 -> Column(content) {
                                Row { TextButton(onClick = controller::reset) { Text("새 대화") } }
                                ConfirmCard(controller.gate, Modifier.padding(bottom = 8.dp))
                                val listening by voice.listening.collectAsState()
                                ChatScreen(controller, Modifier.weight(1f), listening, voice::toggleMic)
                            }
                            1 -> RoutineScreen(app.routines, content)
                            2 -> SettingsScreen(app.settings, onSaved = { tab = 0 }, modifier = content)
                            3 -> OnboardingScreen(content)
                            else -> EnrollScreen(app.settings, content)
                        }
                    }
                }
            }
        }
    }
}
