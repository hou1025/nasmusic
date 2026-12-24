# ===== release + R8 混淆规则 =====
# 飞牛网关签名常量以字节码混淆形式存放，开启混淆时需保留相关类。
-keep class com.nasmusic.player.data.FnosApi { *; }
-keep class com.nasmusic.player.data.OnlineMusicApi { *; }
-dontwarn okhttp3.**

# Chaquopy / 内嵌 Python 桥接：R8 最容易裁掉这些类，导致 Python 服务起不来。
-keep class com.chaquo.** { *; }
-keep class com.nasmusic.player.core.EmbeddedMusicDlService { *; }
# Python.start(AndroidPlatform) 与 getModule/callAttr 走反射，保留 AndroidPlatform 及调用点。
-keep class com.chaquo.python.android.** { *; }
-keepnames class * implements com.chaquo.python.Python$Convertible
-dontwarn com.chaquo.**

# Room / kotlinx.serialization 需保留注解与元数据（有各自 consumer 规则，这里补属性）。
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
# 数据模型（Serializable/Room Entity）按名称保留，避免 Gson/序列化按类名反射失败。
-keepnames class com.nasmusic.player.core.Song
-keepnames class com.nasmusic.player.core.SettingsState
-keepnames class com.nasmusic.player.data.ServiceTrack
-dontwarn androidx.compose.**
# Android 平台不存在的可选依赖（mbassy EL 表达式 / smbj SPNEGO / slf4j 绑定），仅告警不阻断。
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn org.slf4j.impl.**

# R8 过度裁剪 AndroidX CompositionLocal 导致运行时崩溃（LocalLifecycleOwner not present）。
# 保留 lifecycle 与 compose runtime 的 CompositionLocal/ViewModel 桥接类。
# 保底：全量保留 Compose / lifecycle 及其 ViewTreeOwner 桥接（R8 裁剪 LocalLifecycleOwner 会崩）。
-keep class androidx.lifecycle.** { *; }
-keepclassmembers class androidx.lifecycle.** { *; }
-keep class androidx.compose.** { *; }
-keepclassmembers class androidx.compose.** { *; }
-keep class androidx.activity.** { *; }
-keep class androidx.navigation.** { *; }
-keep class androidx.savedstate.** { *; }
-keepnames class androidx.lifecycle.**
-dontwarn androidx.lifecycle.**
