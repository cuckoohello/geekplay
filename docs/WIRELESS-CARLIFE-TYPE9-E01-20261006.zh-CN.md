# E01 无线 CarLife Type 9 实车操作手册

## 1. 边界与身份

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 开发基线：`8787e1f0017ff6ab5277d5f1c6709f98d11fff26`
- APK：`geekplay-0.2.67-wireless-carlife-type9.apk`
- APK SHA-256：以最终 commit 重建后的交付清单为准
- 包名：`com.shihab.geekplay`
- 版本：`versionCode=77`，`versionName=0.2.67`
- Android：`minSdk=21`，`targetSdk=37`
- 签名证书 SHA-256：
  `c963d635b0cbad92a64aa2ef79734d4c2a4c3a506dc32d6ccbe2da509552b6c8`
- GOC v3 SHA-256：
  `ae95232d38356f335d86250b77a4f7728f4d73164ec3565226cf1b3a3e2a1bd9`
- CarLife SDK DEX SHA-256：
  `2460b2e89736953ed8d61982fb1adfb6090b26b1a025d646081b58a6d2a63abb`
- 不涉及 TCC、Viking、Monad 或其他远程配置。

本轮不直接写入 E01。系统 `gocsdk` 的替换必须通过 GeekPlay 已有的
“吉利车机一键修复”流程完成，不手工覆盖 `/system/bin/gocsdk`。

## 2. 数据流

```text
Honor CarLife
  -> 标准 RFCOMM SPP UUID 0x1101
  -> E01 GOC
  -> /dev/socket/goc_spp
  -> 13 字节本地握手：service=2 + 手机 MAC(12 ASCII)
  -> CarLife 8 字节短帧
     1048577 INFO request
     1081346 INFO response (Wi-Fi Direct, 5 GHz capability)
     1048580 TARGET request
     1081349 TARGET response (真实 WifiP2pDevice.deviceName)
     1081350 IP request
     1048583 IP response
  -> CarLife SDK CONNECT_TYPE=9
  -> 手机 IP 的 7 路 TCP
     7240 / 8240 / 9240 / 9241 / 9242 / 9340 / 9440
  -> SDK 鉴权、视频、音频、触控、心跳
```

GeekPlay 只替换原 SDK 无法在 E01 使用的 Android `BluetoothSocket` 入口。
CarLife 消息、七路 TCP、媒体和触控仍使用锁定 DEX 中的原 SDK 实现。

## 3. 变更矩阵

| 节点 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 无线模式 | Type 5 热点 | Type 9 Wi-Fi Direct | 实现蓝牙无感引导 | 不再要求手机手工连接车机热点 |
| GOC 本地握手 | 12 字节 MAC | `service(1)+MAC(12)` | 同时支持 iAP2/SPP | APK 与 GOC 必须同步升级/回滚 |
| CarPlay | iAP2，selector 1 | 不变 | 保持现有无线 CarPlay | 需回归 5 次重连 |
| CarLife | 无 GOC SPP | 标准 SPP，selector 2 | 连接 Honor CarLife listener | 依赖 HFP/A2DP 已连接手机 |
| P2P 名称 | 无 | owner 非空时原样使用；否则读取 Global `wifi_p2p_device_name`；仅当该设置不存在时按 GE13 规则从 Secure `android_id` 推导 `Android_` + 前 4 位 | Xiaomi/Honor 手机按 `WifiP2pDevice.deviceName` 精确匹配；group callback 可能缺 owner 名称 | 只读系统设置，不写配置；无法确定精确名称时返回 CL-104 |
| SDK transport | `CONNECT_TYPE=5` | `CONNECT_TYPE=9` | 使用原 Type 9 TCP/media | 端口和媒体协议不重写 |
| UI | 车机热点提示 | 蓝牙 + Wi-Fi Direct 提示 | 与真实链路一致 | 复用既有页面和 CL 错误码 |

## 4. 测试前注意事项

1. 保持车辆稳定上电；GOC 永久替换期间不得断电。
2. Honor 手机先在 GKUI 蓝牙中完成配对，HFP 与 A2DP 都应处于已连接状态。
3. 首轮只保留一台同时连接 HFP/A2DP 的手机，避免目标不唯一。
4. 手机开启蓝牙和 Wi-Fi，安装并打开支持无线直连的 CarLife。
5. 先记录车机当前 APK、系统 GOC、备份 GOC 和进程状态。
6. 不删除 `/system/bin/gocsdk.original`。
7. 不同时启动无线 CarPlay 和无线 CarLife。

## 5. 基线采集

在 Mac 执行：

```bash
adb devices -l
adb shell su -c 'sha256sum /system/bin/gocsdk'
adb shell su -c 'if [ -f /system/bin/gocsdk.original ]; then sha256sum /system/bin/gocsdk.original; else echo backup-missing; fi'
adb shell su -c 'pidof gocsdk'
adb shell su -c 'mount | grep " /system "'
adb shell dumpsys package com.shihab.geekplay | grep -E 'versionCode|versionName'
```

记录：

| 字段 | 测试前值 |
| --- | --- |
| `/system/bin/gocsdk` SHA-256 | |
| `/system/bin/gocsdk.original` SHA-256 | |
| `gocsdk` PID | |
| `/system` 挂载状态 | |
| GeekPlay 版本 | |
| Honor 型号 / CarLife 版本 | |

## 6. APK 安装

```bash
cd /Users/bytedance/Projects/WirelessDiPlay
shasum -a 256 geekplay-0.2.67-wireless-carlife-type9.apk
adb install -r geekplay-0.2.67-wireless-carlife-type9.apk
adb shell dumpsys package com.shihab.geekplay | grep -E 'versionCode|versionName'
```

期望：

- `adb install` 返回 `Success`。
- 版本为 `77 / 0.2.67`。
- 已安装数据和设置保留。

## 7. GOC v3 安装

先检查：

```bash
adb shell su -c 'sha256sum /system/bin/gocsdk'
```

如果结果已经是
`ae95232d38356f335d86250b77a4f7728f4d73164ec3565226cf1b3a3e2a1bd9`，
跳过本节。

否则：

1. 在 GeekPlay 打开“吉利车机一键修复”。
2. 完成页面要求的临时兼容性测试。
3. 确认页面进入“替换并校验系统 GOC”。
4. 保持车辆上电，等待车机重启和 GeekPlay 自动恢复。
5. 重启后再次执行：

```bash
adb shell su -c 'sha256sum /system/bin/gocsdk'
adb shell su -c 'sha256sum /system/bin/gocsdk.original'
adb shell su -c 'pidof gocsdk'
adb shell su -c 'mount | grep " /system "'
```

期望：

- 系统 GOC SHA-256 等于 v3 值。
- 原厂备份存在且不等于 v3。
- `gocsdk` 有且仅有正常服务进程。
- `/system` 已恢复只读。

任一项不符合，停止无线 CarLife 测试并执行第 11 节回滚。

## 8. 无线 CarLife 启动

1. 在 GeekPlay 打开“连接”设置。
2. 开启“无线连接”。
3. 无线协议选择“CarLife”。
4. 确保没有 USB 手机占用有线投屏。
5. 保持 Honor 与 GKUI 蓝牙连接。
6. 在 Honor 打开 CarLife。
7. 在手机确认投屏/录屏权限。

期望页面顺序：

1. “正在准备 Wi-Fi Direct”
2. “正在等待无线 CarLife 手机”
3. “正在协商 CarLife 协议”
4. “正在验证”
5. “正在准备画面”
6. CarLife 投屏画面

总发现窗口为 120 秒。首次 SPP listener 尚未就绪时，GeekPlay 每 2 秒重连，
无需手工重试。

## 9. 日志采集

```bash
adb logcat -c
adb logcat -v threadtime \
  CarLife_SDK:V Bluetooth_CarLife_SDK:V WifiP2pService:V geekplay-carlife:V '*:S'
```

同时采集：

```bash
adb shell dumpsys wifi p2p
adb shell settings get global wifi_p2p_device_name
adb shell settings get secure android_id
adb shell su -c 'ss -tnp | grep -E ":(7240|8240|9240|9241|9242|9340|9440)"'
adb shell su -c 'pidof gocsdk'
```

不得把未脱敏的手机名称、蓝牙 MAC 或 IP 写入仓库。

## 10. 全面验收 Checklist

### 10.1 引导链路

- [ ] HFP/A2DP 中只出现目标 Honor。
- [ ] GOC v3 SHA 正确。
- [ ] CarLife 打开后 120 秒内通过 SPP。
- [ ] 1081349 field 1 与 `dumpsys wifi p2p` 中本机 `deviceName` 逐字节一致。
- [ ] 手机能按上述车机 P2P 名称找到设备。
- [ ] Wi-Fi Direct 成组。
- [ ] 七个 TCP 端口均已建立。
- [ ] 页面没有 CL-104、CL-206 或 CL-303。

### 10.2 媒体与交互

- [ ] 首帧出现，画面比例正确，无黑屏/绿屏。
- [ ] 连续导航画面 10 分钟无冻结。
- [ ] 主媒体音频正常。
- [ ] 导航 TTS 正常，结束后主媒体恢复。
- [ ] 语音通道能启动和结束。
- [ ] 单击、拖动、返回操作坐标正确。
- [ ] 横竖屏/分辨率变化不导致 Activity 退出。
- [ ] 手机熄屏后投屏保持或按 CarLife 预期恢复。

### 10.3 互斥与恢复

- [ ] 无线 CarLife 运行时不会启动无线 CarPlay。
- [ ] USB iPhone/Android 插入时协议切换符合当前设置。
- [ ] 主动退出 CarLife 后 GeekPlay 回到连接页。
- [ ] 手机关闭 Wi-Fi 时显示 CL-303。
- [ ] 手机关闭 CarLife 时能在 120 秒窗口内重新发现。
- [ ] 连续 5 次“关闭手机 CarLife -> 打开 -> 恢复投屏”成功。
- [ ] 连续 5 次蓝牙断开/重连成功。
- [ ] 无 receiver 累积、重复投屏 Activity 或多余 TCP 连接。

### 10.4 CarPlay/GOC 回归

- [ ] 无线 CarPlay selector 1 仍完成 iAP2/AA00。
- [ ] HFP 通话正常。
- [ ] A2DP 媒体正常。
- [ ] PBAP/联系人不回归。
- [ ] 蓝牙配对数据库未丢失。
- [ ] 无线 CarPlay 连续 5 次重连成功。

## 11. 回滚

### 11.1 仅回滚 APK

```bash
adb install -r geekplay-0.2.66-wired-carlife-usb-fix.apk
```

注意：v3 GOC 的 13 字节本地握手与旧 APK 不兼容。若回滚 APK，必须同时回滚 GOC。

### 11.2 回滚 GOC

1. GeekPlay 打开“系统 > 诊断与维护”。
2. 选择“恢复原始 gocsdk”。
3. 确认从 `/system/bin/gocsdk.original` 恢复。
4. 保持车辆上电直到操作完成。
5. 验证：

```bash
adb shell su -c 'sha256sum /system/bin/gocsdk /system/bin/gocsdk.original'
adb shell su -c 'pidof gocsdk'
adb shell su -c 'mount | grep " /system "'
```

期望两个 SHA 相同、服务进程正常、`/system` 为只读。

## 12. 错误码定位

| 错误码 | 节点 | 首要检查 |
| --- | --- | --- |
| CL-003 | SDK Type 9 载入/反射 | DEX SHA、类名、`CONNECT_TYPE=9` |
| CL-104 | P2P GO 准备 | Wi-Fi 状态、P2P 服务、owner deviceName、Global `wifi_p2p_device_name`、Secure `android_id` |
| CL-201 | SDK 协议协商 | 七路 TCP、SDK 日志、手机权限 |
| CL-205 | 手机录屏权限 | 手机 CarLife 投屏提示 |
| CL-206 | 蓝牙/SPP 发现 | HFP/A2DP、CarLife listener、GOC selector 2 |
| CL-302 | 心跳 | TCP 稳定性、手机后台限制 |
| CL-303 | SPP/P2P/TCP 断开 | 蓝牙、Wi-Fi Direct、七路端口 |
| CL-401 | 媒体启动 | Android 5.1 MediaCodec/AudioTrack/EGL |
| CL-900 | 未分类运行错误 | 错误详情与完整 logcat |
