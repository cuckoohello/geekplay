# 无线 CarPlay 双蓝牙后端开发与验收单

## 1. 基线、目标与边界

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 开发基线：`9d0b45434a5787beb4c6a8cb8b32751d23616474`
- 参考仓库：`/Users/bytedance/Projects/play/xcertplay`
- 参考提交：`17c92439413638dfd1d7f91d7e1c2e7358398762`
- 参考标准蓝牙首个提交：`971bab2`
- 目标版本：`0.2.17` / `versionCode 27`
- 目标产物：`geekplay-0.2.17-dual-bluetooth.apk`
- 外部配置：无 TCC、Viking、Monad 或服务端配置变更

目标：同一个 APK 自动选择车机蓝牙后端，并复用既有 iAP2、Wi-Fi、AirPlay 和
Type-130 接力链路：

1. `ecarx.bluetooth.service` 是系统应用时，只使用 ECARX 设备查询和 GOC SPP。
2. 非 GKUI 且存在标准 `BluetoothAdapter` 时，只使用 Android bonded-device
   查询和 RFCOMM。
3. 一次无线会话只选择一次后端；连接失败后不得跨栈自动回退。
4. 保持 Android 5.1 / API 21 最低版本、现有有线 CarPlay 和 GOC 一键修复能力。

## 2. 数据流与接口

```text
App / Auto-connect
  -> WirelessBluetoothBackendResolver
     -> GKUI system package -> GocWirelessBluetoothBackend
        -> ECARX HFP + A2DP connected phones
        -> /dev/socket/goc_spp
     -> otherwise BluetoothAdapter -> AndroidWirelessBluetoothBackend
        -> bonded PHONE_SMART devices
        -> iAP2 RFCOMM UUID
  -> WirelessBluetoothDevice(address, name)
  -> WirelessBluetoothConnection(stream, accessoryBluetoothMac, backend)
  -> Iap2Session.openWireless(stream)
  -> Wi-Fi hotspot/P2P + AirPlay + Type-130 handoff
```

统一输入：

- Android `Context`
- 已选 iPhone 蓝牙地址
- 单次发现或连接超时

统一输出：

- 后端：`GOC`、`ANDROID_RFCOMM` 或 `UNAVAILABLE`
- 候选设备：标准化地址和可显示名称
- 已连接字节流：`BlockingDuplexByteStream`
- 配件蓝牙 MAC：写入 iAP2 Identification 的本机/后端地址
- 分类失败：后端不可用、权限缺失、设备未配对、RFCOMM/SPP 连接失败

## 3. 自动选择规则

| 优先级 | 探测证据 | 结果 | 禁止行为 |
| --- | --- | --- | --- |
| 1 | `ecarx.bluetooth.service` 为系统或更新后的系统应用 | `GOC` | 不探测或回退标准 RFCOMM |
| 2 | 非 GKUI 且 `BluetoothAdapter != null` | `ANDROID_RFCOMM` | 不连接 `goc_spp` |
| 3 | 以上均不成立 | `UNAVAILABLE` | 不允许开启无线会话 |

路由在页面刷新、自动连接任务和 CarPlay 会话各自开始时解析；同一个运行中的
CarPlay 会话固定后端，避免系统状态变化造成链路中途切换。

## 4. 变更矩阵

| 字段/节点 | 变更前 | 变更后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 无线资格 | 仅 GKUI 可用 | GKUI 或标准蓝牙可用 | 支持普通 Android 车机 | 非 GKUI 可开启无线 |
| 平台路由 | 调用方直接判断 GKUI | 统一 resolver 返回 typed backend | 避免重复和漂移 | UI、自动连接、控制器一致 |
| 设备模型 | `EcarxConnectedDevice` | `WirelessBluetoothDevice` | 去除厂商类型泄漏 | 两种发现路径共用 |
| GKUI 设备发现 | ECARX HFP/A2DP 交集 | 保持 | E01 标准 bond 库为空 | 无行为回归 |
| 标准设备发现 | 无 | bonded PHONE_SMART，连接态优先 | 对齐 Android 蓝牙栈 | 支持已配对 iPhone |
| SPP 建链 | 固定 `GocSppTransport` | 后端返回统一 stream | 复用 iAP2 上层 | 不改控制协议 |
| 标准 RFCOMM UUID | 无 | `00000000-deca-fade-deca-deafdecacafe` | iAP2 无线服务 UUID | 15 秒有界连接 |
| Identification 蓝牙 MAC | 使用远端 iPhone 地址 | GOC 保持兼容值；标准栈使用本机 adapter 地址，非法时回退 AirPlay identity | 标准协议字段代表配件 | 避免把手机地址声明为配件 |
| validation-only | socket 建立即成功 | iAP2 link ready 后才成功 | socket 不证明 UUID/iAP2 可用 | 一键修复测试可信 |
| GOC 修复入口 | 按文本 SPP 失败判断 | 仅 `GOC` 后端的 typed SPP/UUID 失败 | 标准栈故障不能刷 GOC | 降低误操作风险 |
| 广播监听 | 仅 ECARX HFP/A2DP | ECARX + 标准 ACL/bond/profile 相关事件 | 两种后端都可自动连接 | 仍由策略去重 |
| 蓝牙权限 | 仅旧 `BLUETOOTH` | API <=30 增加 `BLUETOOTH_ADMIN`；API 31+ 增加并运行时申请 `BLUETOOTH_CONNECT` | 读取 bonded 与 RFCOMM | API 21 无运行时弹窗 |
| HUD/车辆状态 | 无条件按设置启用 | 仅 GKUI 后端启用 ECARX HUD/E01 数据 | 非 GKUI 无厂商服务 | 有线非 GKUI 也不调用厂商接口 |
| Wi-Fi/AirPlay | MANUAL/WIFI_P2P | 保持 | 本次只替换蓝牙 bootstrap | 不迁移 LocalOnlyHotspot |

## 5. 实施步骤

1. 建立 canonical device、backend、connection、failure 模型和 resolver。
2. 将 ECARX 查询和 GOC stream 封装为 GOC backend，并保留既有重试行为。
3. API 21 适配标准 bonded-device 查询、连接态排序和 RFCOMM 字节流。
4. 将 `CarPlayController` 的硬编码 GOC 建链替换为单次解析后的 backend。
5. validation-only 在报告成功前等待 iAP2 link ready。
6. UI、自动连接和持久化改用 canonical device；补标准广播与权限处理。
7. GOC 修复改用后端及失败类型判断；标准 RFCOMM 失败只给诊断信息。
8. 非 GKUI 禁用 ECARX HUD 和 E01 vehicle status。
9. 完成专项测试、全量测试、Lint、1920x720 UI 检查和 APK 校验。

## 6. 注意事项

- `BluetoothAdapter.getDefaultAdapter()` 可能为空，适配器关闭也必须给出明确状态。
- Android 12+ 缺少 `BLUETOOTH_CONNECT` 时不得调用 bonded-device、name、address
  或 RFCOMM API；先请求权限，再刷新。
- API 21-30 继续使用安装时蓝牙权限，不引入 API 23 运行时位置权限依赖。
- RFCOMM connect 必须在工作线程，并有 15 秒硬超时；关闭必须解阻塞读写线程。
- 设备名称可能为空；显示回退为地址，不伪造名称。
- GOC 与标准蓝牙不能并行连接同一手机，也不能在失败后自动跨栈尝试。
- 不修改 GOC 固件 payload，不修改 `/system`，不接触 MFi 私钥内容。
- 本地 MFi 资产仅从 `.private/auth-assets` 或 `GEEKPLAY_AUTH_ASSETS_DIR` 注入，
  不得加入 Git。

## 7. 回滚方案

- 代码回滚：回退本功能独立提交，恢复到 `9d0b454` 的 GKUI-only 路由。
- 发布回滚：保留并重新安装
  `geekplay-0.2.16-gkui-system-app.apk`；不得覆盖该文件。
- 配置回滚：新实现沿用原 preference key，不需要数据库迁移。
- 车机回滚：本功能不写 `/system`；GOC 一键修复已有独立事务回滚机制。
- 权限回滚：卸载新 APK 或在系统设置撤销“附近设备”权限即可。

## 8. 自动化验收

- [x] resolver：GKUI 系统包优先选择 GOC。
- [x] resolver：普通同名应用不选择 GOC。
- [x] resolver：非 GKUI 且 adapter 可用时选择 Android RFCOMM。
- [x] resolver：无系统包且无 adapter 时返回 unavailable。
- [x] canonical 设备选择在 GOC 与标准列表上行为一致。
- [x] 标准设备发现仅返回有效地址，并优先当前已连接 PHONE_SMART 设备。
- [x] RFCOMM 使用指定 iAP2 UUID，连接成功、超时、失败、关闭均有测试。
- [x] RFCOMM 收发有界，close 可解阻塞 recv，I/O 失败关闭 socket。
- [x] Controller 不直接引用 `GocSppTransport`。
- [x] validation-only 未到 iAP2 ready 时不得报告成功。
- [x] 标准后端失败不进入 GOC 修复。
- [x] 非 GKUI 不创建 `EcarxHudBridge` 或 `E01VehicleStatusProvider`。
- [x] API 21 编译路径不引用未保护的高版本 API。
- [x] `./gradlew test lint` 通过，测试数不低于改动前 350。

## 9. 真机验收

### GKUI / GOC

- [ ] 系统包存在时 UI 显示 GOC 后端，候选来自 ECARX HFP/A2DP 交集。
- [ ] 能建立 `goc_spp`、完成 iAP2、启动热点、AirPlay 并完成 Type-130 接力。
- [ ] GOC UUID 失败时出现一键修复；其他失败不出现。
- [ ] 断开、重连、自动连接与 0.2.16 行为一致。

### Android 5.1 标准蓝牙

- [ ] 无 ECARX 系统包时 UI 显示 Android 标准蓝牙后端。
- [ ] 已配对 iPhone 可见；未配对设备不出现。
- [ ] 选择设备后连接 iAP2 UUID，并完成 Wi-Fi/AirPlay 接力。
- [ ] adapter 关闭、无配对、连接超时分别显示准确错误。
- [ ] 不显示 GOC 修复入口，不调用 ECARX HUD/E01 vehicle status。

### Android 12+

- [ ] 首次启用无线时请求“附近设备”权限。
- [ ] 拒绝权限时无线不启动，并可再次授权后恢复。
- [ ] 已授权时发现、选择、自动连接和 RFCOMM 建链正常。

### UI 与产物

- [x] 1920x720 首页、无线设置页、权限拒绝态无重叠或截断。
- [x] APK 为 `versionCode 27` / `versionName 0.2.17`，v1/v2 签名有效。
- [x] APK 内本地 MFi 两项资产与输入逐字节一致。
- [x] APK 内 GOC payload SHA-256 保持
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。
- [x] `.private/auth-assets` 未被 Git 跟踪。

## 10. 改动前验证记录

- `./gradlew test lint`：通过。
- 基线测试：350/350。
- 基线 Lint：0 error。

## 11. 实现后自动化验证记录

- 功能提交：`f41216e feat(wireless): support GOC and Android Bluetooth backends`
- `./gradlew test lint`：通过。
- 单元测试：371/371，failure=0，error=0。
- Lint：
  - shared：0 error，11 个既有 warning。
  - common：0 error，107 个 warning。
  - mobile：0 error，3 个既有 warning。
- API 边界：
  - `minSdk 21` 保持不变，Lint 无 `NewApi` error。
  - Robolectric API 23 验证旧蓝牙权限模型下 adapter on/off。
  - Robolectric API 31 验证 `BLUETOOTH_CONNECT` 拒绝态。
  - Robolectric 4.17 不提供 API 22 runtime jar，因此未声称 API 22 模拟器实跑。
- UI 截图：
  - `common/build/reports/connection-android-rfcomm.png`
  - `common/build/reports/connection-android-rfcomm-permission.png`
  - `common/build/reports/wireless-devices-robolectric.png`
- 静态边界：
  - `CarPlayController` 不再直接引用 `GocSppTransport`。
  - Git 未跟踪 `.private/auth-assets`、`.pk8` 或 `.p7b`。

## 12. APK 产物

- 文件：`geekplay-0.2.17-dual-bluetooth.apk`
- 大小：8,849,436 bytes
- SHA-256：`231f1449925e66f6626013d05a3836bf688ccbf9327eab216e49962fd459544f`
- Manifest：`com.shihab.geekplay`，`versionCode 27`，`versionName 0.2.17`，
  `minSdk 21`，`targetSdk 37`
- 权限：`BLUETOOTH`/`BLUETOOTH_ADMIN` 截止 API 30，API 31+ 使用
  `BLUETOOTH_CONNECT`
- 签名：v1=true、v2=true、单一 Android Debug signer
- 本地 MFi：APK 内 `identity.pk8`、`certificate.p7b` 与
  `.private/auth-assets` 逐字节一致
- GOC payload SHA-256：
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`
- DEX：iAP2 UUID、Android RFCOMM、GOC typed failure 和 iAP2 ready 超时文案均位于
  `classes2.dex`
