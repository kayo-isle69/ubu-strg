-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ubuntufiles.app.data.**$$serializer { *; }
-keepclassmembers class com.ubuntufiles.app.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.ubuntufiles.app.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
