# Keep Pinyin4j dictionary loader and classes intact under R8
-keep class net.sourceforge.pinyin4j.** { *; }
-dontwarn net.sourceforge.pinyin4j.**

# Keep ML Kit Bundled Chinese OCR, VisionKit JNI/Proto, Dynamite & ComponentRegistrars intact under R8 Full Mode
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.libraries.vision.visionkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_common.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_text_bundled_common.** { *; }
-keep class com.google.android.gms.dynamite.** { *; }
-keep class com.google.firebase.components.ComponentRegistrar { *; }
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar {
  public <init>();
}
-keepclasseswithmembernames class * {
  native <methods>;
}
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn com.google.android.libraries.vision.**
-dontwarn java.lang.invoke.StringConcatFactory

# Keep Okio / Coil optional JVM references
-dontwarn okio.**
-dontwarn coil3.**

# Keep Shizuku Binder IPC, ShizukuProvider, and Shizuku.newProcess intact under R8
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# Keep ONNX Runtime Android JNI classes intact under R8
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Keep WorkManager, Room WorkDatabase(_Impl), Workers, InputMergers & App Startup intact under R8 Full Mode
-keep class * extends androidx.room.RoomDatabase {
  public <init>();
}
-keep class androidx.work.impl.WorkDatabase { *; }
-keep class androidx.work.impl.WorkDatabase_Impl { *; }
-keep class * extends androidx.work.ListenableWorker {
  public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.work.InputMerger {
  public <init>();
}
-keep class * implements androidx.startup.Initializer {
  public <init>();
}
-keep class androidx.work.WorkManagerInitializer { *; }
-dontwarn androidx.work.**
