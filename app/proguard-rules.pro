# Keep JNI wrapper for LAME MP3 encoder
-keep class com.naman14.androidlame.** { *; }
-keepclassmembers class com.naman14.androidlame.** {
    native <methods>;
}
