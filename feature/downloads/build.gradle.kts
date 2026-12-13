plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.compose)
    alias(libs.plugins.aninya.android.hilt)
}

android {
    namespace = "com.aninya.feature.downloads"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.model)
    implementation(projects.core.datastore)
    implementation(projects.core.designsystem)
    implementation(projects.data.download)

    implementation(libs.coil.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.navigation.compose)
}
