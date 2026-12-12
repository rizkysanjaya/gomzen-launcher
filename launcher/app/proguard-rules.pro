# Header Doc:
# - Purpose: R8/ProGuard keep rules for release builds protecting launcher Android entry points, system services, Koin DI, and AndroidX components.
# - Used by: app/build.gradle.kts (release buildType proguardFiles).
# - Dependencies: LauncherApp, ui.HomeActivity, gesture.LauncherAccessibilityService, media.MediaNotificationListener, Koin, AndroidX.
# - Public entries: Release shrinker keep directives.
# - Side effects: Preserves manifest-declared components and reflective DI/View constructors under R8 minification.

# Launcher entry points and system-bound services
-keep class com.gomzen.launcher.LauncherApp { *; }
-keep class com.gomzen.launcher.ui.HomeActivity { *; }
-keep class com.gomzen.launcher.gesture.LauncherAccessibilityService { *; }
-keep class com.gomzen.launcher.media.MediaNotificationListener { *; }

# Keep custom View constructors inflated from XML
-keepclasseswithmembers class com.gomzen.launcher.ui.** {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# Koin DI
-keep class org.koin.** { *; }
-dontwarn org.koin.**

# AndroidX components
-keep class androidx.appcompat.** { *; }
-keep class androidx.recyclerview.** { *; }
-keep class androidx.lifecycle.** { *; }
