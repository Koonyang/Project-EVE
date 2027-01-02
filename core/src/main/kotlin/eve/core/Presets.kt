package eve.core

data class ProviderPreset(val name: String, val baseUrl: String, val defaultModel: String)

val PRESETS: List<ProviderPreset> = listOf(
    ProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4.1-mini"),
    ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4.1-mini"),
    ProviderPreset("Groq", "https://api.groq.com/openai/v1", "openai/gpt-oss-120b"),
    ProviderPreset("직접 입력", "", ""),
)

/**
 * 예비 서비스 채우기 버튼. 그때 쓸 수 있는 무료 모델을 OpenRouter가 골라 준다.
 * Groq 무료는 1분에 받는 글이 적어(도구 목록만으로 거의 찬다) 넣지 않았다.
 */
val BACKUP_PRESET = ProviderPreset("OpenRouter 무료", "https://openrouter.ai/api/v1", "openrouter/free")
