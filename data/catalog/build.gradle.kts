plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.hilt)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.aninya.data.catalog"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(projects.core.datastore)
    implementation(projects.core.database)
    implementation(projects.core.network)
    api(projects.provider.api)
    implementation(projects.provider.aniliberty)
    implementation(libs.androidx.room.ktx)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit4)
}
