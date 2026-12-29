plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aninya.core.model"
}

dependencies {
    api(projects.core.common)
    api(libs.kotlinx.serialization.json)
}
