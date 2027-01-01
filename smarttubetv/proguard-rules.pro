# R8 shrinking rules for SmartTube low-RAM release builds
-dontobfuscate

-keepattributes SourceFile,LineNumberTable
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes InnerClasses,EnclosingMethod

# WebView @JavascriptInterface callbacks (PoToken / BotGuard)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Gson & JsonPath reflection models + custom type adapters
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keep public class * implements java.lang.reflect.Type
-keep class com.liskovsoft.youtubeapi.** { *; }
-keep class com.liskovsoft.googlecommon.** { *; }
-keep class com.liskovsoft.mediaserviceinterfaces.** { *; }
-keep class com.liskovsoft.smartyoutubetv2.common.app.models.** { *; }
-keep class com.liskovsoft.smartyoutubetv2.common.prefs.** { *; }

# Retrofit service interfaces
-keepattributes RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# J2V8 JNI bridge
-keep class com.eclipsesource.v8.** { *; }

# Protobuf lite messages (SABR)
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }

# Conscrypt & Cronet JNI
-keep class org.conscrypt.** { *; }
-keep class org.chromium.** { *; }

# Glide AppGlideModule & WebP integration
-keep public class * implements com.bumptech.glide.module.GlideModule
-keep class * extends com.bumptech.glide.module.AppGlideModule { <init>(...); }
-keep public enum com.bumptech.glide.load.ImageHeaderParser$** { **[] $VALUES; public *; }

# Custom Views & Leanback widgets inflated from XML
-keep class com.liskovsoft.smartyoutubetv2.tv.ui.** { <init>(android.content.Context, ...); }
-keep class androidx.leanback.** { <init>(android.content.Context, ...); }

# ExoPlayer reflection: keep only dynamically instantiated extension renderers & core consumer rules
# (exoplayer-library-core/proguard-rules.txt is auto-merged) so R8 can tree-shake unused extractors.
-keep class com.google.android.exoplayer2.ext.** { <init>(...); }
-keep class com.google.android.exoplayer2.source.sabr.** { *; }
-keep class com.google.android.exoplayer2.trackselection.** { *; }

# Keep 64-byte L1 cache-line padding fields in QuartzEngine lock-free SPSC rings from R8 pruning.
-keepclassmembers class com.google.android.exoplayer2.mediacodec.C2AsyncAudioCallback {
    protected long p0; protected long p1; protected long p2; protected long p3;
    protected long p4; protected long p5; protected long p6; protected long p7;
    protected long q0; protected long q1; protected long q2; protected long q3;
    protected long q4; protected long q5; protected long q6; protected long q7;
    protected long r0; protected long r1; protected long r2; protected long r3;
    protected long r4; protected long r5; protected long r6; protected long r7;
}
-keepclassmembers class com.google.android.exoplayer2.source.SampleMetadataQueue {
    protected long p0; protected long p1; protected long p2; protected long p3;
    protected long p4; protected long p5; protected long p6; protected long p7;
    protected long q0; protected long q1; protected long q2; protected long q3;
    protected long q4; protected long q5; protected long q6; protected long q7;
}

# Strip hot-loop void Assertions.checkState / checkArgument checks from release DEX.
-assumenosideeffects class com.google.android.exoplayer2.util.Assertions {
    public static void checkArgument(boolean);
    public static void checkArgument(boolean, java.lang.Object);
    public static void checkState(boolean);
    public static void checkState(boolean, java.lang.Object);
}

# Suppress benign third-party warnings during R8
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn com.jayway.jsonpath.**
-dontwarn retrofit2.**
-dontwarn org.slf4j.**
-dontwarn javax.annotation.**
-dontwarn sun.misc.Unsafe
-dontwarn java.lang.invoke.**
-dontwarn org.conscrypt.**
-dontwarn org.chromium.**
-dontwarn org.xbill.DNS.**
-dontwarn com.google.errorprone.**
-dontwarn com.google.j2objc.**
-dontwarn org.checkerframework.**
-dontwarn com.eclipsesource.v8.**
-dontwarn net.minidev.**
-dontwarn org.apache.commons.**
-dontwarn com.stfalcon.chatkit.**
-dontwarn io.reactivex.**
-dontwarn okio.**
-dontwarn okhttp3.**
-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**
-dontwarn com.squareup.**
-dontwarn com.facebook.**
-dontwarn android.hardware.**
-dontwarn android.media.**
-dontwarn android.view.**
-dontwarn android.webkit.**
-dontwarn androidx.**
