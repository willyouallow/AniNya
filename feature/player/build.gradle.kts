plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.compose)
    alias(libs.plugins.aninya.android.hilt)
}

android {
    namespace = "com.aninya.feature.player"
}

dependencies {
    implementation(projects.core.common)
    implementation(projects.core.model)
    implementation(projects.core.datastore)
    implementation(projects.core.designsystem)
    implementation(projects.core.player)
    implementation(projects.data.catalog)
    implementation(projects.data.skip)
    implementation(projects.data.download)
    implementation(projects.data.tracker)
    implementation(projects.core.database)
    implementation(projects.core.network)
    implementation(libs.okhttp)
    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.hilt.navigation.compose)
}
