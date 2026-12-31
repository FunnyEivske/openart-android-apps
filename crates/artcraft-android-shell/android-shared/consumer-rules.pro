# Keep JNI entry points for StylusBridge intact under R8/ProGuard.
-keep class com.openart.shell.StylusBridge { *; }
-keep class com.openart.shell.OpenArtActivity { *; }
