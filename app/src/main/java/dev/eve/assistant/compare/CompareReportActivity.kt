package dev.eve.assistant.compare

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.eve.assistant.EveApp
import dev.eve.assistant.ui.CompareReportView
import dev.eve.assistant.ui.EveBgBrush
import dev.eve.assistant.ui.EveColors
import dev.eve.assistant.ui.EveTheme
import dev.eve.assistant.ui.SubTopBar

/** 알림에서 여는 레포트 하나. 잠겨 있으면 풀어야 보인다. */
class CompareReportActivity : ComponentActivity() {
    private var id by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        id = intent.getStringExtra(EXTRA_ID)
        val app = application as EveApp
        setContent {
            EveTheme {
                Surface(Modifier.fillMaxSize().background(EveBgBrush), color = Color.Transparent, contentColor = EveColors.Text) {
                    Column(Modifier.safeDrawingPadding()) {
                        SubTopBar("비교 레포트", ::finish)
                        val book by app.compare.store.book.collectAsState()
                        val content = Modifier.weight(1f).padding(horizontal = 20.dp, vertical = 16.dp)
                        val report = book?.reports?.find { it.id == id }
                        when {
                            book == null -> Text("비교 레포트 파일을 열 수 없어요.", content)
                            report == null -> Text("지운 레포트예요.", content)
                            else -> CompareReportView(app, report, onDeleted = ::finish, content)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        id = intent.getStringExtra(EXTRA_ID)
    }

    companion object {
        private const val EXTRA_ID = "report"
        fun intent(c: Context, id: String): Intent =
            Intent(c, CompareReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_ID, id)
    }
}
