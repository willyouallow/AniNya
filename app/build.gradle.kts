import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.aninya.android.application)
    alias(libs.plugins.aninya.android.compose)
    alias(libs.plugins.aninya.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

fun resolveSecret(propName: String, localKey: String, envName: String): String =
    ((findProperty(propName) as? String)
        ?: System.getenv(envName)
        ?: localProps.getProperty(localKey)
        ?: "").trim().replace("\"", "")

val githubUpdateRepo = resolveSecret("aninyaGithubRepo", "aninya.github.repo", "ANINYA_GITHUB_REPO")
    .ifBlank { "willyouallow/AniNya" }
val shikimoriClientId = resolveSecret("aninyaShikimoriClientId", "aninya.shikimori.clientId", "SHIKIMORI_CLIENT_ID")
val shikimoriClientSecret = resolveSecret("aninyaShikimoriClientSecret", "aninya.shikimori.clientSecret", "SHIKIMORI_CLIENT_SECRET")
val aniListClientId = resolveSecret("aninyaAniListClientId", "aninya.anilist.clientId", "ANILIST_CLIENT_ID")
val malClientId = resolveSecret("aninyaMalClientId", "aninya.mal.clientId", "MAL_CLIENT_ID")

val releaseKeystorePath = (findProperty("aninyaKeystorePath") as? String)
    ?: System.getenv("ANINYA_KEYSTORE_PATH")
val releaseKeystorePassword = (findProperty("aninyaKeystorePassword") as? String)
    ?: System.getenv("ANINYA_KEYSTORE_PASSWORD")
val releaseKeyAlias = (findProperty("aninyaKeyAlias") as? String)
    ?: System.getenv("ANINYA_KEY_ALIAS")
val releaseKeyPassword = (findProperty("aninyaKeyPassword") as? String)
    ?: System.getenv("ANINYA_KEY_PASSWORD")

val hasReleaseSigning = !releaseKeystorePath.isNullOrBlank() &&
    File(releaseKeystorePath).exists() &&
    !releaseKeystorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

android {
    namespace = "com.aninya.app"

    defaultConfig {
        applicationId = "com.aninya.app"
        versionCode = 11
        versionName = "0.6.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GITHUB_UPDATE_REPO", "\"$githubUpdateRepo\"")
        buildConfigField("String", "SHIKIMORI_CLIENT_ID", "\"$shikimoriClientId\"")
        buildConfigField("String", "SHIKIMORI_CLIENT_SECRET", "\"$shikimoriClientSecret\"")
        buildConfigField("String", "ANILIST_CLIENT_ID", "\"$aniListClientId\"")
        buildConfigField("String", "MAL_CLIENT_ID", "\"$malClientId\"")
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }

    if (hasReleaseSigning) {
        signingConfigs {
            create("release") {
                storeFile = File(releaseKeystorePath!!)
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("full") {
            dimension = "distribution"
            buildConfigField("boolean", "HAS_EXTENSIONS", "true")
            resValue("string", "app_name", "AniNya")
        }
        create("store") {
            dimension = "distribution"
            applicationIdSuffix = ".store"
            buildConfigField("boolean", "HAS_EXTENSIONS", "false")
            resValue("string", "app_name", "AniNya Store")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            val devAbi = providers.gradleProperty("devAbi").orNull?.trim()
            if (!devAbi.isNullOrEmpty()) {
                include(devAbi)
            } else {
                include("arm64-v8a", "armeabi-v7a", "x86_64")
            }
            isUniversalApk = false
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            pickFirsts += "lib/**/libc++_shared.so"
            // Exclude legacy 4KB-aligned FFmpegKit JNI wrappers for full Android 15/16 (16KB page size) support.
            // libmpv only dynamically links against the 16KB-aligned FFmpeg libraries (libavcodec, libavformat, etc.).
            excludes += setOf(
                "lib/**/libffmpegkit.so",
                "lib/**/libffmpegkit_abidetect.so",
            )
        }
    }
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.model)
    implementation(projects.core.datastore)
    implementation(projects.core.database)
    implementation(projects.core.network)
    implementation(projects.core.designsystem)
    implementation(projects.core.player)

    implementation(projects.provider.api)
    implementation(projects.provider.aniliberty)
    "fullImplementation"(projects.provider.aniyomiBridge)
    implementation(projects.data.catalog)
    implementation(projects.data.tracker)
    implementation(projects.data.download)

    implementation(projects.feature.home)
    implementation(projects.feature.catalog)
    implementation(projects.feature.details)
    implementation(projects.feature.player)
    implementation(projects.feature.extensions)
    implementation(projects.feature.library)
    implementation(projects.feature.downloads)

    implementation(libs.coil.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.compose.material3.adaptive.nav)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.hilt.work)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
