# iyou_mobile_kotlin Release ProGuard/R8 keep rules (SEC-003 UniFFI boundary).
#
# The Rust crypto core is reached through generated JNA bindings in
# `uniffi.did_rust_uniffi`. R8 must never rename, strip, or inline across
# this boundary: JNA resolves native symbols by exact Java method names and
# `System.loadLibrary` entry points at runtime.

# UniFFI generated bindings: preserve every class, method, and field name.
-keep class uniffi.did_rust_uniffi.** { *; }
-keep class uniffi.did_rust_uniffi.NativeLib$Companion { *; }
-dontwarn uniffi.did_rust_uniffi.**

# JNA runtime: reflective native dispatch requires full preservation.
-keep class com.sun.jna.** { *; }
-keep interface com.sun.jna.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-dontwarn com.sun.jna.**
-dontwarn java.awt.**

# java.net.http (HttpClient/WebSocket) is an API 34+ platform API while
# minSdk is 26; the relay transport references it directly. Suppress R8
# missing-class errors for these platform types only (runtime availability
# on API < 34 is a pre-existing transport constraint, unchanged by minify).
-dontwarn java.net.http.**

# Kotlin serialization: keep generated serializers for core DTOs/models so
# manifest + preferences + contacts JSON survives minification intact.
-keepattributes Signature, InnerClasses, EnclosingMethod
-keep,includedescriptorclasses class me.iyou.mobile.core.**$$serializer { *; }
-keepclassmembers class me.iyou.mobile.core.** {
    *** Companion;
}
-if @kotlinx.serialization.Serializable class ** {
    *** INSTANCE_FIELD;
}
-keepclassmembers class <1> {
    public static final <1> INSTANCE;
}
-keepclasseswithmembernames class * {
    @kotlinx.serialization.Serializable <fields>;
}
-dontwarn kotlinx.serialization.**