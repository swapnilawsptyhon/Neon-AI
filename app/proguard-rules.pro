# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Preserve line numbers for crash diagnostics while obfuscating source file names.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Keep org.json classes used by backend/AI parsers.
-keep class org.json.** { *; }

# Keep Firebase AI Logic / App Check reflective models and tasks.
-keep class com.google.firebase.** { *; }
-dontwarn com.google.firebase.**

# Keep Coil image loader internals referenced reflectively.
-keep class coil.** { *; }
-dontwarn coil.**

# Keep Kotlin coroutines metadata & dispatchers.
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# Keep Neon-AI data models used with manual JSON serialization.
-keep class com.example.model.** { *; }
-keep class com.example.travel.** { *; }
-keep class com.example.commerce.** { *; }
-keep class com.example.football.** { *; }
-keep class com.example.quota.** { *; }

