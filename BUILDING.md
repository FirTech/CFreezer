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
