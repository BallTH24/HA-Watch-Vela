import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Read shared signing credentials from ../sign/signing.env (gitignored).
// NEVER hardcode keystore passwords in source control.
val signingEnvFile = rootProject.file("../sign/signing.env")
val signingEnv = Properties().apply {
    if (signingEnvFile.isFile) {
        signingEnvFile.inputStream().use { load(it) }
    }
}

fun signProp(key: String): String? =
    System.getenv(key)?.takeIf { it.isNotBlank() }
        ?: (project.findProperty(key) as String?)?.takeIf { it.isNotBlank() }
        ?: signingEnv.getProperty(key)?.takeIf { it.isNotBlank() }

val storeFileRel = signProp("HA_STORE_FILE") ?: "../sign/shared-signing.p12"
val sharedStoreFile = rootProject.file(storeFileRel).takeIf { it.isFile }
val sharedStorePassword = signProp("HA_STORE_PASSWORD")
val sharedKeyAlias = signProp("HA_KEY_ALIAS") ?: "hawatch"
val sharedKeyPassword = signProp("HA_KEY_PASSWORD") ?: sharedStorePassword
val sharedStoreType = signProp("HA_STORE_TYPE") ?: "PKCS12"
val hasSharedKey = sharedStoreFile != null && !sharedStorePassword.isNullOrBlank()

android {
    namespace = "com.novalab.hawatch"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.novalab.hawatch"
        minSdk = 26
        targetSdk = 37
        versionCode = 100
        versionName = "1.0.0"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (hasSharedKey) {
            create("shared") {
                storeFile = sharedStoreFile
                storeType = sharedStoreType
                storePassword = sharedStorePassword
                keyAlias = sharedKeyAlias
                keyPassword = sharedKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // Must use the exact same certificate as watch/sign/ for Mi Fitness XMS signature check.
            if (hasSharedKey) {
                signingConfig = signingConfigs.getByName("shared")
            }
            buildConfigField("boolean", "ALLOW_PRIVATE_HTTP_BUILD", "true")
            isMinifyEnabled = false
        }
        release {
            if (hasSharedKey) {
                signingConfig = signingConfigs.getByName("shared")
            }
            buildConfigField("boolean", "ALLOW_PRIVATE_HTTP_BUILD", "false")
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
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

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)

    implementation(libs.okhttp)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
}
