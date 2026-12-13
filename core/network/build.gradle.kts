plugins {
    alias(libs.plugins.aninya.android.library)
    alias(libs.plugins.aninya.android.hilt)
}

android {
    namespace = "com.aninya.core.network"
}

dependencies {
    api(projects.core.common)
    api(projects.core.model)
    implementation(projects.core.datastore)

    api(libs.okhttp)
    implementation(libs.okhttp.dnsoverhttps)
    implementation(libs.okhttp.logging)
    api(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
}
