plugins {
    alias(libs.plugins.aninya.android.library)
}

android {
    namespace = "com.aninya.provider.api"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)

    testImplementation(libs.junit4)
}
