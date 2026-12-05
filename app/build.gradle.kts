import com.android.build.api.dsl.ApplicationExtension
import com.android.build.gradle.tasks.PackageAndroidArtifact
import java.io.FileInputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    alias(libs.plugins.application)
    alias(libs.plugins.nav.safeargs)
    // Compose 编译器插件；Kotlin 编译由 AGP 9.4 内置支持提供
    alias(libs.plugins.kotlin.compose)
}

val pattern: DateTimeFormatter? = DateTimeFormatter.ofPattern("yyMMdd_HHmm")
val now: String? = LocalDateTime.now().format(pattern)

// 新签名（docs/Compose蓝图画布方案.md 未涉及，按用户要求新增）：
// keystore/keystore.properties 由本机生成、不入库；文件缺失时 release 回退默认签名，构建不中断。
val keystorePropertiesFile = rootProject.file("keystore/keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    FileInputStream(keystorePropertiesFile).use { keystoreProperties.load(it) }
}
val keystoreFile = keystoreProperties.getProperty("STORE_FILE")?.let { rootProject.file("keystore/$it") }
val hasNewSigning = keystorePropertiesFile.exists() && keystoreFile != null && keystoreFile.exists()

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
    // Compose 1.13 要求 compileSdk >= 37.1（target 仍为 37，运行时行为不变）
    compileSdk = common.versions.targetSdk.get().toInt()
    compileSdkMinor = 1
    ndkVersion = common.versions.ndkVersion.get()
    buildToolsVersion = common.versions.buildToolsVersion.get()

    defaultConfig {
        applicationId = "top.bogey.touch_tool"
        minSdk = common.versions.minSdk.get().toInt()
        targetSdk = common.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = now
        // 默认构建保留 Compose 画布；noCompose 变体覆盖为 false
        buildConfigField("boolean", "ENABLE_COMPOSE_BLUEPRINT", "true")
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

    signingConfigs {
        if (hasNewSigning) {
            create("newSigning") {
                storeFile = keystoreFile
                storePassword = keystoreProperties.getProperty("STORE_PASSWORD")
                keyAlias = keystoreProperties.getProperty("KEY_ALIAS")
                keyPassword = keystoreProperties.getProperty("KEY_PASSWORD")
            }
        }
    }

    buildTypes {

        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ".debug"
            resValue("string", "app_name", "点击助手Debug")
            // 新签名同时用于 debug/release，保证装到设备上的包都是新签名
            if (hasNewSigning) signingConfig = signingConfigs.getByName("newSigning")
        }

        release {
            isMinifyEnabled = false
            resValue("string", "app_name", "点击助手")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (hasNewSigning) signingConfig = signingConfigs.getByName("newSigning")
        }

        // 与主版本共存的精简变体：独立 applicationId、独立标签、关闭 Compose 画布入口。
        // 仅隐藏入口/设置，不把已有的 Compose 源码从包内裁掉；当前安装在设备上的主版本不受影响。
        create("noCompose") {
            isDebuggable = true
            isMinifyEnabled = false
            applicationIdSuffix = ".debug.nocompose"
            versionNameSuffix = "-nocompose"
            resValue("string", "app_name", "点击助手·无Compose")
            buildConfigField("boolean", "ENABLE_COMPOSE_BLUEPRINT", "false")
            if (hasNewSigning) {
                signingConfig = signingConfigs.getByName("newSigning")
            }
            matchingFallbacks += listOf("debug")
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
        buildConfig = true
        // 与经典页并存：只有 blueprint/compose 包内的 Kotlin/Compose 代码使用
        compose = true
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

    // Compose 画布（docs/Compose蓝图画布方案.md §4.1）
    val composeBom = platform(libs.compose.bom)
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    debugImplementation(libs.compose.ui.tooling)
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}
