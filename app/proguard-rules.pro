-keepattributes Signature,InnerClasses,EnclosingMethod

# Keep only SMB config/transport classes that jcifs-ng loads dynamically
-keep class jcifs.smb.Handler { *; }
-keep class jcifs.config.** { *; }
-keep class jcifs.context.** { *; }
-keep class jcifs.smb.NtlmPasswordAuthenticator { *; }
-keep class jcifs.smb.SmbFile { *; }
-keep class jcifs.smb.SmbRandomAccessFile { *; }
-keep class org.bouncycastle.jcajce.provider.digest.MD4** { *; }
-keep class org.bouncycastle.crypto.digests.MD4Digest { *; }
-dontwarn jcifs.**
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn javax.naming.**
-dontwarn java.lang.management.**
-dontwarn androidx.media3.**
