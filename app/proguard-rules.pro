# ONNX Runtime's native library finds these classes by name.
-keep class ai.onnxruntime.** { *; }

# Debug and verbose log lines leave release builds, with the work of making
# them. Only they may carry the user's text (ReleaseLogHygieneTest).
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
}

# Readability4J logs through slf4j, and nothing here listens.
-dontwarn org.slf4j.impl.StaticLoggerBinder
