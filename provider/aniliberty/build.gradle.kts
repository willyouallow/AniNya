plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aninya.provider.aniliberty"
}

dependencies {
    api(projects.provider.api)
    implementation(projects.core.network)
}
