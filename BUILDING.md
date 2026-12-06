# 构建 CFreezer

此源码快照对应 CFreezer 1.0（12031229）。

## 环境

- JDK 21
- Android SDK Platform 37、Build Tools 36.0.0
- 使用 Gradle Wrapper，设置 `ANDROID_HOME` 或在本机配置 `local.properties`

## 调试包和验证

Windows PowerShell

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug -PcfreezerStrictLint=true
```

Linux 或 macOS

```bash
bash ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug -PcfreezerStrictLint=true
```

调试 APK 输出到 `app/build/outputs/apk/debug/`。项目保留 `app/src/main/jniLibs/` 的现有预编译原生库。

## 正式签名

`assembleRelease` 校验原发布证书。维护者从本机提供 `cfreezerSigningProperties` 和 `cfreezerSigningStore`，或使用本机的 `keystore.properties`。签名密钥和密码保存在仓库外。

## armeabi-v7a 构建

仅打包 32 位 ARM 原生库：

```bash
bash ./gradlew :app:assembleDebug -PcfreezerAbis=armeabi-v7a
```

Windows 使用 `.\gradlew.bat` 替代 `bash ./gradlew`。
`cfreezerAbis` 支持用逗号分隔的 ABI 列表；省略时保留项目默认的 ABI 配置。

GitHub Actions 的 **Android checks (armeabi-v7a)** 工作流会运行单元测试、关键 lint、
构建 Debug APK，并检查 APK 签名、仅包含 `armeabi-v7a` 原生库，以及原生库的 ELF32/ARM 标识。
可通过 push、pull request 或 Actions 页面的 **Run workflow** 触发。
成功后下载 `CFreezer-armeabi-v7a-debug` artifact，其中包含 APK 和 SHA-256 校验文件。
这是调试签名安装包；不能覆盖安装使用原作者发布证书签名的应用。
