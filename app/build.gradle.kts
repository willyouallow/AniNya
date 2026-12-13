import java.io.File

plugins {
    alias(libs.plugins.aninya.android.application)
    alias(libs.plugins.aninya.android.compose)
    alias(libs.plugins.aninya.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

val githubUpdateRepo = (findProperty("aninyaGithubRepo") as? String)
    ?: System.getenv("ANINYA_GITHUB_REPO")
    ?: ""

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
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GITHUB_UPDATE_REPO", "\"${githubUpdateRepo.replace("\"", "")}\"")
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
            include("arm64-v8a", "armeabi-v7a", "x86_64")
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
