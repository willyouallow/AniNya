# Keep Direct Extension Browser API for cross-module invocation from :feature:extensions
-keep class com.aninya.provider.aniyomi.BrowseMode { *; }
-keep class com.aninya.provider.aniyomi.BrowseAnimeItem { *; }
-keep class com.aninya.provider.aniyomi.BrowsePage { *; }
-keepclassmembers class com.aninya.provider.aniyomi.AniyomiExtensionManager {
    public java.lang.Object browseSource(...);
}
