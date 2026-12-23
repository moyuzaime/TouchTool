import java.util.Properties

plugins {
    alias(libs.plugins.application)
}

val keys = file(providers.gradleProperty("touchKeysDir").orNull ?: rootProject.file("keystore"))
val props = Properties()
if (keys.resolve("keystore.properties").isFile) {
    keys.resolve("keystore.properties").inputStream().use(props::load)
}
val stamp = providers.gradleProperty("nextVersionCode").orElse("260000001").get().toInt()
android {
    namespace = "org.touchtool.next"
    compileSdk = common.versions.targetSdk.get().toInt()
    ndkVersion = common.versions.ndkVersion.get()
    buildToolsVersion = common.versions.buildToolsVersion.get()
    defaultConfig {
        applicationId = "top.bogey.touch_tool.rust"
        minSdk = common.versions.minSdk.get().toInt()
        targetSdk = common.versions.targetSdk.get().toInt()
        versionCode = stamp
        versionName = "P0.$stamp"
        ndk { abiFilters.add("arm64-v8a") }
        testApplicationId = "top.bogey.touch_tool.rust.p0test"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    if (props.isNotEmpty()) {
        signingConfigs.create("nextRelease") {
            storeFile = keys.resolve(props.getProperty("STORE_FILE"))
            storePassword = props.getProperty("STORE_PASSWORD")
            keyAlias = props.getProperty("KEY_ALIAS")
            keyPassword = props.getProperty("KEY_PASSWORD")
        }
        buildTypes.getByName("release").signingConfig = signingConfigs.getByName("nextRelease")
    }
    buildTypes.getByName("debug").applicationIdSuffix = ".debug"
    testBuildType = "release"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(files(rootProject.file("app/libs/rhino-1.7.15.jar")))
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

abstract class NextRust : Exec() {
    @get:OutputDirectory abstract val jniDir: DirectoryProperty
}

// 新工程独立编译，旧工程的 C++、Rust 和资源都不参与打包。
val sdk = androidComponents.sdkComponents.sdkDirectory
val ndk = common.versions.ndkVersion.get()
val api = common.versions.minSdk.get()
val windows = System.getProperty("os.name").startsWith("Windows")
val host = if (windows) "windows-x86_64" else if (System.getProperty("os.name").startsWith("Mac")) "darwin-x86_64" else "linux-x86_64"
val cargoFile = file((System.getenv("CARGO_HOME") ?: System.getProperty("user.home") + "/.cargo") + "/bin/cargo" + if (windows) ".exe" else "")
androidComponents.onVariants { variant ->
    val name = variant.name
    val task = tasks.register<NextRust>("buildNextRust" + name.replaceFirstChar { it.uppercase() }) {
        val source = rootProject.file("next/rust")
        val target = "aarch64-linux-android"
        val folder = layout.buildDirectory.dir("cargo").get().asFile
        val lib = folder.resolve("$target/$name/libtouch_core.so")
        val dest = jniDir.file("arm64-v8a/libtouch_core.so")
        val symbols = layout.buildDirectory.file("outputs/symbols/$name/libtouch_core.so")
        inputs.files(fileTree(source) { exclude("target/**") }).withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.property("ndk", ndk)
        inputs.property("api", api)
        outputs.file(symbols)
        workingDir(source)
        executable = if (cargoFile.isFile) cargoFile.absolutePath else "cargo"
        args("build", "--locked", "--target", target)
        if (name == "release") args("--release")
        val clang = sdk.get().file("ndk/$ndk/toolchains/llvm/prebuilt/$host/bin/clang" + if (windows) ".exe" else "").asFile
        environment("CARGO_TARGET_DIR", folder.absolutePath)
        environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER", clang.absolutePath)
        environment("CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS", "-Clink-arg=--target=aarch64-linux-android$api -Clink-arg=-Wl,-z,max-page-size=16384 -Clink-arg=-Wl,--build-id=sha1")
        doLast {
            lib.copyTo(symbols.get().asFile, overwrite = true)
            lib.copyTo(dest.get().asFile, overwrite = true)
        }
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(task, NextRust::jniDir)
}
