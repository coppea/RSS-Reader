# Full R8 shrinking, optimization, obfuscation, and resource shrinking are enabled for Release APKs.

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod, SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class cn.coppea.rssreader.**$$serializer { *; }
-keepclassmembers class cn.coppea.rssreader.** {
    *** Companion;
}
-keepclasseswithmembers class cn.coppea.rssreader.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class cn.coppea.rssreader.** { *; }

# Navigation sealed routes (kotlinx.serialization + Mochi typed nav)
-keep class cn.coppea.rssreader.core.navigation.AppRoute** { *; }

# WebView JS Bridge
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# WorkManager Worker
-keep class cn.coppea.rssreader.feature.rss.BackgroundSyncWorker { *; }

# Coil & Mochi Compose
-dontwarn coil.**
-dontwarn ui.feice.mochi.**
