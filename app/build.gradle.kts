plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val clipForgeVersionName = rootProject.file("version.properties")
    .readLines()
    .firstOrNull { it.startsWith("versionName=") }
    ?.substringAfter('=')
    ?.trim()
    .orEmpty()
    .ifBlank { "0.1.0" }
val clipForgeBuildNumber = providers.gradleProperty("buildNumber").orNull?.toIntOrNull() ?: 1

val stableKeystorePath = System.getenv("CLIPFORGE_KEYSTORE")
val stableKeystorePassword = System.getenv("CLIPFORGE_KEYSTORE_PASSWORD")
val stableKeyAlias = System.getenv("CLIPFORGE_KEY_ALIAS")
val stableKeyPassword = System.getenv("CLIPFORGE_KEY_PASSWORD")
val stableSigningAvailable = listOf(
    stableKeystorePath,
    stableKeystorePassword,
    stableKeyAlias,
    stableKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "app.clipforge"
    compileSdk = 37

    defaultConfig {
        applicationId = "app.clipforge"
        minSdk = 26
        targetSdk = 37
        versionCode = clipForgeBuildNumber
        versionName = clipForgeVersionName
    }

    signingConfigs {
        if (stableSigningAvailable) {
            create("stable") {
                storeFile = file(stableKeystorePath!!)
                storePassword = stableKeystorePassword
                keyAlias = stableKeyAlias
                keyPassword = stableKeyPassword
            }
        }
    }

    buildTypes {
        if (stableSigningAvailable) {
            getByName("debug") {
                signingConfig = signingConfigs.getByName("stable")
            }
            getByName("release") {
                signingConfig = signingConfigs.getByName("stable")
            }
        }
    }

    sourceSets.getByName("main") {
        jniLibs.srcDir(layout.buildDirectory.dir("generated/deepfilternet/jni").get().asFile)
        assets.srcDir(layout.buildDirectory.dir("generated/deepfilternet/assets").get().asFile)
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
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*"
            )
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.06.01")
    implementation(composeBom)

    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    // Match XFiles: Expressive APIs are public on the Material3 1.5 alpha line.
    implementation("androidx.compose.material3:material3:1.5.0-alpha23")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.media3:media3-exoplayer:1.11.0")
    implementation("androidx.media3:media3-ui:1.11.0")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
    // Smart cut re-encodes only the GOP fragments that contain an exact boundary. The full LGPL
    // build supplies OpenH264/Kvazaar while keeping the app outside the GPL x264/x265 variants.
    implementation("dev.ffmpegkit-maintained:ffmpeg-kit-full:8.1.7")
    // ffmpeg-kit 8.1.7 is published without its required smart-exception dependency in the Maven
    // POM. Without this, FFmpegKitConfig crashes at runtime before FFmpeg can start.
    implementation("com.arthenica:smart-exception-java:0.2.1")

    testImplementation("junit:junit:4.13.2")
}
