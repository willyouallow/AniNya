plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aninya.core.player"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    api(libs.mpv.android.lib)
    api(libs.ffmpeg.kit)
    implementation(libs.smart.exception.java)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit4)
}
