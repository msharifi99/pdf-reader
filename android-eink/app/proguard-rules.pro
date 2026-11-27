# MuPDF JNI looks up fields/methods by name from native code.
-keep class com.artifex.mupdf.fitz.** { *; }
-dontwarn com.artifex.mupdf.fitz.**

# Release logs: only warnings and errors survive.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
# eink/Epd finds the vendor View.requestEpdMode / View$EINK_MODE by name at runtime (framework classes, never renamed).
-dontwarn android.view.View$EINK_MODE
