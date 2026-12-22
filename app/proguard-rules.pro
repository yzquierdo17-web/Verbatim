# kotlinx.serialization: keep generated serializers for the library/settings models
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.verbatim.recorder.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.verbatim.recorder.**$$serializer { *; }

# Native FFmpeg bridge: JNI looks these up by name
-keep class com.verbatim.recorder.audio.decode.FfmpegDecoder { native <methods>; }
-keep interface com.verbatim.recorder.audio.decode.DecodeProgress { void onProgress(float); }
-keep class * implements com.verbatim.recorder.audio.decode.DecodeProgress { void onProgress(float); }
