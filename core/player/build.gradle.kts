plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.compose)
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

    testImplementation(libs.junit4)
}
