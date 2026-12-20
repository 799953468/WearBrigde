plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.alfred.wearbridge"
    compileSdk = 37

    defaultConfig {
        // Reverse DNS of nameidi.com.cn (verified for the official LSPosed module repo).
        // The Java package (namespace) intentionally stays com.alfred.wearbridge.
        applicationId = "cn.com.nameidi.wearbridge"
        minSdk = 34
        targetSdk = 37
        val overrideVersionCode = providers.gradleProperty("appVersionCode")
            .orElse(providers.environmentVariable("APP_VERSION_CODE"))
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { raw ->
                raw.toIntOrNull()?.takeIf { it > 0 }
                    ?: throw org.gradle.api.GradleException(
                        "Invalid appVersionCode '$raw': expected a positive integer."
                    )
            }
        val overrideVersionName = providers.gradleProperty("appVersionName")
            .orElse(providers.environmentVariable("APP_VERSION_NAME"))
            .orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        versionCode = overrideVersionCode ?: 11
        versionName = overrideVersionName ?: "0.9.0"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Optional release signing, read from environment variables (used by GitHub Actions).
    // When unset, release builds fall back to the debug key so they still install.
    val releaseStoreFile = System.getenv("SIGNING_STORE_FILE")?.let(::file)?.takeIf { it.exists() }
    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS")
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // See proguard-rules.pro for keep rules for the hook entry and ModuleStatus
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Fall back to the debug signing config when no release signing is configured, for easy installation
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    // libxposed API 102 is provided at runtime by the framework (LSPosed/Vector).
    compileOnly("io.github.libxposed:api:102.0.0")
    // Module-app side of the framework service: publishes the switches as remote preferences.
    implementation("io.github.libxposed:service:102.0.0")
    // Companion-only static DEX scanner (never loaded inside hooked target processes).
    implementation("org.luckypray:dexkit:2.0.2")

    testImplementation("junit:junit:4.13.2")

    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-icons:0.9.4")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
}
