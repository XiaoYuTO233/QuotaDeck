# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class io.github.xiaoyuto233.quotadeck.**$$serializer { *; }
-keepclassmembers class io.github.xiaoyuto233.quotadeck.** {
    *** Companion;
}
-keepclasseswithmembers class io.github.xiaoyuto233.quotadeck.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# Jetpack Glance ActionCallback reflection constructors & widget classes
-keep class * implements androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}
-keep class io.github.xiaoyuto233.quotadeck.widget.** { *; }

# WebView @JavascriptInterface bridges
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# QuickJS-kt JNI
-keep class com.dokar.quickjs.** { *; }
