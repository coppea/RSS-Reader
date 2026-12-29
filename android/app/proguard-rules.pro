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

# AGP 9 + R8 full mode: `-keep class X` no longer implicitly preserves `<init>()`.
# WorkManager (2.10.x) initializes via androidx.startup + Room reflection before MainActivity.onCreate.
-keep class * implements androidx.startup.Initializer {
    public <init>();
}
-keep class androidx.work.WorkManagerInitializer {
    public <init>();
}
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.InputMerger {
    public <init>();
}
-keep class cn.coppea.rssreader.feature.rss.BackgroundSyncWorker { *; }
-keep class androidx.work.impl.background.systemjob.SystemJobService { *; }
-keep class androidx.work.impl.background.systemalarm.** { *; }
-keep class androidx.work.impl.diagnostics.DiagnosticsReceiver { *; }
-keep class androidx.work.impl.utils.ForceStopRunnable$BroadcastReceiver { *; }

# Coil & Mochi Compose
-dontwarn coil.**
-dontwarn ui.feice.mochi.**
