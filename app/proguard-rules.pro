# Disable obfuscation (we use Proguard exclusively for optimization)
-dontobfuscate

# Keep `Companion` object fields of serializable classes.
# This avoids serializer lookup through `getDeclaredClasses` as done for named companion objects.
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}

# Keep `serializer()` on companion objects (both default and named) of serializable classes.
-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}
-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep `INSTANCE.serializer()` of serializable objects.
-if @kotlinx.serialization.Serializable class ** {
    public static ** INSTANCE;
}
-keepclassmembers class <1> {
    public static <1> INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

# @Serializable and @Polymorphic are used at runtime for polymorphic serialization.
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,AnnotationDefault

# Keep custom kotlinx.serialization KSerializer implementations (e.g. FlorisLocale, FlorisRef, KeyType).
-keep class * implements kotlinx.serialization.KSerializer {
    public <init>(...);
    public static ** INSTANCE;
}

# Keep Akshar shared KMP Nepali linguistics engine classes & data models intact in release builds.
-keep class org.akshar.linguistics.** { *; }

# Keep polymorphic text composers (including DevanagariUnicodeComposer) instantiated via ExtensionJsonConfig.
-keep class dev.patrickgold.florisboard.ime.text.composing.** { *; }

# Keep Navigation Compose @Serializable route destinations and runtime @Deeplink annotation.
-keep @interface dev.patrickgold.florisboard.app.Deeplink { *; }
-keep class dev.patrickgold.florisboard.app.Routes$** { *; }

# Keep Rust JNI bridge methods intact.
-keep class org.florisboard.libnative.** { *; }

# ONNX Runtime (neural transliteration in every edition, voice typing in Offline Complete and Full)
# looks up its Java classes and members from native code.
-keep class ai.onnxruntime.** { *; }
