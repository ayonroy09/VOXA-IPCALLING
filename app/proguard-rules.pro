# Keep UpdateChecker and its data classes for Gson
-keep class com.voxa.sip.util.UpdateChecker** { *; }
-keep class com.voxa.sip.util.UpdateChecker$GitHubRelease { *; }

# Keep PJSIP JNI bridge
-keep class org.pjsip.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep SIP service, Telecom integration, models, and repositories
-keep class com.voxa.sip.service.** { *; }
-keep class com.voxa.sip.data.model.** { *; }
-keep class com.voxa.sip.data.repository.** { *; }
-keep class com.voxa.sip.ui.** { *; }

# Room
-keep class androidx.room.** { *; }
-dontwarn androidx.room.**
-keep class * extends androidx.room.RoomDatabase
-keep class * implements androidx.room.RoomOpenHelper$Delegate

# Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepnames class kotlinx.coroutines.android.AndroidExceptionPreHandler {}
-keepnames class kotlinx.coroutines.android.AndroidDispatcherFactory {}
-keepclassmembernames class kotlinx.** {
    volatile <fields>;
}

# Gson
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn sun.misc.**
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer

# Compose
-dontwarn androidx.compose.**
-keep class androidx.compose.material.ripple.** { *; }
-keep class androidx.compose.material3.ripple.** { *; }
-keep interface androidx.compose.foundation.IndicationNodeFactory { *; }
