# 新签名密钥

本目录存放 `docs/Compose蓝图画布方案.md` 实施时按用户要求新建的 APK 签名密钥。

- `touchtool-release.jks`：RSA 4096、有效期 10000 天，CN=TouchTool；`.gitignore` 已忽略。
- `keystore.properties`：`STORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD` / `STORE_FILE`；**不入库**。
- `app/build.gradle.kts` 读取该文件生成 `newSigning` signingConfig，`debug` 与 `release` 共用。
  文件缺失时回退默认 debug 签名，构建不中断。

重新生成（会换签名，已安装的旧签名包必须先卸载）：

```powershell
$ks = "keystore\touchtool-release.jks"
$keytool = "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"
& $keytool -genkeypair -keystore $ks -alias touchtool -keyalg RSA -keysize 4096 `
  -validity 10000 -storepass <口令> -keypass <口令> `
  -dname "CN=TouchTool, OU=Dev, O=TouchTool, L=CN, ST=CN, C=CN"
```

口令只写 `keystore.properties`，不要写进构建脚本、日志或任务代码。
