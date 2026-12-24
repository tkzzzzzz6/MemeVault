# Keep Pinyin4j dictionary loader and classes intact under R8
-keep class net.sourceforge.pinyin4j.** { *; }
-dontwarn net.sourceforge.pinyin4j.**

# Keep ML Kit & Google Play Services ComponentRegistrar constructors intact under R8
-keep class com.google.mlkit.**.*Registrar {
  public <init>();
}
-keep class com.google.firebase.components.ComponentRegistrar
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar {
  public <init>();
}
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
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
