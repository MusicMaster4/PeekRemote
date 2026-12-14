plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun computeVersionCode(versionName: String): Int {
    val clean = versionName.trim().removePrefix("v")
    val m = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-testing\.(\d+))?""").find(clean)
        ?: return 1000001
    val major = m.groupValues[1].toIntOrNull() ?: 1
    val minor = m.groupValues[2].toIntOrNull() ?: 0
    val patch = m.groupValues[3].toIntOrNull() ?: 0
    val testingNum = m.groupValues[4].toIntOrNull()
    val sub = if (testingNum != null) testingNum.coerceIn(0, 998) else 999
    return (((major * 10 + minor) * 100 + patch) * 1000) + sub
}

val resolvedVersionName = (
    project.findProperty("peekVersionName") as? String
        ?: System.getenv("PEEK_VERSION_NAME")
        ?: "1.0.22-testing.0"
).removePrefix("v")

val resolvedChannel = (
    project.findProperty("peekUpdateChannel") as? String
        ?: System.getenv("PEEK_UPDATE_CHANNEL")
        ?: if (resolvedVersionName.contains("-testing", ignoreCase = true)) "testing" else "main"
).lowercase()

val resolvedVersionCode = (
    (project.findProperty("peekVersionCode") as? String)?.toIntOrNull()
        ?: System.getenv("PEEK_VERSION_CODE")?.toIntOrNull()
        ?: computeVersionCode(resolvedVersionName)
)

val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH") ?: ""
val keystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
val keyAliasEnv = System.getenv("ANDROID_KEY_ALIAS") ?: ""
val keyPasswordEnv = System.getenv("ANDROID_KEY_PASSWORD") ?: ""
val hasReleaseSigning = keystorePath.isNotBlank() && file(keystorePath).exists() &&
    keystorePassword.isNotBlank() && keyAliasEnv.isNotBlank() && keyPasswordEnv.isNotBlank()

android {
    namespace = "com.peekremote.mobile"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.peekremote.mobile"
        minSdk = 26
        targetSdk = 35
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName

        buildConfigField("String", "UPDATE_CHANNEL", "\"$resolvedChannel\"")
        buildConfigField("String", "GITHUB_REPO", "\"MusicMaster4/PeekRemote\"")
        buildConfigField("String", "APP_VERSION_NAME", "\"$resolvedVersionName\"")
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = keystorePassword
                keyAlias = keyAliasEnv
                keyPassword = keyPasswordEnv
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
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = null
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
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    // Native open-source CameraX + ZXing QR scanner (zero Play Services dependency)
    val cameraxVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")

    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
