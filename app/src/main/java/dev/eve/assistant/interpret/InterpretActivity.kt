package dev.eve.assistant.interpret

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.eve.assistant.EveApp
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.wake.WakeService
import eve.core.interpret.InterpretLang

/** 폰 하나로 마주 앉은 상대와 번갈아 말하는 통역 화면. 닫으면 대화는 사라진다. */
class InterpretActivity : ComponentActivity() {
    private lateinit var controller: InterpretController

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) {
            Toast.makeText(this, "통역하려면 마이크 권한이 필요해요", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val settings = (application as EveApp).settings
        controller = InterpretController(this, settings, langOf(intent) ?: settings.interpretLang)
        setContent { EveTheme { InterpretScreen(controller, settings, onClose = ::finish) } }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        langOf(intent)?.let(controller::switchTo)
    }

    override fun onStart() {
        super.onStart()
        WakeService.holdMic(WakeService.HOLD_INTERPRET, true)
    }

    override fun onStop() {
        controller.pause()
        WakeService.holdMic(WakeService.HOLD_INTERPRET, false)
        super.onStop()
    }

    override fun onDestroy() {
        controller.close()
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_LANG = "lang"

        fun intent(context: Context, lang: InterpretLang): Intent =
            Intent(context, InterpretActivity::class.java).putExtra(EXTRA_LANG, lang.name)

        private fun langOf(intent: Intent?): InterpretLang? =
            intent?.getStringExtra(EXTRA_LANG)?.let { v -> InterpretLang.entries.firstOrNull { it.name == v } }
    }
}
