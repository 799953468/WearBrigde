import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

data class WatchLinkBuildIdentity(
    val certSha256: String,
    val authKeyHex: String,
)

fun deriveWatchLinkIdentity(
    storeFile: File?,
    storePassword: String?,
    keyAlias: String?,
    keyPassword: String?,
    extraSecret: String,
): WatchLinkBuildIdentity {
    if (storeFile == null || !storeFile.exists() || storePassword == null || keyAlias == null) {
        return WatchLinkBuildIdentity("", "")
    }
    val keyPass = (keyPassword ?: storePassword).toCharArray()
    val storePass = storePassword.toCharArray()
    val ks = listOf("PKCS12", "JKS", KeyStore.getDefaultType()).distinct().firstNotNullOfOrNull { type ->
        runCatching {
            KeyStore.getInstance(type).apply {
                storeFile.inputStream().use { load(it, storePass) }
            }
        }.getOrNull()
    } ?: return WatchLinkBuildIdentity("", "")

    val cert = ks.getCertificate(keyAlias) ?: return WatchLinkBuildIdentity("", "")
    val privKey = runCatching { ks.getKey(keyAlias, keyPass) }.getOrNull()
        ?: return WatchLinkBuildIdentity("", "")
    val privBytes = privKey.encoded ?: return WatchLinkBuildIdentity("", "")

    val certSha256 = MessageDigest.getInstance("SHA-256")
        .digest(cert.encoded)
        .joinToString("") { "%02x".format(it) }
    val mac = Mac.getInstance("HmacSHA256").apply {
        init(SecretKeySpec(privBytes, "HmacSHA256"))
    }
    val authKeyHex = mac.doFinal("wearbridge-watchlink-auth-v2|$certSha256|$extraSecret".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return WatchLinkBuildIdentity(certSha256 = certSha256, authKeyHex = authKeyHex)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun resolveSetting(envName: String, propName: String): String? =
    System.getenv(envName)?.trim()?.takeIf { it.isNotEmpty() }
        ?: providers.gradleProperty(propName).orNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: localProps.getProperty(propName)?.trim()?.takeIf { it.isNotEmpty() }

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
        versionCode = overrideVersionCode ?: 12
        versionName = overrideVersionName ?: "0.10.0"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Optional release signing, read from environment variables, Gradle properties, or local.properties.
    // When unset, release builds fall back to the debug key so they still install.
    val releaseStorePath = resolveSetting("SIGNING_STORE_FILE", "signing.storeFile")
    val releaseStoreFile = releaseStorePath?.let(::file)?.takeIf { it.exists() }
    val releaseStorePassword = resolveSetting("SIGNING_STORE_PASSWORD", "signing.storePassword")
    val releaseKeyAlias = resolveSetting("SIGNING_KEY_ALIAS", "signing.keyAlias")
    val releaseKeyPassword = resolveSetting("SIGNING_KEY_PASSWORD", "signing.keyPassword")
    val watchLinkSecret = resolveSetting("WATCHLINK_SECRET", "watchlink.secret").orEmpty()

    signingConfigs {
        if (releaseStoreFile != null && releaseStorePassword != null && releaseKeyAlias != null) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword ?: releaseStorePassword
            }
        }
    }

    val debugSigning = signingConfigs.getByName("debug")
    val debugIdentity = deriveWatchLinkIdentity(
        storeFile = debugSigning.storeFile,
        storePassword = debugSigning.storePassword,
        keyAlias = debugSigning.keyAlias,
        keyPassword = debugSigning.keyPassword,
        extraSecret = watchLinkSecret,
    )
    val hasReleaseSigning = signingConfigs.findByName("release") != null
    val releaseIdentity = if (hasReleaseSigning) {
        deriveWatchLinkIdentity(
            storeFile = releaseStoreFile,
            storePassword = releaseStorePassword,
            keyAlias = releaseKeyAlias,
            keyPassword = releaseKeyPassword,
            extraSecret = watchLinkSecret,
        )
    } else {
        debugIdentity
    }

    buildTypes {
        debug {
            buildConfigField("String", "WATCHLINK_CERT_SHA256", "\"${debugIdentity.certSha256}\"")
            buildConfigField("String", "WATCHLINK_AUTH_KEY", "\"${debugIdentity.authKeyHex}\"")
            buildConfigField("boolean", "WATCHLINK_IS_RELEASE_KEY", "false")
        }
        release {
            // See proguard-rules.pro for keep rules for the hook entry and ModuleStatus
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Fall back to the debug signing config when no release signing is configured, for easy installation
            signingConfig = signingConfigs.findByName("release") ?: debugSigning
            buildConfigField("String", "WATCHLINK_CERT_SHA256", "\"${releaseIdentity.certSha256}\"")
            buildConfigField("String", "WATCHLINK_AUTH_KEY", "\"${releaseIdentity.authKeyHex}\"")
            buildConfigField("boolean", "WATCHLINK_IS_RELEASE_KEY", "$hasReleaseSigning")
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
    // Wear OS Data Layer link to the DirtyFrag watch plugin (same applicationId).
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
}
