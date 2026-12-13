plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.hilt)
}

android {
    namespace = "com.aninya.core.datastore"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(libs.androidx.datastore.preferences)
}
