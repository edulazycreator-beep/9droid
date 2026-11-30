# 9droid — AI Agent + Multi-API Key Router (Android)

Aplikasi native Android (Kotlin + Jetpack Compose + Material 3) berupa AI Agent dengan tool-calling (ReAct) dan
manajemen banyak API key ala **9Router**: load balancing, auto-fallback, cooldown rate-limit, dan health check.

- **Package:** `com.ninedroid.app` · **minSdk** 26 · **target/compile** 35
- **Arsitektur:** Clean Architecture + MVVM + Coroutines/Flow + manual `AppContainer` DI (tanpa Hilt/Kapt)
- **Stack:** Compose BOM 2024.12.01, Room 2.6.1 (KSP), OkHttp 4.12 + okhttp-sse, kotlinx.serialization,
  `EncryptedSharedPreferences` (AES-256-GCM, master key di Android Keystore)

## Build

```bash
./gradlew assembleDebug        # APK debug → app/build/outputs/apk/debug/
./gradlew assembleRelease      # APK release (R8, ditandatangani debug key)
```

Butuh JDK 17 dan Android SDK 35. Di GitHub, workflow `.github/workflows/android-build.yml` otomatis
membangun APK debug + release setiap push/PR dan mengunggahnya sebagai artifact.

> Untuk rilis Play Store, ganti `signingConfig` di `app/build.gradle.kts` dengan keystore Anda sendiri.

## Struktur

```
app/src/main/java/com/ninedroid/app/
├── NineDroidApplication.kt · MainActivity.kt
├── di/AppContainer.kt                 # Manual DI
├── core/security/KeyVault.kt          # Enkripsi API key (Keystore)
├── data/
│   ├── model/Enums.kt                 # ProviderType, RoutingStrategy, KeyStatus, …
│   ├── local/entity · dao · NineDroidDatabase.kt
│   └── repository/                    # Provider, Agent, Chat, RoutingLog, Notes, Settings, ConfigTransfer
├── domain/
│   ├── llm/      # LlmModels, WireAdapters (OpenAI/Anthropic/Gemini), StreamingLlmClient (SSE), RetryInterceptor
│   ├── router/   # ApiRouterEngine, CooldownTracker, FailureClassifier
│   └── agent/    # AgentOrchestrator (loop ReAct) + tools/ (http_request, web_fetch, calculator, local_notes)
└── ui/
    ├── theme/ (NineDroidTheme, NineIcons) · components/ (Markdown, AgentStepsCard, RouteBadge, …)
    ├── chat/ · router/ · keys/ · agent/ · settings/ · navigation/
```

## Fitur utama

| Area | Detail |
|---|---|
| Provider | OpenAI, Anthropic (native Messages API), Google Gemini (native), DeepSeek, Groq, OpenRouter, Custom OpenAI-compatible (base URL + header + model ID) |
| Routing | Round-Robin, Priority/Fallback, Least-Used; Router Group lintas provider; group kosong = semua key aktif |
| Fallback | 429 → COOLDOWN (pakai `Retry-After` bila ada), 401/403/402/kuota → ERROR, 5xx/timeout → backoff cooldown; 400 tidak menghukum key |
| Health | Sweep cooldown tiap 3 detik, timer mundur di dashboard, **Test All Keys** via `GET /models` (tanpa memakan token) |
| Agent | Loop tool-calling iteratif (maks N iterasi), kartu Reasoning & Tool Execution yang bisa dibuka-tutup, dukungan `reasoning_content` / thinking |
| Chat | Streaming real-time, Markdown (heading, list, tabel, quote, link, code block + syntax highlight + tombol copy), badge provider · key · model · token |
| Dashboard | Ringkasan Active/Cooldown/Error, request & estimasi token per key, live log fallback |
| Import/Export | `.json` via Storage Access Framework, opsi sertakan/sembunyikan API key |

## Catatan keamanan

- API key asli hanya tersimpan di `EncryptedSharedPreferences`; Room hanya menyimpan versi ter-mask.
- `allowBackup=false` agar vault tidak ikut backup cloud.
- Logging HTTP hanya aktif di build debug (level HEADERS, header auth disamarkan).
- File ekspor yang menyertakan API key berisi teks biasa — simpan dengan aman.
