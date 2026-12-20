# The torrent engine calls into Java from native code, so its classes keep their names.
-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**
# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.bspblueprint.swiftget.** {
    *** Companion;
}
-keepclasseswithmembers class com.bspblueprint.swiftget.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
