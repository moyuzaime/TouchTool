import com.android.build.api.dsl.ApplicationExtension
import com.android.build.gradle.tasks.PackageAndroidArtifact
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

plugins {
    alias(libs.plugins.application)
    alias(libs.plugins.nav.safeargs)
}

val pattern: DateTimeFormatter? = DateTimeFormatter.ofPattern("yyMMdd_HHmm")
val now: String? = LocalDateTime.now().format(pattern)

// vendored jar 的 slim 派生：compileOnly 引全量 jar，runtimeOnly 引去掉 JVM-only 条目的 slim jar，
// 避免只给桌面 JVM 用的类/元数据进 APK。当前项目依赖全部走 Maven，还没有 vendored jar；
// 后续引入（例如脚本引擎）时这样用：
//   val rhino = registerSlimJar(file("libs/rhino-1.7.15.jar"), "slimRhino")
//   dependencies { compileOnly(files("libs/rhino-1.7.15.jar")); runtimeOnly(rhino) }
fun registerSlimJar(
    fullJar: File,
    taskName: String,
    excludes: List<String> = listOf(
        "META-INF/*.kotlin_module",
        "META-INF/*.version",
        "**/module-info.class",
        "META-INF/maven/**",
        "**/*.java",
    ),
): TaskProvider<Jar> {
    return tasks.register<Jar>(taskName) {
        group = "build"
        description = "从 ${fullJar.name} 派生去掉 JVM-only 条目的 slim jar"
        from(zipTree(fullJar)) {
            excludes.forEach { exclude(it) }
        }
        archiveBaseName.set(fullJar.nameWithoutExtension)
        archiveClassifier.set("slim")
        destinationDirectory.set(layout.buildDirectory.dir("slim-jars"))
    }
}

// Rhino 脚本引擎（C2）：全量 jar 走 compileOnly（开发期引用），
// runtimeOnly 引用 slim 派生（剔源码/元数据/module-info，APK 增量 ≤1.5MB）
val slimRhino = registerSlimJar(file("libs/rhino-1.7.15.jar"), "slimRhino")

configure<ApplicationExtension> {
    namespace = "top.bogey.touch_tool"
    compileSdk = common.versions.targetSdk.get().toInt()
    ndkVersion = common.versions.ndkVersion.get()
    buildToolsVersion = common.versions.buildToolsVersion.get()

    defaultConfig {
        applicationId = "top.bogey.touch_tool"
        minSdk = common.versions.minSdk.get().toInt()
        targetSdk = common.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = now
        // 真机契约测试（G13）：connectedDebugAndroidTest 用的 runner
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        @Suppress("UnstableApiUsage")
        externalNativeBuild {
            cmake {
                cppFlags += listOf("-std=c++20", "-Wno-format")
                arguments += listOf("-DANDROID_STL=c++_shared")
            }
        }

        ndk {
            abiFilters.add("arm64-v8a")
        }
    }

    buildTypes {

        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "点击助手Debug")
        }

        release {
            isMinifyEnabled = false
            resValue("string", "app_name", "点击助手")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = common.versions.cmakeVersion.get()
        }
    }

    buildFeatures {
        viewBinding = true
        aidl = true
        resValues = true
    }

    // JVM 单测里 android.jar 是桩，Android 类的方法调用默认直接抛「not mocked」。
    // SettingGuardTest 反射初始化 SettingKeys 时静态字段会 new Point(0, 0)（默认值），
    // 打开后桩方法返回默认值（构造器空转），声明表才能在 JVM 里反射读取
    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }
}

tasks.withType<PackageAndroidArtifact>().configureEach {
    if (name.contains("release", true)) {
        doLast {
            val dir = outputDirectory.get().asFile
            val apk = dir.listFiles()?.firstOrNull { it.extension == "apk" } ?: return@doLast

            val target = File(dir, "点击助手_${now}.APK")
            apk.copyTo(target, true)
        }
    }
}

// slim jar 必须在打包前产出，否则 runtimeOnly 的 fileTree 会拿到空目录
tasks.named("preBuild") {
    dependsOn(slimRhino)
}

dependencies {

    implementation(libs.appcompat)
    implementation(libs.material)

    implementation(libs.nav.fragment)
    implementation(libs.nav.ui)

    implementation(libs.flexbox)

    implementation(libs.mmkv)
    implementation(libs.gson)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    implementation(libs.exp4j)
    implementation(libs.zxinglite)
    implementation(libs.tinypinyin)
    implementation(libs.hiddenapibypass)

    implementation(libs.litert)

    implementation(libs.okhttp)
    implementation(libs.zip4j)
    implementation(libs.mlkit.barcode)

    // Rhino 脚本引擎（C2）：AGP 9.4 的文件型 runtimeOnly 依赖不会进 dex，全量 jar 走 implementation
    // （约 1.4MB，满足「APK 增量 ≤1.5MB」）；slimRhino 任务保留为 A12 基础设施，后续 vendored jar 可用
    implementation(files("libs/rhino-1.7.15.jar"))

    testImplementation(libs.junit)
    // 脚本沙箱的 JVM 单测直接引用 rhino（compileOnly 不进 test 编译类路径，这里显式补）
    testImplementation(files("libs/rhino-1.7.15.jar"))

    // 真机测试依赖（G13）：只进 androidTest 源集，不影响 APK 运行时
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
