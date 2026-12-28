package dev.eve.assistant.perk

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.eve.assistant.EveApp
import dev.eve.assistant.ui.EveTheme

/** 계산대에서 찍는 바코드 화면. 흰 바탕에 가장 밝게. 잠겨 있으면 풀어야 보인다. */
class BarcodeActivity : ComponentActivity() {
    private var id by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_SECURE)
        window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL }
        id = intent.getStringExtra(EXTRA_ID)
        setContent { EveTheme { BarcodeScreen(application as EveApp, id, onPick = { id = it }, onClose = ::finish) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        id = intent.getStringExtra(EXTRA_ID)
    }

    companion object {
        private const val EXTRA_ID = "perk"

        /** [perkId]가 null이면 고르는 화면. */
        fun intent(context: Context, perkId: String?): Intent =
            Intent(context, BarcodeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_ID, perkId)
    }
}
