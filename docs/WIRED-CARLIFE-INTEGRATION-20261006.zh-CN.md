# 有线 CarLife 集成设计与操作手册

## 1. 任务边界

目标分支与基线：

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 基线提交：`03f79c7b12fa54b356786037d264620bb3eac5ca`
- 不纳入本次变更：
  - `docs/GEELY-E01-AUDIO.md`
  - `docs/GEELY-E01-DISPLAYS.md`

本次只增加有线 CarLife，不修改无线 CarPlay、MFi、GKUI SoftAP、GOC、GPS 和现有音频路由配置。

设置页最终提供四个选择：

1. 自动识别
2. 仅 CarPlay
3. 仅 ICCOA
4. 仅 CarLife

这里的“三种有线协议”是 CarPlay、ICCOA、CarLife；“自动识别”是独立的路由策略，不是第四种协议。

## 2. 输入、输出与数据流

### 2.1 输入

- USB attach/detach 与权限广播。
- USB VID/PID、制造商/产品描述符和接口类型。
- 持久化字段 `xcertplay_airplay/wired_projection_mode`。
- CarLife 手机端发送的协议版本、设备信息、鉴权结果、H.264、PCM/TTS/VR 音频和触控状态。

### 2.2 输出

- 路由到 `CarPlayHostActivity`、`AndroidLinkHostActivity` 或新增的 CarLife Host。
- CarLife 视频通过 SDK 的 H.264 `MediaCodec` 接收端显示。
- 触控通过 CarLife channel 6 回传。
- 媒体、导航/TTS 和语音音频通过 SDK channel 3/4/5 播放。
- 连接页显示阶段、稳定错误码、脱敏错误详情和重试按钮。

### 2.3 数据流

```text
USB_DEVICE_ATTACHED
  -> UsbProjectionRouterActivity
  -> 模式 + 设备分类
     -> Apple                         -> CarPlay
     -> AUTO + Huawei/Honor           -> CarLife
     -> AUTO + 现有受支持 Android VID -> ICCOA
     -> CARLIFE_ONLY + 非 Apple 手机  -> CarLife
  -> CarLife Host
  -> 校验并加载隔离的 CarLife SDK DEX
  -> USB permission -> AOA 51/52/53 -> Google accessory re-enumeration
  -> 协议版本 -> 统计/设备信息 -> 手机端鉴权 -> 心跳
  -> 视频参数 -> H.264/PCM -> 画面和音频
  <- channel 6 touch
```

## 3. 路由语义

| 模式 | Apple | Huawei/Honor | 现有 ICCOA Android VID | 其他非 Apple |
|---|---|---|---|---|
| 自动识别 | CarPlay | CarLife | ICCOA | 静默忽略 |
| 仅 CarPlay | CarPlay | 忽略 | 忽略 | 忽略 |
| 仅 ICCOA | 忽略 | 保持现有支持边界 | ICCOA | 静默忽略 |
| 仅 CarLife | 忽略 | CarLife | CarLife | 尝试 CarLife |

补充规则：

- Huawei VID：`0x12d1`。
- Honor VID：`0x339b`；旧 Honor 也可能使用 `0x12d1`。
- 描述符包含 `HUAWEI` 或 `HONOR` 时也判为 Huawei/Honor。
- AOA 描述符 `Baidu`/`CarLife` 归 CarLife，`ICCOA`/`CarLink` 归 ICCOA。
- “仅 CarLife”排除 Apple 和明确的单接口 U 盘
  `class/subclass/protocol = 8/6/80`，与参考实现一致。
- 自动模式不把未知 USB 外设扩大为 ICCOA，避免 U 盘、Hub、诊断设备误启动。

## 4. 参考实现证据

参考 APK：

- 文件：`/Users/bytedance/Downloads/carlife+车机版4.0.apk`
- 包名：`com.baidu.carlifevehiclef`
- 版本：`4.0.0 (16)`
- APK SHA-256：
  `1701f8514c465b14ab057c0abb490bce007b014a269f15ebab3947465143891e`
- `classes.dex` SHA-256：
  `2460b2e89736953ed8d61982fb1adfb6090b26b1a025d646081b58a6d2a63abb`
- SDK 日志版本：`2.1.8`
- 无原生 `.so`，协议实现位于单个 DEX。

静态分析目录：

- JADX：`/tmp/WirelessDiPlay_carlife4_analysis_20261006/jadx`
- apktool：`/tmp/WirelessDiPlay_carlife4_analysis_20261006/apktool`

关键证据：

| 结论 | 代码位置 |
|---|---|
| SDK 初始化参数与协议版本 4 | `VehicleApplication.java:116-191` |
| AOA 身份为 Baidu/CarLife | `C0832d.java:45-79` |
| 非 Apple 扫描及 U 盘排除 | `RunnableC0831c.java:107-134,344-375` |
| USB 外层 8 字节帧、channel 1..7 | `C0830b.java:54-150` |
| 版本、设备信息、鉴权、5 秒心跳 | `C0820c.java:55-188` |
| H.264 参数、启动和数据服务 | `C0814b.java:56-213` |
| H.264 `MediaCodec` 解码 | `C0813a.java:50-175` |
| channel 6 触控 | `RemoteDisplayGLView.java:220-282` |
| channel 3/4/5 音频 | `C0815a.java`、`C0816b.java`、`C0817c.java` |
| 连接异常类型 1/2/3 | `CarlifeActivity.java:529-581` |
| 参考连接页超时与错误文案 | `ViewOnClickListenerC0919p.java:89-255` |

参考 `assets/bdcf` 的 OEM channel 是 `20352101`。示例初始化时的
`20029999` 会在参考 Activity 完成配置读取后被覆盖；集成层必须直接使用
`20352101`，不能保留示例占位值。

Honor 新设备 VID `0x339b` 的公开硬件 ID 证据：

- <https://treexy.com/products/driver-fusion/database/ports-com-lpt-serial/honor/ctrl-swtich-to-diag-port-usb-device/>

## 5. 实现边界

### 5.1 推荐方案

使用参考 APK 中哈希锁定的 CarLife SDK 2.1.8 DEX 作为隔离协议引擎：

- 只复用 USB/AOA、协议握手、鉴权、Protobuf、H.264/音频和触控实现。
- 不复用参考 App 的 Activity、Fragment、设置页、升级器或 FileProvider。
- GeekPlay 自己负责路由、会话互斥、连接页、错误码、重试和诊断日志。
- 启动前校验 DEX SHA-256，不允许静默替换。
- DEX 复制到私有 code-cache 后设为只读，再由 `DexClassLoader` 加载。

原因：

- CarLife 鉴权和服务 ID 是私有协议，精简重写会引入无法用单元测试证明的兼容风险。
- 原 SDK 无 `.so`，可被隔离加载。
- 参考 SDK 已覆盖协议版本 4、心跳、媒体、触控和错误上报。

### 5.2 不采用的方案

- 不把完整参考 APK 当作独立 App 启动：连接 UI 和错误体验无法统一。
- 不把反编译后的 AndroidX、示例 App 和混淆源码整体复制进仓库。
- 不在缺少手机抓包的前提下自行重写鉴权和全部服务 ID。

### 5.3 发布注意事项

DEX 来自用户提供的第三方 APK。发布到私人测试环境前需确认该二进制的分发授权；
若不能分发，代码可保留适配层，但正式 APK 必须移除该资产并显示
`CL-002 CarLife SDK unavailable`，不能伪装为已支持。

## 6. 变更矩阵

| 对象 | 变更前 | 变更后 | 原因 | 影响 |
|---|---|---|---|---|
| `WiredProjectionMode` | `BOTH/CARPLAY_ONLY/ICCOA_ONLY` | 增加 `CARLIFE_ONLY` | 增加显式 CarLife | 旧 `BOTH` 值继续表示自动 |
| `UsbProjectionTarget` | CarPlay/ICCOA/None | 增加 CarLife | 路由需要独立目标 | 所有 `when` 必须穷举 |
| Huawei VID | 未识别 | `0x12d1 -> CarLife`（AUTO） | 目标要求 | 自动模式改变 |
| Honor VID | 未识别 | `0x339b -> CarLife`（AUTO） | 目标要求 | 自动模式改变 |
| 未知 Android | 静默 | AUTO 仍静默；CarLife-only 尝试 | 控制误识别 | 显式模式扩大覆盖 |
| AOA 描述符 | 只识别 ICCOA | 同时区分 ICCOA/CarLife | 重枚举归属 | 防止协议串线 |
| USB filter | Apple + 5 个 Android VID | 增加 Huawei/Honor，并覆盖显式 CarLife 候选 | 接收未知手机 attach | Router 必须静默过滤外设 |
| Host UI | CarPlay/ICCOA | 增加相同结构的 CarLife 页 | 体验一致 | 新增阶段和错误码 |
| 会话互斥 | CarPlay 可停止 ICCOA | 三种 Host 相互排他 | 防止同时占 USB/音频 | 切换时释放旧链路 |
| APK 资产 | 无 CarLife SDK | 固定 DEX + 必要 PCM | 复用已验证协议栈 | APK 约增加 2.6 MiB |
| 版本 | `0.2.60` | 下一版本 `0.2.61` | 单独发布 | 与 ICCOA 提交隔离 |

## 7. 人工操作单

### 7.1 二进制提取

| 字段 | 目标值 |
|---|---|
| 来源 | `/Users/bytedance/Downloads/carlife+车机版4.0.apk` |
| 来源 APK SHA-256 | `1701f851...891e` |
| ZIP 条目 | `classes.dex` |
| 目标路径 | `mobile/src/main/assets/carlife/carlife-sdk-2.1.8.dex` |
| 目标 SHA-256 | `2460b2e8...3abb` |
| 附加资产 | ZIP 条目 `assets/bdspeech_recognition_start.pcm` |
| 附加资产目标 | `mobile/src/main/assets/bdspeech_recognition_start.pcm` |

验证方式：

```bash
shasum -a 256 /Users/bytedance/Downloads/carlife+车机版4.0.apk
shasum -a 256 mobile/src/main/assets/carlife/carlife-sdk-2.1.8.dex
```

### 7.2 运行时固定参数

| 字段名 | 目标值 |
|---|---|
| `channel` | `20352101` |
| `cuid` | `12345678`（参考 SDK 的非设备身份占位值） |
| `USB_MTU` | `16384` |
| `I_FRAME_INTERVAL` | `300` |
| `CONNECT_TYPE` | `2`（AOA） |
| `CONFIG_USE_ASYNC_USB_MODE` | `false` |
| `VEHICLE_PROTOCOL_VERSION` | `4` |
| 显示上限 | `1920x1080 @ 30 fps` |
| `CONFIG_CONTENT_ENCRYPTION` | `false`（与参考 APK 一致） |

本次无 TCC、Viking、Monad 或服务端配置变更。

## 8. 实施步骤

1. 增加模式、目标与纯函数路由矩阵测试。
2. 扩展 USB filter、Huawei/Honor 和 CarLife AOA 描述符识别。
3. 加入哈希锁定的 DEX/PCM 资产及构建期校验任务。
4. 实现隔离 SDK loader 和反射适配层。
5. 实现 CarLife controller、阶段状态、超时、错误映射和重试。
6. 新增与 ICCOA 同布局规范的 CarLife Host 页面。
7. 补齐 CarPlay/ICCOA/CarLife 会话互斥。
8. 更新中英文设置、状态和错误文案。
9. 执行单元测试、lint、debug/release 构建、APK 内容与签名校验。
10. 在实车窗口按完整清单验证三类手机和异常路径。

## 9. 注意事项

- AOA 切换会让手机重新枚举成 Google VID `0x18d1`，不能只按初始 VID 路由。
- CarLife 和 ICCOA 都使用 AOA，必须按描述符和“预期中的转换”区分归属。
- 原 SDK 动态 Receiver 使用旧式 `registerReceiver`；Android 13+ 需要适配层验证，
  E01 Android 5.1 不受该限制。
- SDK 同步 USB 模式使用无限 bulk timeout；关闭时必须先关闭
  `UsbDeviceConnection`，再等待线程退出，不能在主线程阻塞。
- 连接阶段不能记录序列号、USB bus path、手机名或完整描述符。
- 媒体首帧前保持连接页，首帧后才隐藏状态层。
- 任何 DEX 哈希不匹配都必须失败并显示明确错误，不能继续加载。

## 10. 回滚方案

### 10.1 代码回滚

- CarLife 使用独立提交，不与 `03f79c7` 的 ICCOA 修复混合。
- 回滚该单一提交即可恢复 `0.2.60`：

```bash
git revert <carlife-integration-commit>
```

### 10.2 运行时回滚

- 设置改回“仅 CarPlay”或“仅 ICCOA”即可停止新 CarLife 尝试。
- 删除 `CARLIFE_ONLY` 后，未知持久化值由现有解析逻辑回退到自动模式。
- 移除 DEX/PCM 资产和 CarLife Activity 后，不影响现有 CarPlay/ICCOA 路径。

### 10.3 故障停止条件

以下任一情况出现即停止发布，不进入实车写入：

- DEX 或来源 APK 哈希不一致。
- 全量测试或 lint 失败。
- CarLife 关闭后 USB/音频资源未释放。
- Apple 在任意模式被错误路由到 CarLife。
- AUTO 下非 Huawei/Honor 的现有 ICCOA 手机被改走 CarLife。

## 11. 验收清单

### 11.1 静态与单元测试

- [x] 旧 `BOTH` 持久化值仍解析为自动识别。
- [x] 四种模式的 Apple/Huawei/Honor/OPPO/未知设备矩阵全覆盖。
- [x] Huawei `0x12d1`、Honor `0x339b` 和描述符回退均有测试。
- [x] CarLife AOA 与 ICCOA AOA 描述符不会串线。
- [x] 单接口 U 盘在 CarLife-only 下静默忽略。
- [x] DEX 哈希错误产生 `CL-002`，且不会调用 `DexClassLoader`。
- [x] 错误详情经过脱敏和长度限制。
- [x] 三种 Host 会话互斥测试通过。
- [x] 全量 `test` 与 `lintRelease` 通过。

### 11.2 APK 验证

- [x] APK 只包含一份目标 CarLife DEX 资产。
- [x] DEX SHA-256 为 `2460b2e8...3abb`。
- [x] APK 未引入参考 App 的 Activity、Provider 和升级权限。
- [x] `minSdk=21` 未改变。
- [x] 正式 APK 签名与当前 GeekPlay 发布证书一致。

### 11.3 实车全量矩阵

- [ ] AUTO + iPhone：只进入 CarPlay。
- [ ] AUTO + Huawei：只进入 CarLife。
- [ ] AUTO + Honor 新 VID：只进入 CarLife。
- [ ] AUTO + OPPO/Xiaomi/OnePlus/vivo：仍进入 ICCOA。
- [ ] CarLife-only + 上述任一 Android：只尝试 CarLife。
- [ ] CarLife-only + iPhone：不启动 CarLife。
- [ ] CarLife-only + U 盘：不弹连接失败页。
- [ ] CarPlay-only/ICCOA-only 的原行为不回归。
- [ ] AOA 重枚举后不同时启动 ICCOA 和 CarLife。
- [ ] 首次 USB 权限允许、拒绝、重新插拔均有明确状态。
- [ ] 未安装/未启动手机 CarLife 时 30 秒内显示可重试错误。
- [ ] 协议版本不兼容、鉴权失败、手机不支持、投屏权限拒绝分别显示不同错误码。
- [ ] H.264 首帧、连续播放、横竖屏比例和触控坐标正确。
- [ ] 媒体、导航/TTS 音频可听，断开后 AudioTrack 全部释放。
- [ ] 拔线、心跳超时、Activity 返回、协议切换后 USB 可被下一协议重新占用。
- [ ] 连续连接/断开 10 次无残留前台页、线程或 USB 独占。

## 12. 预期错误码

| 错误码 | 含义 | 可重试 |
|---|---|---|
| `CL-001` | SDK 资产缺失 | 否 |
| `CL-002` | SDK 完整性校验失败 | 否 |
| `CL-003` | SDK 加载/初始化失败 | 否 |
| `CL-101` | USB 权限未授予 | 是 |
| `CL-102` | 手机不支持 AOA | 是 |
| `CL-103` | AOA 重枚举超时 | 是 |
| `CL-201` | 协议握手超时/手机端未启动 | 是 |
| `CL-202` | CarLife 协议版本不兼容 | 否 |
| `CL-203` | CarLife 鉴权失败 | 否 |
| `CL-204` | 手机不支持 CarLife | 否 |
| `CL-205` | 手机投屏权限未允许 | 是 |
| `CL-301` | USB 已断开 | 是 |
| `CL-302` | 心跳超时 | 是 |
| `CL-401` | 视频或音频启动失败 | 是 |
| `CL-900` | 未分类内部错误 | 是 |

## 13. 本轮验证记录

日期：2026-10-06。

- `./gradlew test`：
  - `common` 239 项通过。
  - `shared` 340 项通过。
  - 合计 579 项，0 failure，0 error。
- `./gradlew lintRelease`：通过。
- 连接页截图：
  - `1920x720` 设置页四模式选择器。
  - `1920x720` CarLife 错误页。
  - `800x480` CarLife 错误页，品牌、错误详情、阶段和按钮均完整可见。
- API 30 ARM64 模拟器运行时 smoke：
  - DEX 从 APK asset 复制到私有 code-cache。
  - 文件权限为只读 `-r--------`。
  - 复制后 SHA-256 仍为 `2460b2e8...3abb`。
  - SDK 引擎、22 个 handler、反射代理和
    `com.baidu.carlife.sdk.receiver.view.RemoteDisplayGLView` 创建成功。
  - Activity 返回后代理移除、Surface 清空、AOA transport 终止，无崩溃。
- 正式 APK：
  - 文件：`geekplay-0.2.61-wired-carlife.apk`
  - SHA-256：
    `811220277799081518f7aa2e04fc46eeacd18513a46b4051e1223d1e632b3190`
  - 包：`com.shihab.geekplay`
  - `versionCode=71`，`versionName=0.2.61`，`minSdk=21`，`targetSdk=37`
  - v1/v2 签名通过。
  - 证书 SHA-256：
    `c963d635b0cbad92a64aa2ef79734d4c2a4c3a506dc32d6ccbe2da509552b6c8`

模拟器没有真实 USB 手机，不能证明 AOA、手机端鉴权、H.264/音频流和触控的
端到端结果。第 11.3 节必须在 E01 实车窗口逐项执行后再勾选。
