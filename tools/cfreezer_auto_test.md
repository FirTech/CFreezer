# CFreezer 真机快速回归

用手机当前安装的版本跑测试。先解锁并停在桌面。电源和亮灭屏用例需要至少一个已冻结的目标应用。使用 adb devices -l 确认序列号。

    python -X utf8 tools/cfreezer_auto_test.py run --serial DEVICE_SERIAL --out qa-run-01 --suite power --package com.omarea.vtools --export-raw

可重复传入 --suite 或 --package。同一组在一次运行中只执行一次。指定 --adb 可以使用自定义 ADB 路径。

| 用例组 | 操作和条件 |
| --- | --- |
| power | 系统 BatteryService 模拟断电并恢复真实电池状态。设备起始需要正在充电。 |
| display | 发送系统息屏和亮屏按键。设备可能回到锁屏，日志导出前需解锁。 |
| peer | 已安装的 Balance QA 双应用用普通应用 UID 发起广播、Provider 查询和服务绑定。 |
| foreground | 对同一测试目标执行真实前台 Provider 按钮点击并检查查询回执。 |
| job | 已安装的 Standby QA 安排系统周期 Job 267。目标冻住后进入息屏，必要时用 BatteryService 模拟断电。等系统自然调度，结束后亮屏并恢复电池状态。 |

--export-raw 会在采集结束后用 CFreezer 的「导出」界面保存并拉取原始日志。若 ROM 文件选择器不兼容，可以手动导出，然后复用采样和系统事件重新出报告。

    python -X utf8 tools/cfreezer_auto_test.py report --out qa-run-01 --raw-log path-to-export.txt

report.md 是用例结果。evidence.json 包含时间窗内对应目标的原始日志摘录、wakeId、回执和解冻时刻。kernel-*.txt 保存 cgroup 实际冻结状态；run.json 保存时间窗及 PID。退出码 0 为全部通过，1 为存在失败，2 为仍有待验证项。期望拦截的用例只有命中目标拦截并持续观察到冻结才记为通过。状态短暂变为解冻后重新冻结，仍判失败。

电源模拟覆盖 BatteryService 产生的电源广播。真实插拔伴随的 USB 广播、真实推送、解锁和 ROM 专用入口分别采集。脚本只在用例窗口内采样。
