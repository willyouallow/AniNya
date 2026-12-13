plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.hilt)
    alias(libs.plugins.aninya.android.room)
}

android {
    namespace = "com.aninya.core.database"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
}
