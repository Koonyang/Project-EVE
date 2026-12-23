package eve.core.interpret

/** 통역 화면에서 그 언어를 쓰는 사람에게 보이는 문구. */
data class InterpretUi(
    val tapToSpeak: String,
    val preparing: String,
    val listening: String,
    val translating: String,
    val notHeard: String,
    val network: String,
    val quota: String,
    val failed: String,
    val stop: String,
    val cannotListen: String,
)

/** 통역하는 언어. [tag]는 음성 인식·읽기용 언어 코드, 음성 이름은 Edge 뉴럴 음성. */
enum class InterpretLang(
    val label: String, val tag: String, val femaleVoice: String, val maleVoice: String, val ui: InterpretUi,
    internal val names: List<String>,
) {
    KO(
        "한국어", "ko-KR", "ko-KR-SunHiNeural", "ko-KR-InJoonNeural",
        InterpretUi(
            "눌러서 말하기", "준비 중…", "말하세요", "번역 중…", "못 들었어요. 다시 눌러 주세요",
            "인터넷 연결을 확인해 주세요", "AI 사용 한도를 넘었어요. 잠시 뒤 다시 해 주세요", "번역하지 못했어요. 다시 해 주세요",
            "멈추기", "이 폰에서 이 언어를 들을 수 없어요. 음성 인식기 설정을 확인해 주세요",
        ),
        emptyList(),
    ),
    EN(
        "영어", "en-US", "en-US-AriaNeural", "en-US-GuyNeural",
        InterpretUi(
            "Tap to speak", "Getting ready…", "Speak now", "Translating…", "Didn't catch that. Tap again",
            "Check the internet connection", "Too many requests. Try again shortly", "Couldn't translate. Try again",
            "Stop", "This phone can't listen in this language",
        ),
        listOf("영어", "english", "en"),
    ),
    JA(
        "일본어", "ja-JP", "ja-JP-NanamiNeural", "ja-JP-KeitaNeural",
        InterpretUi(
            "押して話す", "準備中…", "お話しください", "翻訳中…", "聞き取れませんでした。もう一度押してください",
            "接続を確認してください", "しばらくしてからお試しください", "翻訳できませんでした。もう一度お試しください",
            "止める", "この端末ではこの言語を聞き取れません",
        ),
        listOf("일본어", "일어", "일본말", "japanese", "ja"),
    ),
    ZH(
        "중국어", "zh-CN", "zh-CN-XiaoxiaoNeural", "zh-CN-YunxiNeural",
        InterpretUi(
            "点击说话", "准备中…", "请讲", "翻译中…", "没听清，请再点一次",
            "请检查网络连接", "请求过多，请稍后再试", "翻译失败，请重试",
            "停止", "此手机无法识别该语言",
        ),
        listOf("중국어", "중국말", "chinese", "zh"),
    ),
}

/** "일본어로", "ja-JP" 같은 말을 상대 언어로. 한국어와 지원하지 않는 언어는 null. */
fun interpretLang(text: String?): InterpretLang? {
    val t = text?.trim()?.lowercase()?.removeSuffix("로")?.substringBefore('-')?.trim().orEmpty()
    return InterpretLang.entries.firstOrNull { t in it.names }
}
