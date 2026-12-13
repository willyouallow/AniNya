plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.compose)
    alias(libs.plugins.aninya.android.hilt)
}

android {
    namespace = "com.aninya.feature.catalog"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.model)
    implementation(projects.core.datastore)
    implementation(projects.core.designsystem)
    implementation(projects.core.database)
    implementation(projects.data.catalog)
    implementation(projects.data.tracker)

    implementation(libs.coil.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.navigation.compose)
}
