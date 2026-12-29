package dev.eve.assistant.assist

import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.eve.assistant.EveApp
import dev.eve.assistant.access.ScreenCover
import dev.eve.assistant.ui.ChatController
import dev.eve.assistant.ui.ChatScreen
import dev.eve.assistant.ui.ConfirmCard
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.voice.VoiceHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 전원/홈 버튼을 길게 눌렀을 때 뜨는 하단 시트 화면. */
class EveSession(context: Context) : VoiceInteractionSession(context), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

    private val app = context.applicationContext as EveApp
    private val voice = VoiceHelper(context, app.controller)
    private var scope: CoroutineScope? = null
    private val cover = object : ScreenCover.Cover {
        override fun hide() { window?.hide() }
        /** 그 사이 닫혔으면 되살리지 않는다. */
        override fun show() { if (ScreenCover.cover === this) window?.show() }
    }

    override fun onCreate() {
        super.onCreate()
        savedState.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        window?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    }

    override fun onCreateContentView(): View = ComposeView(context).apply {
        setViewTreeLifecycleOwner(this@EveSession)
        setViewTreeSavedStateRegistryOwner(this@EveSession)
        setContent { EveTheme { SessionUi(app.controller, voice, onClose = { hide() }) } }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        app.controller.stopScreen()
        ScreenCover.cover = cover
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        dev.eve.assistant.wake.MicShare.hold(dev.eve.assistant.wake.MicShare.SHEET, true)
        voice.attach()
        app.gate.setUiVisible(true)
        scope = MainScope().also { s -> s.launch { app.controller.launched.collect { hide() } } }
        if (!app.controller.busy.value) voice.toggleMic()
    }

    override fun onHide() {
        if (ScreenCover.cover === cover) ScreenCover.cover = null
        voice.detach()
        dev.eve.assistant.wake.MicShare.hold(dev.eve.assistant.wake.MicShare.SHEET, false)
        app.gate.setUiVisible(false)
        scope?.cancel()
        scope = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        super.onHide()
    }

    override fun onDestroy() {
        voice.shutdown()
        dev.eve.assistant.wake.MicShare.hold(dev.eve.assistant.wake.MicShare.SHEET, false)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }
}

@Composable
private fun SessionUi(controller: ChatController, voice: VoiceHelper, onClose: () -> Unit) {
    val mic by voice.mic.collectAsState()
    val noRipple = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.3f))
            .clickable(interactionSource = noRipple, indication = null, onClick = onClose),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.6f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = dev.eve.assistant.ui.EveColors.Bg,
        ) {
            Column(Modifier.navigationBarsPadding().imePadding().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(controller.settings.assistantName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = controller::reset) { Text("새 대화") }
                    androidx.compose.material3.IconButton(onClick = onClose) { androidx.compose.material3.Icon(dev.eve.assistant.ui.EveIcons.Close, "닫기") }
                }
                ConfirmCard(controller.gate, Modifier.padding(bottom = 8.dp))
                dev.eve.assistant.ui.CalendarCards(androidx.compose.ui.platform.LocalContext.current.applicationContext as dev.eve.assistant.EveApp, Modifier.padding(bottom = 8.dp))
                ChatScreen(controller, Modifier.weight(1f), mic, voice::toggleMic)
            }
        }
    }
}
