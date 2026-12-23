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

# Uncomment this to preserve the line number information for
# debugging stack traces.
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# Google ML Kit Text Recognition (bundled offline model)
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}
-keepclasseswithmembernames class * {
    native <methods>;
}

# Tesseract4Android & Leptonica (JNI wrappers)
-keep class com.googlecode.tesseract.android.** { *; }
-keepclassmembers class com.googlecode.tesseract.android.** {
    native <methods>;
    *;
}
-keep class com.googlecode.leptonica.android.** { *; }
-keepclassmembers class com.googlecode.leptonica.android.** {
    native <methods>;
    *;
}
-dontwarn com.googlecode.tesseract.android.**
-dontwarn com.googlecode.leptonica.android.**
