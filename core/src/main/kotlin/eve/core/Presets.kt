package eve.core

data class ProviderPreset(val name: String, val baseUrl: String, val defaultModel: String)

val PRESETS: List<ProviderPreset> = listOf(
    ProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4.1-mini"),
    ProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4.1-mini"),
    ProviderPreset("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    ProviderPreset("직접 입력", "", ""),
)
