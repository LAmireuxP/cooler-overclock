# Keep the JNI bridge class + native methods reachable in release builds.
-keep class com.cooler.overclock.core.B9xNativeCore { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# miuix-blur / miuix-material ship no consumer ProGuard rules. Their backdrop
# pipeline binds AGSL shaders by name (RuntimeShader) and is reached through
# Compose internals, so keep both packages intact under R8.
-keep class top.yukonga.miuix.kmp.blur.** { *; }
-keep class top.yukonga.miuix.kmp.material.** { *; }
