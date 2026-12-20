# 仅对 .r0 的 R8 测试 APK 生效。离线文字识别 SDK 依赖编译注解和 Android 的可选内存接口。
-dontwarn com.google.android.apps.common.proguard.UsedByNative
-dontwarn javax.annotation.CheckForNull
-dontwarn javax.annotation.Nullable
-dontwarn libcore.io.Memory
# 保持两包的 ML Kit 文字注册器与实现类签名一致。
-keep class com.google.mlkit.vision.text.** { *; }
