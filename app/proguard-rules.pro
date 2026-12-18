# Myint R8 / ProGuard optimization & keep rules
# Author: Rıdvan Bişi

-keepattributes Signature,InnerClasses,EnclosingMethod
-keepattributes *Annotation*

# Native Xray Go/JNI bridge (libgojni / libv2ray.aar)
-keep class libv2ray.** { *; }
-keep class go.** { *; }

# MMKV JNI bindings
-keep class com.tencent.mmkv.** { *; }

# Gson DTO & Cloud Backup serialization models
-keep class com.myintplus.dto.** { *; }
-keep class com.myintplus.handler.CloudBackupPayload { *; }
-keep class com.myintplus.handler.CloudSettingsSnapshot { *; }
-keep class com.myintplus.handler.WebDavConfig { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# SecurityVault runtime integrity entry points
-keep class com.myintplus.security.SecurityVault { *; }

# Keep WorkManager and service entry points instantiated reflectively
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class com.myintplus.service.** { *; }

# Keep Kotlin Serialization / Parcelable / Gson field metadata
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
-keepattributes *Annotation*,Signature,Exceptions

# Strip verbose and debug Android logs from release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# OkHttp / Okio / Retrofit optional platform annotations
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.lang.instrument.**
-dontwarn org.codehaus.mojo.animal_sniffer.**