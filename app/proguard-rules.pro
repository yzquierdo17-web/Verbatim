# kotlinx.serialization: keep generated serializers for the library/settings models
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.verbatim.recorder.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.verbatim.recorder.**$$serializer { *; }
