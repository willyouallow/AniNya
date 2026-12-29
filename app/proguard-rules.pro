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
