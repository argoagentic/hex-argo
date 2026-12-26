# libhexspeech and libhexenglish resolve these classes and methods by their JNI names.
-keep class com.argoagentic.hex.speech.Whisper {
    native <methods>;
}
-keep class com.argoagentic.hex.speech.Parakeet {
    native <methods>;
}
# libonnxruntime4j_jni resolves OrtSession, OnnxTensor and OnnxValue classes and members by name from JNI.
-keep class ai.onnxruntime.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Drop diagnostic calls from managed release code, including dependencies.
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int) return false;
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
}
