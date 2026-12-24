# ProGuard / R8 rules for FinSpark release builds

# Preserve line numbers for readable crash diagnostics
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# kotlinx.serialization (generated serializers and companion objects)
-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.finspark.app.**$$serializer { *; }
-keepclassmembers class com.finspark.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.finspark.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.finspark.app.** { *; }

# Room entities, DAOs, and Database
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class com.finspark.app.data.local.db.** { *; }

# Google Tink (Android Keystore + AEAD crypto)
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# OkHttp / Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Android Manifest components
-keep public class com.finspark.app.MainActivity { *; }
-keep public class com.finspark.app.FinSparkApp { *; }
-keep public class com.finspark.app.capture.PaymentNotificationListener { *; }
-keep public class com.finspark.app.capture.AutoCaptureActionReceiver { *; }
-keep public class com.finspark.app.capture.AutoCaptureKeepAliveService { *; }
-keep public class com.finspark.app.capture.AutoCaptureBootReceiver { *; }
-keep public class com.finspark.app.quickentry.QuickRecordOverlayActivity { *; }
-keep public class com.finspark.app.quickentry.QuickRecordTileService { *; }
-keep public class com.finspark.app.quickentry.QuickScreenshotTileService { *; }
-keep public class com.finspark.app.quickentry.QuickEntryActionReceiver { *; }
-keep public class com.finspark.app.quickentry.EveningReminderReceiver { *; }
-keep public class com.finspark.app.quickentry.QuickScreenshotAccessibilityService { *; }
