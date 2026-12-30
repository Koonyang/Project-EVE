package dev.eve.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.eve.assistant.access.EveAccessibilityService
import dev.eve.assistant.ui.ChatScreen
import dev.eve.assistant.ui.ConfirmCard
import dev.eve.assistant.ui.EveColors
import dev.eve.assistant.ui.EveBgBrush
import androidx.compose.ui.graphics.Color
import androidx.activity.SystemBarStyle
import dev.eve.assistant.ui.EveIcons
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.ui.RoutineDraft
import dev.eve.assistant.ui.RoutineEditorScreen
import dev.eve.assistant.ui.SettingsHost
import dev.eve.assistant.ui.SETTINGS_MENU
import dev.eve.assistant.ui.SETTINGS_ONBOARDING
import dev.eve.assistant.ui.SubTopBar
import dev.eve.assistant.ui.UpdateBanner
import dev.eve.assistant.ui.startNewRoutine
import dev.eve.assistant.voice.VoiceHelper
import kotlinx.coroutines.launch

private enum class Screen { Chat, Settings, Routine }

class MainActivity : ComponentActivity() {
    private lateinit var voice: VoiceHelper

    override fun onResume() {
        super.onResume()
        voice.attach()
        val app = application as EveApp
        app.controller.stopScreen(fromReturn = true)
        dev.eve.assistant.wake.WakeService.setAppInFront(this, true)
        if (app.settings.wakeEnabled) dev.eve.assistant.wake.WakeService.start(this)
        app.gate.setUiVisible(true)
        app.updater.onReturn()
        app.updater.requestCheck(manual = false)
    }

    override fun onPause() {
        voice.detach()
        (application as EveApp).gate.setUiVisible(false)
        dev.eve.assistant.wake.WakeService.setAppInFront(this, false)
        super.onPause()
    }

    override fun onDestroy() {
        voice.shutdown()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        val app = application as EveApp
        val controller = app.controller
        voice = VoiceHelper(this, controller)
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                controller.background.collect { moveTaskToBack(true) }
            }
        }
        setContent {
            EveTheme {
                var screen by rememberSaveable { mutableStateOf(if (app.settings.isConfigured) Screen.Chat else Screen.Settings) }
                var settingsTab by rememberSaveable { mutableIntStateOf(if (app.settings.isConfigured) SETTINGS_MENU else SETTINGS_ONBOARDING) }
                val drawer = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                BackHandler(enabled = screen != Screen.Chat) { screen = Screen.Chat }
                BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

                ModalNavigationDrawer(
                    drawerState = drawer,
                    gesturesEnabled = screen == Screen.Chat,
                    drawerContent = {
                        ModalDrawerSheet(drawerContainerColor = EveColors.Card, drawerShape = RoundedCornerShape(topEnd = 24.dp, bottomEnd = 24.dp)) {
                            Drawer(
                                app = app,
                                onNewChat = { controller.reset(); scope.launch { drawer.close() } },
                                onRoutine = { r -> RoutineDraft.draft = r; screen = Screen.Routine; scope.launch { drawer.close() } },
                                onNewRoutine = { startNewRoutine(); screen = Screen.Routine; scope.launch { drawer.close() } },
                            )
                        }
                    },
                ) {
                    Surface(Modifier.fillMaxSize().background(EveBgBrush), color = Color.Transparent, contentColor = EveColors.Text) {
                        Column(Modifier.safeDrawingPadding()) {
                            when (screen) {
                                Screen.Chat -> {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(onClick = { scope.launch { drawer.open() } }) { Icon(EveIcons.Menu, "메뉴") }
                                        Text(
                                            app.settings.assistantName,
                                            style = MaterialTheme.typography.titleMedium,
                                            modifier = Modifier.weight(1f),
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        )
                                        IconButton(onClick = { settingsTab = SETTINGS_MENU; screen = Screen.Settings }) { Icon(EveIcons.Settings, "설정") }
                                    }
                                    UpdateBanner(app)
                                    Column(Modifier.weight(1f).padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                                        ConfirmCard(controller.gate, Modifier.padding(bottom = 8.dp))
                                        dev.eve.assistant.ui.CalendarCards(app, Modifier.padding(bottom = 8.dp))
                                        val mic by voice.mic.collectAsState()
                                        ChatScreen(controller, Modifier.weight(1f), mic, voice::toggleMic,
                                            axiom = app.axiom, onOpenRoutine = { screen = Screen.Routine })
                                    }
                                }
                                Screen.Settings -> SettingsHost(
                                    app, settingsTab, onTab = { settingsTab = it },
                                    onBack = { screen = Screen.Chat }, modifier = Modifier.weight(1f),
                                )
                                Screen.Routine -> {
                                    SubTopBar("루틴") { screen = Screen.Chat }
                                    RoutineEditorScreen(app.routines, onDone = { screen = Screen.Chat },
                                        modifier = Modifier.weight(1f).padding(horizontal = 16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Drawer(
    app: EveApp,
    onNewChat: () -> Unit,
    onRoutine: (eve.core.routine.Routine) -> Unit,
    onNewRoutine: () -> Unit,
) {
    val routines by app.routines.routines.collectAsState()
    val ctx = LocalContext.current
    Column(Modifier.safeDrawingPadding().padding(12.dp).verticalScroll(rememberScrollState())) {
        Text(app.settings.assistantName, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(12.dp))
        DrawerItem(EveIcons.Plus, "새 대화", onNewChat)
        Spacer(Modifier.size(12.dp))
        HorizontalDivider(color = EveColors.Line)
        Text("루틴", color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
        if (!EveAccessibilityService.isEnabled(ctx)) {
            Text("접근성 권한이 꺼져 있어요", color = EveColors.Error, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        }
        routines.forEach { r ->
            DrawerItem(null, r.name, { onRoutine(r) }, sub = r.triggers.joinToString(", "))
        }
        DrawerItem(EveIcons.Plus, "새 루틴", onNewRoutine)
    }
}

@Composable
private fun DrawerItem(icon: ImageVector?, label: String, onClick: () -> Unit, sub: String? = null) {
    Row(
        Modifier.fillMaxWidth()
            .background(EveColors.Bg, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(20.dp)) else Box(Modifier.size(20.dp))
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrBlank()) Text(sub, color = EveColors.SubText, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
    }
}
