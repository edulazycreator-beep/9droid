plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.ninedroid.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.ninedroid.app"
        minSdk = 26
        targetSdk = 35
        // Nomor versi naik otomatis tiap build CI (dipakai pemeriksa update di aplikasi).
        val run = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = run
        versionName = "1.0.$run"
        vectorDrawables { useSupportLibrary = true }
    }

    // Kunci rilis tetap (dari secret GitHub) supaya update bisa dipasang di atas versi lama.
    val releaseKeystore = rootProject.file("release.jks")
    signingConfigs {
        if (releaseKeystore.exists()) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("NINEDROID_KEYSTORE_PASS")
                keyAlias = System.getenv("NINEDROID_KEY_ALIAS") ?: "9droid"
                keyPassword = System.getenv("NINEDROID_KEYSTORE_PASS")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Ditandatangani dengan debug key agar APK release dari CI bisa langsung di-install.
            // Ganti dengan signingConfig milik Anda untuk rilis Play Store.
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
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
        buildConfig = true
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    // Satu APK per prosesor: HP modern (arm64) tidak ikut mengunduh pustaka 32-bit → APK jauh lebih kecil.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }
    packaging {
        resources {
            excludes += setOf(
                // Tabel kripto pasca-kuantum BouncyCastle (picnic/sike, ±7,5 MB) — tidak dipakai aplikasi.
                "org/bouncycastle/pqc/**",
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/INDEX.LIST",
                "/META-INF/DEPENDENCIES",
                "/META-INF/LICENSE*",
                "/META-INF/NOTICE*",
                "/META-INF/versions/9/module-info.class"
            )
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    // Baseline Profile: kode penting dikompilasi saat APK dipasang → buka aplikasi & scroll lebih cepat (juga untuk APK di luar Play Store).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)
    implementation(libs.okhttp.logging)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.rhino)
    implementation(libs.pdfbox.android)
    // Pindai QR kode sambung VPS (UI kamera dari Google Play services, tanpa izin kamera).
    implementation(libs.gms.code.scanner)
    // Mode offline: model bahasa kecil berjalan di HP.
    implementation(libs.mediapipe.genai)
    // Maskot 3D (Filament + glTF).
}
