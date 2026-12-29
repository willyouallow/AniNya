plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.hilt)
}

android {
    namespace = "com.aninya.core.datastore"
    defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(libs.androidx.datastore.preferences)
    androidTestImplementation(libs.junit4)
    androidTestImplementation(libs.androidx.test.runner)
}
