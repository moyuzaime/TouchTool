# 仅用于隔离测量。保留任务字段、动作与针脚反射构造器、脚本白名单、JNI 入口和组件名。
-keep class top.bogey.touch_tool.** { *; }
-keep class com.google.android.accessibility.selecttospeak.** { *; }
-keep class com.google.gson.** { *; }
-keep class !org.mozilla.javascript.tools.**,org.mozilla.javascript.** { *; }
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,SourceFile,LineNumberTable
-dontobfuscate

# Rhino 1.7.15 的可选 BEAN 转换器依赖桌面 JavaBeans。宿主使用默认 STRING，未开放自定义转换器。
-dontwarn java.beans.BeanDescriptor
-dontwarn java.beans.BeanInfo
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.Introspector
-dontwarn java.beans.PropertyDescriptor
