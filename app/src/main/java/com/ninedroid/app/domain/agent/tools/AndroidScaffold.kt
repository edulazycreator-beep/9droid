package com.ninedroid.app.domain.agent.tools

/**
 * Template proyek Android (Kotlin + Jetpack Compose + Material 3) yang sudah terbukti
 * ter-build di GitHub Actions. Tidak memakai gradle-wrapper.jar (biner): workflow memakai
 * Gradle dari gradle/actions/setup-gradle.
 */
object AndroidScaffold {

    const val AGP = "8.7.3"
    const val KOTLIN = "2.0.21"
    const val COMPOSE_BOM = "2024.12.01"
    const val GRADLE = "8.10.2"

    fun files(appName: String, packageName: String, minSdk: Int, themeColor: String): Map<String, String> {
        val pkgPath = packageName.replace('.', '/')
        val safeName = appName.replace("\"", "'")
        val color = themeColor.removePrefix("#").takeIf { it.matches(Regex("[0-9A-Fa-f]{6}")) }?.uppercase() ?: "6750A4"
        return linkedMapOf(
            "settings.gradle.kts" to """
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "${safeName.replace(Regex("[^A-Za-z0-9 _-]"), "").ifBlank { "App" }}"
include(":app")
""".trimStart(),
            "build.gradle.kts" to """
plugins {
    id("com.android.application") version "$AGP" apply false
    id("org.jetbrains.kotlin.android") version "$KOTLIN" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "$KOTLIN" apply false
}
""".trimStart(),
            "gradle.properties" to """
org.gradle.jvmargs=-Xmx4g -Dfile.encoding=UTF-8
org.gradle.parallel=true
org.gradle.caching=true
android.useAndroidX=true
android.nonTransitiveRClass=true
kotlin.code.style=official
""".trimStart(),
            ".gitignore" to """
*.iml
.gradle/
/local.properties
/.idea/
.DS_Store
/build/
/app/build/
/captures/
.externalNativeBuild/
.cxx/
""".trimStart(),
            "app/build.gradle.kts" to """
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "$packageName"
    compileSdk = 35

    defaultConfig {
        applicationId = "$packageName"
        minSdk = $minSdk
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Ditandatangani dengan debug key agar APK release bisa langsung dipasang.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:$COMPOSE_BOM")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
""".trimStart(),
            "app/src/main/AndroidManifest.xml" to """
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <application
        android:allowBackup="true"
        android:icon="@drawable/ic_launcher"
        android:roundIcon="@drawable/ic_launcher"
        android:label="@string/app_name"
        android:supportsRtl="true"
        android:theme="@style/Theme.App">
        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:theme="@style/Theme.App">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
""".trimStart(),
            "app/src/main/res/values/strings.xml" to """
<resources>
    <string name="app_name">${escapeXml(appName)}</string>
</resources>
""".trimStart(),
            "app/src/main/res/values/themes.xml" to """
<resources>
    <style name="Theme.App" parent="android:Theme.Material.NoActionBar">
        <item name="android:statusBarColor">@android:color/transparent</item>
        <item name="android:navigationBarColor">@android:color/transparent</item>
    </style>
</resources>
""".trimStart(),
            "app/src/main/res/drawable/ic_launcher.xml" to """
<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
    <path android:fillColor="#FF$color" android:pathData="M0,0h108v108h-108z" />
    <path android:fillColor="#FFFFFFFF" android:pathData="M54,30a24,24 0,1 1,0 48a24,24 0,1 1,0 -48z" />
</vector>
""".trimStart(),
            "app/src/main/java/$pkgPath/MainActivity.kt" to """
package $packageName

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import $packageName.ui.AppTheme
import $packageName.ui.HomeScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                HomeScreen()
            }
        }
    }
}
""".trimStart(),
            "app/src/main/java/$pkgPath/ui/Theme.kt" to """
package $packageName.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Brand = Color(0xFF$color)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Brand)
        else -> lightColorScheme(primary = Brand)
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
""".trimStart(),
            "app/src/main/java/$pkgPath/ui/HomeScreen.kt" to """
package $packageName.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    var count by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(topBar = { TopAppBar(title = { Text("${escapeKotlin(appName)}") }) }) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Halo dari ${escapeKotlin(appName)}", style = MaterialTheme.typography.headlineSmall)
            Text("Ditekan ${'$'}count kali")
            Button(onClick = { count++ }) { Text("Tekan") }
        }
    }
}
""".trimStart(),
            ".github/workflows/android.yml" to """
name: Android Build

on:
  push:
    branches: [ main, master ]
  workflow_dispatch:

jobs:
  build:
    runs-on: ubuntu-latest
    timeout-minutes: 40
    steps:
      - uses: actions/checkout@v4

      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "17"

      - uses: android-actions/setup-android@v3
        with:
          packages: "platform-tools platforms;android-35 build-tools;35.0.0"

      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: "$GRADLE"

      - name: Build APK
        run: gradle assembleDebug --stacktrace --no-daemon

      - uses: actions/upload-artifact@v4
        with:
          name: app-debug
          path: app/build/outputs/apk/debug/*.apk
""".trimStart(),
            "AGENTS.md" to """
# Aturan proyek untuk AI agent

- Bahasa & UI: Kotlin + Jetpack Compose + Material 3. Jangan memakai XML layout atau AppCompat.
- Package: `$packageName`. Kode di `app/src/main/java/$pkgPath/` (layar di `ui/`).
- Versi terkunci (sudah terbukti build): AGP $AGP, Kotlin $KOTLIN, Compose BOM $COMPOSE_BOM, Gradle $GRADLE. Jangan diubah tanpa alasan kuat.
- Tambah dependency hanya di `app/build.gradle.kts` dengan versi yang pasti ada di Maven Central/Google.
- Hindari kapt/ksp (Room, Hilt) kecuali benar-benar diperlukan; untuk data sederhana pakai SharedPreferences/DataStore.
- Setiap perubahan harus tetap lolos build GitHub Actions (`.github/workflows/android.yml`). Cek dengan github_actions_status setelah commit.
- Ubah file yang sudah ada dengan edit kecil (github_edit_file), bukan menulis ulang seluruh file.
""".trimStart(),
            "README.md" to """
# ${appName}

Aplikasi Android (Kotlin + Jetpack Compose) yang dibuat oleh 9droid Android Builder.

- Package: `$packageName`
- Build otomatis di GitHub Actions setiap push → unduh APK di tab **Actions** → run terbaru → **Artifacts** → `app-debug`.
""".trimStart()
        )
    }

    private fun escapeXml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("'", "\\'").replace("\"", "\\\"")

    private fun escapeKotlin(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$")
}
