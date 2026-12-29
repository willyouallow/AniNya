import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

internal val Project.libs: VersionCatalog
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun Project.configureKotlinAndroid(commonExtension: CommonExtension) {
    val sdkMajor = libs.findVersion("compileSdk").get().toString().toInt()
    val sdkMinor = libs.findVersion("compileSdkMinor").get().toString().toInt()
    val project = this
    commonExtension.apply {
        compileSdk {
            version = release(sdkMajor) {
                minorApiLevel = sdkMinor
            }
        }
        if (project.file("src/test").isDirectory) {
            val fixture = project.rootProject.file("testing/messages")
            sourceSets.getByName("test").apply {
                kotlin.directories.add(fixture.resolve("kotlin").absolutePath)
                resources.directories.add(fixture.resolve("resources").absolutePath)
            }
            val strings = project.rootProject.file("core/common/src/main/res/values")
            project.tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
                inputs.dir(strings)
                systemProperty("aninya.strings", strings.absolutePath)
            }
        }
        defaultConfig.minSdk = libs.findVersion("minSdk").get().toString().toInt()
        compileOptions.apply {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }
    }
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            freeCompilerArgs.addAll(
                "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi",
                "-opt-in=kotlinx.coroutines.FlowPreview",
            )
        }
    }
}
