# E01 CarLife 稳定性修复 0.2.91 操作与验收手册

## 1. 边界与交付身份

| 字段 | 值 |
| --- | --- |
| 仓库 | `/Users/bytedance/Projects/WirelessDiPlay` |
| 分支 | `feat/e01-wireless-on-7b3667c` |
| 远端基线 | `geek/main` = `9f263cb31d33b5a5782e03b52d4043c872144ffa` |
| APK 对应代码提交 | `4a4052aec53c488add3c572df23a9b0693d8c01b` |
| APK | `geekplay-0.2.91-carlife-stability.apk` |
| 包名 | `com.shihab.geekplay` |
| 版本 | `versionCode=101`，`versionName=0.2.91` |
| APK SHA-256 | `7bcb2064ce569fa0a8b27e677f19b50bda73be5b8e531d528955515f174dfd09` |
| 签名证书 SHA-256 | `1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871` |
| 签名方案 | v1=true，v2=true |
| Android 范围 | `minSdk=21`，E01 为 API 22 |

本轮只替换 APK，不写 `wifi_p2p_device_name`、`android_id`、TCC、Viking、
Monad 或 GOC 配置，也不覆盖 `/system/bin/gocsdk`。

## 2. 数据流

```text
有线:
HONOR/HUAWEI -> USB AOA bulk IN/OUT -> CarLife handshake -> media/control
API 21-25: timed bulkTransfer -> timeout/retry/close

热点:
手机 -> E01 ap0 (2.4 GHz) -> 7 路 CarLife TCP
车机请求 1280x480@30 -> 解码 -> Surface

Wi-Fi Direct:
E01 创建 P2P GO
  -> owner.deviceName
  -> Global wifi_p2p_device_name
  -> 仅设置不存在时使用 Android_${android_id 前 4 位}
  -> GOC SPP 1081349 field 1
  -> 手机按 WifiP2pDevice.deviceName 精确发现
  -> 手机返回 IP -> 7 路 CarLife TCP
```

## 3. 变更矩阵

| 节点 | 修改前 | 修改后 | 原因 | 影响 / 提交 |
| --- | --- | --- | --- | --- |
| API 21-25 bulk OUT | `UsbRequest.requestWait()` 无有效超时 | `bulkTransfer(..., 5000)` | 麦克风线程可无限持有 `sendLock` 并触发 ANR | 仅低版本 USB；`fecc7bfa` |
| API 21-25 bulk IN | `requestWait()` 与关闭连接存在 native 竞态 | 使用调用方读超时的同步 `bulkTransfer` | 实车出现 `libusbhost.so usb_request_wait+96 SIGSEGV` | API 26+ 保持异步；`75d31b6f` |
| 会话清理 | 先移除 View，后关闭 USB/session | 先关闭 session/USB，后移除 View | Surface teardown 会同步发送并等待 `sendLock` | 避免主线程 ANR；`fecc7bfa` |
| AUTO AOA 重识别 | 进程重启后 HONOR/HUAWEI AOA 可能归类为 NONE | 品牌 AOA descriptor 直接归类为 CarLife | transition marker 已清除时仍需恢复 | 不影响未知 AOA；`49384efb` |
| 热点视频请求 | E01 为 1920x720@30 | 仅热点为 1280x480@30 | 实测 2.4 GHz 链路 15 秒有 45 次重传、最大供数间隔 797 ms | USB/Wi-Fi Direct 仍为 1920x720@30；`680f9b1f` |
| P2P 目标名称 | owner 名称缺失时报 CL-104；中间版本曾错误兜底为 `GeekPlay` | 按 GE13 框架来源恢复真实广播名，无法确定时在协议启动前报 CL-104 | Xiaomi 8.8.4 与 Honor 8.5.2 均按名称精确匹配 | 只读设置；`c997203a` |

## 4. 测试前注意事项

1. 当前车机未连接，本文中的实车项尚未宣告通过。
2. 保持车辆稳定上电；不要在测试中升级 GOC、修改系统设置或清除应用数据。
3. 首轮只连接一台目标手机；Wi-Fi Direct 分别用 Xiaomi 8.8.4 和
   Honor 8.5.2 测试。
4. 记录测试前 APK 版本、GOC SHA、USB 枚举、P2P 名称和 DropBox 时间戳。
5. 如果安装报 `INSTALL_FAILED_UPDATE_INCOMPATIBLE`，停止，不要卸载现有应用；
   先核对签名，避免丢失设置。
6. 任一脚本、ADB 或接口失败时保留已采集输出，停止写操作并确认替代方案。

## 5. 人工安装单

| 字段 | 目标值 |
| --- | --- |
| 本地源文件 | `/Users/bytedance/Projects/WirelessDiPlay/geekplay-0.2.91-carlife-stability.apk` |
| 目标包 | `com.shihab.geekplay` |
| 目标版本 | `101 / 0.2.91` |
| 安装方式 | `adb install -r`，保留应用数据 |
| 系统配置修改 | 无 |
| 验证方式 | `dumpsys package` + APK SHA + 签名证书 |

```bash
cd /Users/bytedance/Projects/WirelessDiPlay
shasum -a 256 geekplay-0.2.91-carlife-stability.apk
adb devices -l
adb shell dumpsys package com.shihab.geekplay | grep -E 'versionCode|versionName'
adb shell su -c 'sha256sum /system/bin/gocsdk'
adb install -r geekplay-0.2.91-carlife-stability.apk
adb shell dumpsys package com.shihab.geekplay | grep -E 'versionCode|versionName'
```

安装后必须显示 `versionCode=101`、`versionName=0.2.91`。

## 6. 有线 CarLife 验收

1. 在 UI 中选择 AUTO/BOTH，不通过 `settings put` 修改偏好。
2. 连接 HONOR/HUAWEI，确认 AOA 为 `18d1:2d01` 或对应 accessory PID。
3. 完成投屏后依次测试麦克风、触控、前后台切换和主动退出。
4. 保持 USB 不拔，强停并重启 GeekPlay，确认 AUTO 自动识别现有 AOA。
5. 连续执行 5 次断开、重连及失败后重试。

```bash
adb logcat -c
adb logcat -v threadtime NativeCarLife:V CarLifeMicrophone:V AndroidRuntime:E '*:S'
adb shell dumpsys dropbox --print data_app_native_crash
adb shell dumpsys dropbox --print data_app_anr
```

验收：

- [ ] 5 次均能恢复画面，不需要改为 CARLIFE_ONLY 或重新插线。
- [ ] 无黑屏残留、`GeekPlaySessionService` ANR 或主线程等待 `sendLock`。
- [ ] 无 `libusbhost.so`、`usb_request_wait+96`、`SIGSEGV` 新记录。
- [ ] 失败的 OUT 最迟约 5 秒返回；IN 按调用方约 1 秒读超时返回。
- [ ] 麦克风、心跳、视频并发时会话持续 10 分钟。

## 7. 热点 CarLife 验收

1. 选择车机热点模式，使用与基线相同手机、位置和动态导航场景。
2. 从握手/编码日志确认请求值为 `1280x480@30`。
3. 连续运行 10 分钟，并采集三个独立的 15 秒窗口。
4. 同时检查 8240 视频 TCP、解码帧率、Surface cadence 和触控响应。

验收：

- [ ] 只在热点模式请求 `1280x480@30`。
- [ ] USB 与 Wi-Fi Direct 仍请求 `1920x720@30`。
- [ ] 10 分钟内无超过 1 秒的可见画面冻结。
- [ ] 三个 15 秒窗口的 TCP `RetransSegs` 增量均低于基线 45。
- [ ] 三个窗口的视频供数最大间隔均低于基线 797.422 ms，Surface
  间隔超过 50 ms 的次数均低于基线 66。
- [ ] 触控、主媒体、TTS 和语音链路完整，无降分辨率以外的功能回归。

## 8. Wi-Fi Direct 验收

启动前记录：

```bash
adb shell settings get global wifi_p2p_device_name
adb shell settings get secure android_id
adb shell dumpsys wifi p2p
```

名称判定必须严格遵循：

1. `WifiP2pGroup.owner.deviceName` 非空时原样使用。
2. 否则 Global `wifi_p2p_device_name` 非空时原样使用。
3. 仅当该 Global 设置不存在时，使用 `Android_` + `android_id` 前 4 位。
4. Global 设置存在但为空，或所有来源均不可用时，报 CL-104，不发送假名称。

对 Xiaomi 8.8.4、Honor 8.5.2 分别完整执行：

- [ ] 1081349 field 1 与 `dumpsys wifi p2p` 的本机 `deviceName` 逐字节一致。
- [ ] 120 秒内手机发现车机并成功成组，不出现 CL-104。
- [ ] 手机 IP 返回有效 IPv4。
- [ ] 7240、8240、9240、9241、9242、9340、9440 七路 TCP 均建立。
- [ ] 首帧、音频、TTS、麦克风和触控正常。
- [ ] 每台手机连续 5 次退出/重连成功，无 receiver 或 P2P group 残留。

## 9. 已完成的本地验收

- [x] 定向测试：USB transport、会话清理、AOA classifier、热点握手、
  P2P 名称解析和无线控制器全部通过。
- [x] `./gradlew test lint :mobile:assembleDebug --rerun-tasks`：
  146 tasks executed，774 tests，0 failures，0 errors，0 skipped。
- [x] lint 完成：148 warnings，0 errors。
- [x] `aapt` 从 APK 读取到 package/version/minSdk/targetSdk：
  `com.shihab.geekplay`、`101`、`0.2.91`、`21`、`37`。
- [x] ZIP 完整性通过；仓库根目录与 build 输出逐字节一致。
- [x] APK v1/v2 签名有效，证书与 0.2.89、0.2.90 一致。
- [ ] 第 6-8 节实车验收，等待 E01 重新连接。

## 10. 回滚

APK 回滚：

```bash
adb install -r -d /Users/bytedance/Projects/WirelessDiPlay/geekplay-0.2.89-carlife-usb-recovery.apk
```

该 APK 的 SHA-256 为
`319e707a86c641545fa156dd4d72ac02f6dc2f2efa4c9a5b0578fe6b427740cd`，
签名证书与 0.2.91 相同。回滚后验证版本为 `99 / 0.2.89`。注意：
0.2.89 不含 bulk-IN 修复，仍存在已经确认的 API 22 native crash 风险，只用于
恢复旧行为或隔离新回归，不应作为最终稳定版本。

代码按需逆序回滚：

1. Wi-Fi Direct：`c997203a`，再回滚错误中间补丁 `4e75de68`。
2. 热点降载：`680f9b1f`。
3. bulk IN：`75d31b6f`。
4. AOA 重识别：`49384efb`。
5. bulk OUT 与清理顺序：`fecc7bfa`。

本轮没有系统配置写入，因此不需要恢复
`wifi_p2p_device_name`、`android_id`、TCC、Viking、Monad 或 GOC。

## 11. 本轮复盘

- 中间方案把缺失 P2P 名称替换为 `GeekPlay`，只消除了 CL-104 表象，但与
  Xiaomi/Honor 的精确名称发现逻辑不兼容。
- 纠正方法是同时反编译手机端和 GE13 `wifi-service.odex`，先确认字段语义及
  系统名称来源，再实现兜底。
- 后续处理协议字段时，不把“非空”当作“正确”；验收必须覆盖生产者、
  传输字段和消费者的逐值一致性。
