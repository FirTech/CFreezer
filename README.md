# CFreezer

第三方安卓墓碑：通过 Hook 系统服务，把退到后台的应用冻结起来，减少后台唤醒与耗电，让设备在长期使用后依然流畅。

> **环境要求**：Root（Magisk / KernelSU / APatch）+ LSPosed 等 Xposed 框架，Android 9 及以上。

## 功能

- **应用冻结**：应用退到后台后按系统级方式冻结进程，不改动应用数据
- **名单管理**：白名单、黑名单、禁止豁免三套规则，可按应用单独配置
- **解冻时机**：定时解冻、Intent 解冻、Binder 冻结，兼顾推送与后台任务
- **豁免条件**：后台播放、通知常驻、定位检测、蓝牙检测、录音等均可单独放行
- **冻结详情**：查看每个应用的冻结状态与触发原因，便于排查误冻
- **多语言**：简体中文、繁体中文、日文

## 构建

需要 JDK 21 与 Android SDK Platform 37，使用 Gradle Wrapper。完整说明见 [BUILDING.md](BUILDING.md)。

```bash
# Linux / macOS
bash ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug -PcfreezerStrictLint=true
```

```powershell
# Windows
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug -PcfreezerStrictLint=true
```

调试 APK 输出到 `app/build/outputs/apk/debug/`。`assembleRelease` 会校验原始发布证书，签名材料不随仓库分发。`tools/` 下附带真机回归脚本，用法见 [tools/cfreezer_auto_test.md](tools/cfreezer_auto_test.md)。

## 致谢

CFreezer 的设计与实现参考了以下开源项目，特此致谢：

- [Freezer-Team/Freezer-UI](https://github.com/Freezer-Team/Freezer-UI)
- [Freezer-Team/Cirno](https://github.com/Freezer-Team/Cirno)
- [Adkimsm/Cirno](https://github.com/Adkimsm/Cirno)

## 声明

- 由于接口安全性问题，调用 CFreezer API 的项目请务必开源。
- 本仓库为 CFreezer 1.0 的源码快照（构建号 `12031229`）。
- 冻结会改变应用的运行状态，请自行评估风险；聊天、支付、闹钟等重要应用建议加入白名单。

## License

[Apache License 2.0](LICENSE)
