plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Numero di versione: su GitHub Actions cresce a ogni compilazione, così ogni APK nuovo si installa sopra il vecchio
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

// Chiave di firma fissa (dai secret di GitHub): con la stessa chiave Android permette di aggiornare l'app
val keystorePath: String? = System.getenv("RT_KEYSTORE")

// «Cerca aggiornamenti»: chiave di SOLA LETTURA del repository privato (secret di GitHub, mai nel codice)
val tokenAggiornamenti: String = System.getenv("RT_UPDATE_TOKEN")?.trim() ?: ""

android {
    namespace = "it.zimu96.recordingtranscription"
    compileSdk = 35

    defaultConfig {
        applicationId = "it.zimu96.recordingtranscription"
        minSdk = 29
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.2.$buildNumber"
        buildConfigField("String", "TOKEN_AGGIORNAMENTI", "\"$tokenAggiornamenti\"")
        buildConfigField("String", "REPO_AGGIORNAMENTI", "\"zimu96/recording-transcription\"")

        // Solo i telefoni a 64 bit (come il Realme): APK più piccolo
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    signingConfigs {
        create("fissa") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("RT_KEYSTORE_PASSWORD")
                keyAlias = "rt"
                keyPassword = System.getenv("RT_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (keystorePath != null) {
                signingConfig = signingConfigs.getByName("fissa")
            }
        }
    }

    // Codificatore MP3 (LAME, in C)
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    // sherpa-onnx: serve solo la libreria JNI (+ onnxruntime); le API C/C++ no
    packaging {
        jniLibs {
            excludes += listOf("**/libsherpa-onnx-c-api.so", "**/libsherpa-onnx-cxx-api.so")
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
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    // Trascrizione sul telefono (Parakeet): sherpa-onnx, scaricato dal workflow in app/libs
    implementation(files("libs/sherpa-onnx-2.0.3.aar"))
}
