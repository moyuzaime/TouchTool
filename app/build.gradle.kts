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

    testImplementation(libs.junit)
}