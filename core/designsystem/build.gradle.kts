plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.compose)
}

android {
    namespace = "com.aninya.core.designsystem"
}

dependencies {
    api(projects.core.model)
    api(libs.androidx.compose.material.icons.extended)
    api(libs.androidx.palette.ktx)
}
