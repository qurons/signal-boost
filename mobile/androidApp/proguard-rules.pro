# SignalBoost AI — Android Release R8 / ProGuard Rules (EPIC-08)
# Preserves kotlinx.serialization serializers, canonical contracts, and crash-safe stack traces.

-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile

# kotlinx.serialization generated companions & serializers
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class ai.signalboost.**$$serializer { *; }
-keepclassmembers class ai.signalboost.** {
    *** Companion;
}
-keepclasseswithmembers class ai.signalboost.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Preserve enums used in serialized contracts and deterministic rule outputs
-keepclassmembers enum ai.signalboost.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Strip verbose debug/verbose Android logs in release builds (NFR-SEC / privacy hygiene)
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
