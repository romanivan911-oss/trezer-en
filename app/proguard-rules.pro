# 1. Keep BouncyCastle (Argon2id uses reflective loading of algorithms/providers)
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# 2. Keep Activity / Service entry points (including isolated :llm process)
-keep class app.aegis.vault.MainActivity { *; }
-keep class app.aegis.vault.llm.GemmaService { *; }

# 3. Keep Compose runtime / Saver / Parcelable entry points
-keepclassmembers class * implements androidx.compose.runtime.saveable.Saver {
    *;
}
-keepclassmembers class * {
    @androidx.compose.runtime.Composable <methods>;
}
-dontwarn androidx.compose.**

-keep class com.google.ai.edge.litertlm.** { *; }
-keepclassmembers class com.google.ai.edge.litertlm.** { *; }
-keep class com.google.gson.** { *; }
-dontwarn com.google.ai.edge.litertlm.**
