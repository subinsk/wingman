import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.room)
}

android {
    namespace = "com.wingman.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.wingman.app"
        minSdk = 31
        targetSdk = 37
        versionCode = 3
        versionName = "1.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // LiteRT-LM only ships arm64-v8a and x86_64 natives; the phone is arm64, the emulator x86_64.
        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    // Release signing: the keystore and its passwords live outside the repo. Point the Gradle property
    // `wingmanKeystoreProps` (e.g. in GRADLE_USER_HOME/gradle.properties) at a properties file with
    // storeFile / storePassword / keyAlias / keyPassword. Without it, release builds use the debug key.
    val keystoreProps = providers.gradleProperty("wingmanKeystoreProps").orNull
        ?.let { file(it) }
        ?.takeIf { it.isFile }
        ?.let { f -> Properties().apply { f.inputStream().use { load(it) } } }

    signingConfigs {
        if (keystoreProps != null) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            // R8 stays off: LiteRT-LM looks up Kotlin classes from native code and ships no keep rules.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    // Splash screen (M5): installSplashScreen() to hold it until Home has data, and its exit animation.
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // ProcessLifecycleOwner (M4): keep the model warm in the foreground, release it 2 minutes after.
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)

    // Daily reminder safety sweep (M2); @HiltWorker needs both the Dagger and the androidx.hilt processors.
    implementation(libs.androidx.work.runtime)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    // Home screen widget (M3). Its POM asks for work-runtime 2.7.1; the 2.12.0 above wins.
    implementation(libs.androidx.glance.appwidget)

    // On-device Gemma 4 E2B (M4). Google Maven only; ships arm64-v8a and x86_64 natives (16 KB aligned).
    implementation(libs.litertlm.android)

    // Location reminders (v3): geofencing and "use my current location". No maps, no network calls of our own.
    implementation(libs.play.services.location)

    // Gmail read-only sync (v4): AuthorizationClient for the gmail.readonly token. The REST calls are our own
    // HttpURLConnection code (sync/gmail/), the only network code in the app.
    implementation(libs.play.services.auth)

    // App lock (v2): BiometricPrompt needs a FragmentActivity; fragment-ktx overrides biometric's old fragment.
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.fragment.ktx)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)

    // Room migration test (app/src/androidTest); exported schemas reach it as test assets via the Room plugin.
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
