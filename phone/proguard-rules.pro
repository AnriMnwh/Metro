# Reflection targets StatusBarManager framework methods only.

# Room / WorkManager (pulled in transitively by litert -> play:ai-delivery -> work-runtime 2.9.1 + room 2.5.0).
# Room 2.5.0 consumer rules omit the zero-arg constructor keep required under AGP 9 / R8 full mode,
# which otherwise breaks WorkManagerInitializer -> WorkDatabase_Impl reflection on cold start.
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl {
    <init>();
}
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# LiteRT-LM & LiteRT (Google AI Edge) native JNI FindClass targets
-keep class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.ai.edge.litert.** { *; }

# ML Kit GenAI Prompt API (Tier 1 Gemini Nano via AICore) & ML Kit reflection-loaded registrars
-keep class com.google.mlkit.genai.** { *; }
-keep class com.google.mlkit.common.** { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
}
