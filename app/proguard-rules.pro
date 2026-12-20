# Methods called from injected JavaScript must keep their names.
-keepclassmembers class com.mytv.tv.JsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
