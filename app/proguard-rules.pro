# T-Post R8 / ProGuard keep rules (used when -PminifyRelease=true)

# Nostr core, Room entities/DAOs, Social Bridges & Scheduled Notes
-keep class social.tbone.nostr.** { *; }
-keep class social.tbone.db.** { *; }
-keep class social.tbone.bridge.** { *; }
-keep class social.tbone.schedule.** { *; }

# BouncyCastle cryptographic provider (secp256k1 / Schnorr / AES-GCM / ChaCha20)
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class social.tbone.**$$serializer { *; }
-keepclassmembers class social.tbone.** {
    *** Companion;
}
-keepclasseswithmembers class social.tbone.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room Database & generated implementations
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao class *
-dontwarn androidx.room.paging.**

# OkHttp / Okio optional platform backends
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**

# Media3 / ExoPlayer & Coil
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-dontwarn coil.**

# Coroutines & Kotlin reflection metadata
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
