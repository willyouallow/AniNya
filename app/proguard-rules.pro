# ==============================================================================
# AniNya R8 / ProGuard Rules (Release Minification Safe)
# ==============================================================================
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, Exceptions, RuntimeVisibleAnnotations

# ------------------------------------------------------------------------------
# 1. Native JNI Players & Remuxer (libmpv + ffmpeg-kit)
# ------------------------------------------------------------------------------
-keep class is.xyz.mpv.** { *; }
-keep class dev.jdtech.mpv.** { *; }
-keep class com.arthenica.ffmpegkit.** { *; }
-keep class com.arthenica.smartexception.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# ------------------------------------------------------------------------------
# 2. Aniyomi Extension Host-Shim (dynamically loaded APK extensions via PathClassLoader)
#    All classes/methods visible to external extension APKs MUST remain un-obfuscated!
# ------------------------------------------------------------------------------
-keep class eu.kanade.tachiyomi.** { *; }
-keep class uy.kohesive.injekt.** { *; }
-keep class org.jsoup.** { *; }
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
-keep class kotlinx.serialization.json.** { *; }
-keep class kotlinx.serialization.protobuf.** { *; }
-keep class rx.** { *; }

# Keep AndroidX Preference APIs used by ConfigurableAnimeSource extensions
-keep class androidx.preference.** { *; }

# ------------------------------------------------------------------------------
# 3. Kotlinx Serialization (DTOs, Navigation Routes, DataStore models, Backups)
# ------------------------------------------------------------------------------
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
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

# ------------------------------------------------------------------------------
# 5. Optional third-party warning suppressions (OkHttp / Conscrypt / Jsoup / Rx)
# ------------------------------------------------------------------------------
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn okhttp3.internal.platform.**
-dontwarn rx.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
