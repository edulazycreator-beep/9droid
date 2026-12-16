package com.ninedroid.app.ui.screens.onboarding

import com.ninedroid.app.ui.screens.chat.StartGoal
import com.ninedroid.app.ui.screens.chat.START_GOALS
import com.ninedroid.app.ui.components.pressable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.ui.components.AmbientGlowBox
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.ProviderGlyph
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius

@Composable
fun OnboardingRoute(viewModel: OnboardingViewModel, onFinish: () -> Unit) {
    val state by viewModel.state.collectAsState()
    OnboardingScreen(
        state = state,
        onSelectType = viewModel::selectType,
        onSecret = viewModel::setSecret,
        onCustomUrl = viewModel::setCustomUrl,
        onCustomModel = viewModel::setCustomModel,
        onStep = viewModel::goTo,
        onTest = viewModel::saveAndTest,
        onFinish = {
            viewModel.finish()
            onFinish()
        },
        onGitHubToken = viewModel::setGitHubToken,
        onConnectGitHub = viewModel::connectGitHub,
        onGoal = { g ->
            viewModel.finishWithGoal(g)
            onFinish()
        }
    )
}

private fun keyUrl(type: ProviderType): String? = when (type) {
    ProviderType.OPENAI -> "https://platform.openai.com/api-keys"
    ProviderType.ANTHROPIC -> "https://console.anthropic.com/settings/keys"
    ProviderType.GEMINI -> "https://aistudio.google.com/apikey"
    ProviderType.DEEPSEEK -> "https://platform.deepseek.com/api_keys"
    ProviderType.GROQ -> "https://console.groq.com/keys"
    ProviderType.OPENROUTER -> "https://openrouter.ai/keys"
    ProviderType.CUSTOM -> null
}

@Composable
fun OnboardingScreen(
    state: OnboardingState,
    onSelectType: (ProviderType) -> Unit,
    onSecret: (String) -> Unit,
    onCustomUrl: (String) -> Unit,
    onCustomModel: (String) -> Unit,
    onStep: (Int) -> Unit,
    onTest: () -> Unit,
    onFinish: () -> Unit,
    onGitHubToken: (String) -> Unit = {},
    onConnectGitHub: () -> Unit = {},
    onGoal: (StartGoal) -> Unit = {}
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.step > 0) IconCircleButton(NineIcons.Back, "Kembali", { onStep(state.step - 1) }) else Spacer(Modifier.size(44.dp))
            // Tiga langkah saja: Key → Atur → Mulai. Bilah progres bersegmen + nama langkah.
            Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(3) { i ->
                        Box(
                            Modifier.width(40.dp).height(4.dp)
                                .background(if (i <= state.step) NineColors.PrimaryText else NineColors.Elevated, Radius.Pill)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Langkah ${state.step + 1} dari 3 · " + listOf("API key", "Cara kerja", "Mulai")[state.step.coerceIn(0, 2)],
                    style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText
                )
            }
            GhostButton(
                if (state.step < 2) "Lewati" else "Selesai",
                onClick = { if (state.step < 2) onStep(state.step + 1) else onFinish() },
                color = NineColors.TertiaryText
            )
        }
        AnimatedContent(
            targetState = state.step,
            transitionSpec = {
                (slideInHorizontally(tween(280)) { it / 5 } + fadeIn(tween(280))) togetherWith fadeOut(tween(160))
            },
            label = "onboarding",
            modifier = Modifier.weight(1f)
        ) { step ->
            when (step) {
                0 -> ConnectStep(state, onSelectType, onSecret, onCustomUrl, onCustomModel, onTest)
                1 -> SetupStep(onNext = { onStep(2) })
                else -> GoalStep(onGoal, github = { GitHubCard(state, onGitHubToken, onConnectGitHub) })
            }
        }
    }
}

@Composable
private fun Welcome(onNext: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
        AmbientGlowBox(Modifier.fillMaxWidth(), intensity = 0.2f, spread = 0.9f, bias = Offset(0.25f, 0.5f)) {
            Column(
                Modifier.padding(horizontal = NineSpacing.ScreenHWide, vertical = 64.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("9droid", style = MaterialTheme.typography.displayLarge, color = NineColors.PrimaryText)
                Text(
                    "Agent AI di HP-mu — berpikir, bekerja dengan tool, dan memakai semua API key-mu bergantian.",
                    style = MaterialTheme.typography.headlineSmall,
                    color = NineColors.TertiaryText
                )
            }
        }
        Column(
            Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Feature("Agent dengan tool", "Web, file, kode, gambar, ikon & MCP — jawaban mengalir realtime.")
            Feature("Router cerdas", "Banyak key & provider; pindah otomatis saat limit, pilih yang tercepat.")
            Feature("Aman", "API key dienkripsi di Android Keystore, tidak pernah keluar perangkat.")
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Mulai", onClick = onNext, icon = NineIcons.ChevronRight, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Feature(title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        StatusDot(KeyStatus.ACTIVE, Modifier.padding(top = 8.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
        }
    }
}

@Composable
private fun ConnectStep(
    state: OnboardingState,
    onSelectType: (ProviderType) -> Unit,
    onSecret: (String) -> Unit,
    onCustomUrl: (String) -> Unit,
    onCustomModel: (String) -> Unit,
    onTest: () -> Unit
) {
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = NineSpacing.ScreenH, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Hubungkan otak AI-nya", style = MaterialTheme.typography.headlineMedium, color = NineColors.PrimaryText)
                Text(
                    "Pilih satu penyedia dan tempel API key-nya. Key disimpan terenkripsi di HP ini. Penyedia lain bisa ditambah kapan saja.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NineColors.TertiaryText
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ProviderType.entries.forEach { t ->
                    ChoiceRow(
                        title = t.displayName,
                        subtitle = t.defaultModel.ifBlank { "Endpoint OpenAI-compatible milikmu" },
                        selected = state.type == t,
                        leading = { ProviderGlyph(t, size = 32.dp) },
                        onClick = { onSelectType(t) }
                    )
                }
            }
            if (state.type == ProviderType.CUSTOM) {
                SoftTextField(state.customUrl, onCustomUrl, "Base URL", placeholder = "https://host/v1", monospace = true, keyboardType = KeyboardType.Uri)
                SoftTextField(state.customModel, onCustomModel, "Model ID", placeholder = "qwen2.5-coder", monospace = true)
            }
            SoftTextField(
                value = state.secret,
                onValueChange = onSecret,
                label = "API key ${state.type.displayName}",
                placeholder = "Tempel key di sini",
                isSecret = true,
                monospace = true
            )
            keyUrl(state.type)?.let { url ->
                GhostButton("Belum punya key? Buat di ${url.removePrefix("https://").substringBefore('/')}", onClick = {
                    runCatching { uri.openUri(url) }
                }, icon = NineIcons.ChevronRight, color = NineColors.TertiaryText)
            }
            state.testMessage?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (state.testOk == true) KeyStatus.ACTIVE else KeyStatus.ERROR)
                    Spacer(Modifier.width(10.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
                }
            }
        }
        PrimaryButton(
            if (state.testing) "Menguji koneksi…" else "Simpan & uji",
            onClick = onTest,
            loading = state.testing,
            enabled = state.secret.isNotBlank() && (state.type != ProviderType.CUSTOM || (state.customUrl.isNotBlank() && state.customModel.isNotBlank())),
            icon = NineIcons.Lock,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NineSpacing.ScreenH, vertical = 12.dp)
        )
    }
}

@Composable
private fun Done(onFinish: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom) {
        AmbientGlowBox(Modifier.fillMaxWidth(), intensity = 0.18f, spread = 0.9f, bias = Offset(0.3f, 0.5f)) {
            Column(
                Modifier.padding(horizontal = NineSpacing.ScreenHWide, vertical = 64.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Siap.", style = MaterialTheme.typography.displayLarge, color = NineColors.PrimaryText)
                Text(
                    "Key tersimpan terenkripsi dan sudah lolos uji. Coba tanyakan sesuatu ke agent.",
                    style = MaterialTheme.typography.headlineSmall,
                    color = NineColors.TertiaryText
                )
            }
        }
        PrimaryButton(
            "Mulai chat",
            onClick = onFinish,
            icon = NineIcons.Chat,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NineSpacing.ScreenH, vertical = 16.dp)
        )
    }
}

/** Langkah 2: "Atur otomatis" — 3 pertanyaan yang mengisi pengaturan awal. */
@Composable
private fun SetupStep(onNext: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = NineSpacing.ScreenH, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Atur cara kerjanya", style = MaterialTheme.typography.headlineMedium, color = NineColors.PrimaryText)
        Text("Tiga pertanyaan singkat. Sisanya 9droid atur sendiri.", style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
        com.ninedroid.app.ui.screens.settings.AutoSetupContent(onApplied = onNext, buttonLabel = "Lanjut")
    }
}

/** GitHub opsional — dilipat di langkah terakhir, untuk yang ingin membuat aplikasi/website. */
@Composable
private fun GitHubCard(state: OnboardingState, onToken: (String) -> Unit, onConnect: () -> Unit) {
    val uri = LocalUriHandler.current
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val connected = state.githubMessage?.startsWith("Terhubung") == true
    Column(
        Modifier.fillMaxWidth().background(NineColors.Surface, Radius.Panel).pressable(scaleTo = 0.99f) { if (!connected) open = !open }.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🐙", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(if (connected) "GitHub tersambung" else "Sambungkan GitHub (opsional)", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                Text(
                    state.githubMessage?.takeIf { connected } ?: "Untuk membuat aplikasi Android & website. Bisa juga nanti di Pengaturan → Koneksi.",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
                )
            }
        }
        if (open && !connected) {
            Text(
                "Buat Personal Access Token (fine-grained) dengan izin Contents, Workflows, Administration, Pages (Read and write) dan Actions (Read).",
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
            GhostButton("Buat token di GitHub", onClick = { uri.openUri("https://github.com/settings/personal-access-tokens/new") }, icon = NineIcons.Share)
            SoftTextField(value = state.githubToken, onValueChange = onToken, label = "Token GitHub", placeholder = "github_pat_…", monospace = true, isSecret = true)
            state.githubMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError) }
            PrimaryButton(
                if (state.githubBusy) "Menghubungkan…" else "Hubungkan",
                onClick = onConnect, enabled = state.githubToken.isNotBlank() && !state.githubBusy, loading = state.githubBusy,
                icon = NineIcons.Key, modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Langkah 3: pilih tujuan pertama. */
@Composable
private fun GoalStep(onGoal: (StartGoal) -> Unit, github: @Composable () -> Unit = {}) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = NineSpacing.ScreenH, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("Siap! Mau mulai dari mana?", style = MaterialTheme.typography.headlineMedium, color = NineColors.PrimaryText)
        Text("Pilih satu untuk langsung mencoba. Atau ketuk Selesai untuk chat bebas.",
            style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
        github()
        START_GOALS.forEach { g ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(NineColors.Surface, Radius.Panel)
                    .pressable(scaleTo = 0.98f) { onGoal(g) }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(g.emoji, style = MaterialTheme.typography.headlineSmall)
                Column(Modifier.weight(1f)) {
                    Text(g.title, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                    Text(g.subtitle, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                }
            }
        }
    }
}

@Preview(name = "Onboarding · Welcome", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun OnboardingWelcomePreview() {
    NineDroidTheme {
        OnboardingScreen(OnboardingState(), {}, {}, {}, {}, {}, {}, {})
    }
}

@Preview(name = "Onboarding · Connect", widthDp = 390, heightDp = 1200, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun OnboardingConnectPreview() {
    NineDroidTheme {
        OnboardingScreen(
            OnboardingState(step = 1, type = ProviderType.ANTHROPIC, secret = "sk-ant-xxxx", testOk = false, testMessage = "HTTP 401: invalid x-api-key"),
            {}, {}, {}, {}, {}, {}, {}
        )
    }
}
