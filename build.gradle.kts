plugins {
    alias(libs.plugins.application) apply false
    alias(libs.plugins.nav.safeargs) apply false
}

// 文档校验：结构 lint + SHA-256 基线，防止 CHANGES/README 改了没同步。
// 需要本机有 python（脚本只用标准库），单独执行 `./gradlew.bat checkDocs`，不挂到 assemble 上。
tasks.register<Exec>("checkDocs") {
    group = "verification"
    description = "校验 CHANGES.zh.md / README.md 结构与基线（需要 python）"
    workingDir = rootDir
    commandLine("python", "tools/docs/docgen.py", "--check")
}

// 人工审核文档改动后用 `./gradlew.bat recordDocs` 重录基线
tasks.register<Exec>("recordDocs") {
    group = "verification"
    description = "审核后再录制文档基线"
    workingDir = rootDir
    commandLine("python", "tools/docs/docgen.py", "--record-sync")
}
