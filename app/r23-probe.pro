# 仅用于隔离测量。保留任务字段、动作与针脚反射构造器、脚本白名单、JNI 入口和组件名。
-keep class com.google.android.accessibility.selecttospeak.** { *; }
-keep class com.google.gson.** { *; }
# 宿主和测试包的 ML Kit 共同使用服务发现和 Firebase 注册表，不能只保留类名。
-keep class com.google.mlkit.common.** { *; }
-keep class com.google.mlkit.vision.common.** { *; }
-keep class com.google.firebase.components.** { *; }
-keep class com.google.firebase.inject.** { *; }
-keep class * implements com.google.firebase.components.ComponentRegistrar { *; }

# Room 2.5 的消费规则只保留数据库类。WorkManager 经 Startup 启动并反射创建 WorkDatabase_Impl。
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class * extends androidx.work.InputMerger { <init>(); }
# 由清单元数据按名称查找，Startup 的无参构造器已由依赖自身显式保留。
-keep class androidx.camera.camera2.Camera2Config$DefaultProvider { public <init>(); }

-keep class !org.mozilla.javascript.tools.**,org.mozilla.javascript.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,SourceFile,LineNumberTable
-dontobfuscate

# Rhino 1.7.15 的可选 BEAN 转换器依赖桌面 JavaBeans。宿主使用默认 STRING，未开放自定义转换器。
-dontwarn java.beans.BeanDescriptor
-dontwarn java.beans.BeanInfo
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.Introspector
-dontwarn java.beans.PropertyDescriptor
