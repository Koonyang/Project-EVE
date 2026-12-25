package dev.eve.assistant.exec

import android.content.Context
import dev.eve.assistant.data.SecureSettings
import dev.eve.assistant.interpret.InterpretActivity
import eve.core.Action
import eve.core.QuickReply
import eve.core.appNotFound
import eve.core.interpret.interpretLang
import eve.core.matchApp
import eve.core.searchUrl

/** 앱 열기·앱 안 검색·주소 열기·통역 화면. */
class AppHandler(private val context: Context, private val launcher: Launcher, private val settings: SecureSettings) {
    suspend fun run(action: Action.Apps): String = when (action) {
        is Action.OpenApp -> {
            val apps = launcher.apps()
            val app = matchApp(action.name, apps)
            if (app == null) appNotFound(action.name, apps)
            else {
                val i = context.packageManager.getLaunchIntentForPackage(app.packageName)
                if (i == null) "앱을 실행할 수 없음: ${app.label}"
                else launcher.start(i, launches = true) ?: QuickReply.Result.opened(app.label)
            }
        }

        is Action.SearchInApp -> {
            val url = searchUrl(action.app, action.query)
            if (url == null) "지원하지 않는 앱: ${action.app}"
            else launcher.view(url) ?: "${action.app}에서 '${action.query}' 검색 결과를 엶"
        }

        is Action.OpenUrl -> launcher.view(action.url) ?: "열었음: ${action.url}"

        is Action.Interpret -> openInterpreter(action.language)
    }

    private suspend fun openInterpreter(language: String?): String {
        val lang = if (language == null) settings.interpretLang
            else interpretLang(language) ?: return "영어·일본어·중국어만 통역할 수 있어요"
        if (!settings.isConfigured) return "설정에서 AI 서버를 먼저 입력해 주세요"
        return launcher.start(InterpretActivity.intent(context, lang), launches = true)
            ?: "${lang.label} 통역 화면을 열었어요"
    }
}
