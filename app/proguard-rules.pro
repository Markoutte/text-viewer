# Preserve JavaScript bridge methods used by the WebView previews.
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.markoutte.textviewer.BuildConfig { *; }
-keep class ai.onnxruntime.** { *; }
