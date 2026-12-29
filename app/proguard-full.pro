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
