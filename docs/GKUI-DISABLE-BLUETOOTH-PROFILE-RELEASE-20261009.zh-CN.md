# GKUI disableBluetooth Profile Release

## 1. 范围

- 基线：`geek/main@484d52b3ddf7fa5cceb5e4461c77d86f34686589`
- 不修改版本号、发布说明、TCC、Viking、Monad 或任何车机配置。
- 仅处理 GKUI/GOC 无线 CarPlay 收到 iPhone `disableBluetooth` 后的蓝牙 profile 释放。
- 不向 GOC 串口发送 AT 命令。

## 2. 时序和数据流

1. AirPlay 会话收到 `disableBluetooth`，`WirelessHandoffState` 记录该请求。
2. 仅当同一会话的 Type-130 iAP2 tunnel 进入 ready，才执行一次交接。
3. 交接线程先读取 ECARX HFP/A2DP 当前连接快照，确认所选 iPhone 仍持有待释放 profile。
4. 调用 ECARX 公共 `Bt` API 发送 profile 释放请求，再关闭 GOC SPP bootstrap。

这保证不会在 Wi-Fi/iAP2 通道可用前断开蓝牙。

## 3. 变更矩阵

| 节点 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| `disableBluetooth` 交接 | 仅关闭 GOC SPP iAP2 bootstrap | 按有效音频路由释放 ECARX profile，再关闭 bootstrap | iPhone 已迁移到 CarPlay 的 profile 不应继续占用车机蓝牙 | 仅 GKUI/GOC 无线 CarPlay |
| 媒体 CarPlay + 电话 CarPlay | 不释放 HFP/A2DP | `Bt.getBtSettings().reqBtDisconnectAll()` | GE13 公共 API 对应 HFP+A2DP `CD` | 会断开当前车机蓝牙电话和媒体 |
| 媒体 CarPlay + 电话蓝牙 | 不释放 A2DP | `Bt.getA2dp().reqA2dpDisconnect(address)` | GE13 公共 API 对应 A2DP `DA` | 电话 HFP 保持蓝牙，媒体迁到 CarPlay |
| 媒体蓝牙 + 电话 CarPlay | 无明确记录 | 记录 `unsupported_hfp_only`，不调用 API | GE13 `PhoneProxy.reqHfpDisconnect` 是 no-op；不绕过服务所有权直发 `SE` | HFP 保留蓝牙，这是当前能力缺口 |
| 媒体蓝牙 + 电话蓝牙 | 不释放 | 记录 `not_required` | 两个 profile 均由蓝牙承担 | 无副作用 |

## 4. API 依据

- 固件 `ecarx-adapter.dex` 的反编译源码：
  - `analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/bt/Bt.java`
  - `analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/bt/A2dpProxy.java`
  - `analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/bt/SettingProxy.java`
  - `analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/bt/PhoneProxy.java`
- `SettingProxy.reqBtDisconnectAll()` 转发底层全 profile 断开。
- `A2dpProxy.reqA2dpDisconnect(address)` 转发指定地址的 A2DP 断开。
- `PhoneProxy.reqHfpDisconnect(address)` 固定返回 `false`，不能作为 HFP-only 的实现。

API 返回 `false` 或 `0` 不被用作“是否已下发”的判断：GE13 代理的返回值不能可靠区分“未发送”和“已向服务转发”。反射调用抛异常、服务未 ready、目标 profile 已离线仍记录诊断，但不阻止 SPP bootstrap 按既有逻辑关闭。

## 5. 回滚

回退包含 `GkuiBluetoothProfileRelease.kt`、对应测试和 `CarPlayController` 接入的独立提交即可。没有持久化偏好、系统属性、配置或固件写入需要清理。

## 6. 验收

自动化：

- [x] 覆盖四种有效媒体/电话路由组合。
- [x] 覆盖目标 profile 已离线、服务未 ready、A2DP API 返回 `false`。
- [x] 覆盖 `disableBluetooth` 与 Type-130 ready 的双条件交接。
- [x] `:shared:testDebugUnitTest`。
- [x] `:common:testDebugUnitTest`。
- [x] `:mobile:lintDebug`。
- [x] `:mobile:assembleDebug`。

GE13 真车：

- [ ] 媒体和电话均选 CarPlay：确认 Type-130 ready 后 HFP/A2DP 都释放，CarPlay 音频可用。
- [ ] 媒体选 CarPlay、电话选蓝牙：确认仅 A2DP 释放，HFP 电话保持。
- [ ] 媒体选蓝牙、电话选 CarPlay：确认日志为 `unsupported_hfp_only`，没有 GOC `SE` 或其他 AT 命令。
- [ ] 媒体和电话均选蓝牙：确认日志为 `not_required`，两个 profile 均保持。
- [ ] 在 iAP2 tunnel ready 前捕获 `disableBluetooth`：确认没有 ECARX profile release 调用。
