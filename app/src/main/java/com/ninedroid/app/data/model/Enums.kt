package com.ninedroid.app.data.model

enum class ProviderType(
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val wireFormat: WireFormat
) {
    OPENAI("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", WireFormat.OPENAI),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1", "claude-sonnet-4-5", WireFormat.ANTHROPIC),
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-3.8-flash", WireFormat.GEMINI),
    DEEPSEEK("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat", WireFormat.OPENAI),
    GROQ("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile", WireFormat.OPENAI),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini", WireFormat.OPENAI),
    CUSTOM("Custom (OpenAI-Compatible)", "", "", WireFormat.OPENAI);

    /** Apakah provider mendukung `stream_options.include_usage`. */
    val supportsStreamUsage: Boolean
        get() = this == OPENAI || this == DEEPSEEK || this == GROQ || this == OPENROUTER
}

enum class WireFormat { OPENAI, ANTHROPIC, GEMINI }

enum class RoutingStrategy(val displayName: String, val description: String) {
    ROUND_ROBIN("Bergantian", "Bergantian ke key berikutnya setiap request"),
    PRIORITY("Prioritas + cadangan", "Selalu pakai key prioritas tertinggi, pindah jika gagal"),
    LEAST_USED("Paling jarang dipakai", "Pilih key dengan pemakaian request/token terendah"),
    FASTEST("Tercepat", "Pilih key dengan rata-rata latensi terendah")
}

enum class KeyStatus { ACTIVE, COOLDOWN, ERROR, DISABLED }

enum class MessageRole { USER, ASSISTANT, SYSTEM }

enum class RoutingEvent { SUCCESS, FALLBACK, COOLDOWN, ERROR, TEST, RECOVERED }

enum class ThemeMode { SYSTEM, LIGHT, DARK }
