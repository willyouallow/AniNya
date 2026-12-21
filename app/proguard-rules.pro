# ==============================================================================
# AniNya R8 / ProGuard Rules (Release Minification Safe)
# ==============================================================================
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, Exceptions, RuntimeVisibleAnnotations
# Изолируем обфусцированные классы хоста от корневого пакета `""`, чтобы не конфликтовать с внешними APK-расширениями Aniyomi
-repackageclasses 'com.aninya.obf'

# ------------------------------------------------------------------------------
# 1. Native JNI Player (libmpv)
# ------------------------------------------------------------------------------
-keep class is.xyz.mpv.** { *; }
-keep class dev.jdtech.mpv.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# ------------------------------------------------------------------------------
# 2. Aniyomi Extension Host-Shim (dynamically loaded APK extensions via ChildFirstPathClassLoader)
#    External Aniyomi APKs compile with `compileOnly` against Kotlin stdlib, Coroutines,
#    Serialization, OkHttp, Okio, Jsoup, RxJava1, Injekt, Tachiyomi API and AndroidX Preference.
#    All of these host-provided APIs MUST remain un-obfuscated and un-shrunk in release builds!
# ------------------------------------------------------------------------------
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class kotlinx.serialization.** { *; }
-keep class eu.kanade.tachiyomi.** { *; }
-keep class uy.kohesive.injekt.** { *; }
-keep class * extends uy.kohesive.injekt.api.FullTypeReference { *; }
-keep class * implements uy.kohesive.injekt.api.TypeReference { *; }
-keep class org.jsoup.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class rx.** { *; }

# Keep AndroidX Preference & core helper APIs used by ConfigurableAnimeSource extensions
-keep class androidx.preference.** { *; }
-keep class androidx.core.text.** { *; }
-keep class androidx.core.net.** { *; }

# ------------------------------------------------------------------------------
# 3. Kotlinx Serialization (DTOs, Navigation Routes, DataStore models, Enums, Backups)
# ------------------------------------------------------------------------------
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keep @kotlinx.serialization.Serializable class com.aninya.** { *; }
-keep,includedescriptorclasses class com.aninya.**$$serializer { *; }
-keepclassmembers class com.aninya.** {
    *** Companion;
}
-keepclasseswithmembers class com.aninya.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ------------------------------------------------------------------------------
# 4. WorkManager & Hilt Workers
# ------------------------------------------------------------------------------
-keep class * extends androidx.work.Worker
-keep class * extends androidx.work.CoroutineWorker
-keep class * extends androidx.work.ListenableWorker
-keep class * extends androidx.work.InputMerger
-keep class com.aninya.data.download.** { *; }
-keep class com.aninya.data.tracker.AutoBackupWorker { *; }

# ------------------------------------------------------------------------------
# 5. Optional third-party warning suppressions (OkHttp / Conscrypt / Jsoup / Rx)
# ------------------------------------------------------------------------------
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.internal.platform.**
-dontwarn rx.**
-dontwarn com.arthenica.smartexception.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn java.lang.instrument.**
-dontwarn sun.misc.**
-dontwarn kotlinx.coroutines.debug.**
-dontwarn kotlin.reflect.jvm.internal.**
