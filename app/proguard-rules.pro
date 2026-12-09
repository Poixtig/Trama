# Keep JNI native bridge entrypoints
-keep class com.poixtig.trama.data.nativebridge.JniNativeGateway {
    native <methods>;
}

# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.poixtig.trama.domain.model.**$$serializer { *; }
-keepclassmembers class com.poixtig.trama.domain.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.poixtig.trama.domain.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
