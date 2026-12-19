# kotlinx.serialization: keep the generated serializers of the app's @Serializable classes (stored data, device
# replies and navigation routes).
-keepclassmembers @kotlinx.serialization.Serializable class com.goldatlas.smartswitch.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.goldatlas.smartswitch.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class com.goldatlas.smartswitch.**
-keepclassmembers class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile
