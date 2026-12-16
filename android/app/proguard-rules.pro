# RustyZip ProGuard / R8 Rules

# Keep JNI native bridge methods and callback interface invoked from Rust (librpr_core.so)
-keep class com.rustyzip.app.core.NativeEngine {
    *;
}
-keep interface com.rustyzip.app.core.ProgressCallback {
    *;
}
-keep class * implements com.rustyzip.app.core.ProgressCallback {
    *;
}

# Keep org.json classes used for JNI JSON serialization and GitHub Releases API parsing
-keep class org.json.** { *; }

# Keep Kotlin metadata & coroutines
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations
-dontwarn kotlinx.coroutines.**
