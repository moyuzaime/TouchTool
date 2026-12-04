plugins {
    alias(libs.plugins.application) apply false
    alias(libs.plugins.nav.safeargs) apply false
    // Kotlin 由 AGP 9.4 内置（android.builtInKotlin），这里只应用 Compose 编译器插件
    alias(libs.plugins.kotlin.compose) apply false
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

// 按 doc_data.json + 模板重新生成 CHANGES.zh.md（G5）
tasks.register<Exec>("generateDocs") {
    group = "documentation"
    description = "按模板与数据重新生成 CHANGES.zh.md"
    workingDir = rootDir
    commandLine("python", "tools/docs/docgen.py", "--generate")
}

// 方案文档的章节切分产物：docs/plan/ 由 docs/AutoJs6移植落地方案.md 自动切分生成
tasks.register<Exec>("splitPlanDocs") {
    group = "documentation"
    description = "按章节切分 docs/AutoJs6移植落地方案.md 到 docs/plan/（需要 python）"
    workingDir = rootDir
    commandLine("python", "tools/docs/split_doc.py", "docs/AutoJs6移植落地方案.md", "--out", "docs/plan", "--prune")
}

// 校验切分产物与源文档同步（改了源文档没重新切分时报错）
tasks.register<Exec>("checkPlanDocs") {
    group = "verification"
    description = "校验 docs/plan/ 与方案源文档是否同步（需要 python）"
    workingDir = rootDir
    commandLine("python", "tools/docs/split_doc.py", "docs/AutoJs6移植落地方案.md", "--out", "docs/plan", "--check")
}
