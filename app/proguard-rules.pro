# Keep app entry points, services, and workers intact under R8
-keep class com.example.MiqassApp { *; }
-keep class com.example.MainActivity { *; }
-keep class com.example.ui.share.ShareOverlayActivity { *; }
-keep class com.example.service.DownloadForegroundService { *; }
-keep class com.example.worker.EngineUpdateWorker { *; }

# Keep youtubedl-android, ffmpeg, aria2c, and mapper models
-keep class com.yausername.youtubedl_android.** { *; }
-keep class com.yausername.ffmpeg.** { *; }
-keep class com.yausername.aria2c.** { *; }
-keep class io.github.junkfood02.** { *; }
-keepclassmembers class com.yausername.youtubedl_android.mapper.** {
    <fields>;
    <methods>;
}
-keep class com.yausername.youtubedl_android.mapper.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
-dontwarn com.yausername.**

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses, SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.**$$serializer { *; }
-keepclassmembers class com.example.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Room entities & DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep class com.example.data.local.** { *; }
-dontwarn androidx.room.paging.**

# Keep DataStore, Coil, and ProfileInstaller runtime hooks
-keep class androidx.datastore.** { *; }
-keep class androidx.profileinstaller.** { *; }
-dontwarn coil.**
-dontwarn okio.**
