# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.abhivanya.bossguide.**$$serializer { *; }
-keepclassmembers class com.abhivanya.bossguide.** { *** Companion; }
-keepclasseswithmembers class com.abhivanya.bossguide.** { kotlinx.serialization.KSerializer serializer(...); }

# OkHttp optional platform classes
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
