# 原生有线 CarLife 协议骨架与 USB 建链手册

## 1. 基线与边界

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 启动基线：`89184d51000038cccea739d9f0f3411d8958a100`
- 官方参考：
  `674809/carlife@f9522db31a5244b89a2f3f555b2e0ad882b48674`
  （与 `ApolloAuto/CarLife` 同提交，Apache-2.0）
- 行为交叉验证：
  `aa112901/CarProjection@b1ae81117e4baaf809d594fd11af25a0534051fa`
  （无许可证，只核对报文，不复制代码）

本阶段只完成：

1. AOA 模式切换与附件重枚举。
2. USB bulk 双向字节流。
3. CarLife 双层帧、最小 protobuf 消息和 v4.0 握手。
4. 心跳发送及收到首个视频包的状态证明。

本阶段不包含 H.264 解码、音频、麦克风、触控、方控和原生无线媒体会话。
无线入口会返回明确的 `CL-105`，不会回退旧 SDK。

## 2. 数据流

```text
USB_DEVICE_ATTACHED
  -> UsbProjectionRouterActivity
  -> CarLifeHostActivity
  -> USB permission
  -> 普通 Android USB 设备
       -> AOA GET_PROTOCOL(51)
       -> SEND_IDENT(52), index 0..5
       -> START_ACCESSORY(53)
       -> 等待 detach/attach 重枚举
  -> 18d1:2d00..2d05 附件设备
       -> 按 type=BULK + direction 查找 endpoint
       -> claim interface
       -> CarLife 外层帧 + 内层消息帧
       -> v4.0 握手
       -> 每秒视频通道心跳
       -> 收到 0x00020001 首视频包
       -> 状态 Running
```

## 3. 协议约束

### 3.1 AOA 人工核对值

| 字段 | 目标值 |
|---|---|
| `GET_PROTOCOL` | request `51`, vendor IN |
| `SEND_IDENT` | request `52`, vendor OUT |
| `START_ACCESSORY` | request `53`, vendor OUT |
| identity 0 | `Baidu` |
| identity 1 | `CarLife` |
| identity 2 | `Baidu CarLife` |
| identity 3 | `1.0.0` |
| identity 4 | `http://carlife.baidu.com/` |
| identity 5 | `0720SerialNo.` |
| accessory VID | `0x18d1` |
| accessory PID | `0x2d00..0x2d05` |

### 3.2 帧格式

- 外层头：8 字节大端，`channel:u32 + bodyLength:u32`。
- 命令/触控通道（1/6）：8 字节内层头，
  `payloadLength:u16 + reserved:u16 + service:u32`。
- 其他通道：12 字节内层头，
  `payloadLength:u32 + timestamp:u32 + service:u32`。
- 支持通道 `1..7`，单帧 body 上限 `64 MiB`。
- USB 读取允许任意分片或合包，不能假设一次 bulk read 等于一帧。

### 3.3 最小握手

| 顺序 | 方向 | service | 内容/结果 |
|---|---|---:|---|
| 1 | HU -> MD | `98305` | protocol `4.0` |
| 2 | MD -> HU | `65538` | `matchStatus=1` |
| 3 | HU -> MD | `98343` | statistics |
| 4 | HU -> MD | `98307` | head-unit device info |
| 5 | HU -> MD | `98311` | `1920x720@30` 上限内的视频初始化 |
| 6 | MD -> HU | `65540` | phone device info |
| 7 | MD -> HU | `65611` | authentication result `true` |
| 8 | MD -> HU | `65544` | video init done |
| 9 | HU -> MD | `98313` | video start |
| 10 | MD -> HU | `131073` | 首视频包，状态进入 `Running` |

视频通道 `131074` 为空 payload 心跳，每秒发送一次。

## 4. 变更矩阵

| 对象 | 变更前 | 变更后 | 原因 | 影响 |
|---|---|---|---|---|
| 运行时 | DEX + `DexClassLoader` | 纯 Kotlin 原生会话 | 移除旧 SDK | 不再执行外部 DEX |
| AOA | SDK 内部切换 | 控制器显式 51/52/53 | 生命周期可测 | 重枚举边界可追踪 |
| USB endpoint | SDK 私有实现 | 按 bulk 类型和方向发现 | 避免硬编码下标 | 兼容 endpoint 顺序变化 |
| 帧读取 | SDK 私有实现 | 分片/合包安全 reader | USB read 无消息边界 | 防止短读错帧 |
| protobuf | SDK 生成类 | 最小结构化 wire codec | 不引入旧运行时 | 只覆盖首阶段消息 |
| 画面 | SDK `GLSurfaceView` | 黑色占位 View | 本阶段不解码 | 首视频只证明链路 |
| 无线 | SDK type 5/9 | `CL-105` 明确未实现 | USB first | 无旧 SDK 回退 |
| APK 资产 | DEX + PCM | 全部删除 | 无使用且授权不明 | APK 不含旧二进制 |

## 5. 注意事项

- AOA 切换成功后旧 USB 设备 detach 是正常事件，不能立即报物理拔线。
- 只有重枚举后的附件设备才能创建 `NativeCarLifeSession`。
- endpoint 必须同时满足 `USB_ENDPOINT_XFER_BULK` 和正确方向。
- `bulkTransfer` 可能短写；发送端必须循环直到整帧写完。
- 首视频包不等于可显示画面，本阶段不得将黑色占位 View 视为解码成功。
- 日志不得记录 USB 序列号、bus path、手机名或完整设备标识。
- 实车测试窗口结束后必须拔线并确认会话线程与 USB interface 已释放。

## 6. 回滚方案

本轮提交后使用：

```bash
git revert <native-carlife-usb-commit>
```

若只需停用实车测试，可在设置中改为“仅 CarPlay”；不需要恢复 DEX。回滚前保留
本轮 USB 日志和 APK SHA-256，避免混淆协议版本。

## 7. 自动化验收

- [x] v4.0 protocol frame 与黄金字节一致。
- [x] 命令/视频两类内层头编码一致。
- [x] 分片和合包读取均能恢复完整帧。
- [x] `64 MiB` 超限在分配 body 前拒绝。
- [x] protobuf 必填字段、未知字段和截断输入有测试。
- [x] 三个手机能力应答可乱序到达，视频不会提前启动。
- [x] 首视频事件只报告一次。
- [x] USB endpoint 不依赖下标。
- [x] 普通手机只执行 AOA 切换，不提前创建协议会话。
- [x] 旧 DEX、PCM、`DexClassLoader` 和校验任务已删除。
- [x] 全量 `test`、`lintRelease`、debug APK 构建通过。
- [x] APK 内容扫描确认无旧 DEX/PCM。

### 7.1 验证记录

- 日期：2026-10-06。
- `./gradlew test`：568 项，0 skipped，0 failure，0 error。
- `./gradlew lintRelease`：通过。
- `./gradlew :mobile:assembleDebug`：通过。
- APK：
  `geekplay-0.2.71-native-carlife-usb.apk`。
- APK SHA-256：
  `d17d4eed0e65479867fb1c46482f52beb06d383a6dc4280eb57261f07aa4316b`。
- 包元数据：
  `versionCode=81`、`versionName=0.2.71`、`minSdk=21`、`targetSdk=37`。
- APK 资产：
  `e01-goc/gocsdk-spp-unified-v3` 与本地 `offline-mfi`，无 CarLife DEX/PCM。
- 全部 `classes*.dex` 扫描：
  无 `CarLifeSdk`、`ReflectiveCarLife`、`DexClassLoader` 或旧资产名；
  `NativeCarLifeSession` 与 `CarLifeFrameCodec` 位于 `classes2.dex`。
- `1920x720` Robolectric 截图：
  `common/build/reports/carlife-native-protocol-failure.png`，无截断或重叠。
- 正式 release APK：未构建；当前环境未提供 release keystore。体积核对使用
  Android debug key 临时签名的 release variant，不可作为正式交付包。

## 8. E01 实车人工单

### 8.1 前置条件

- [ ] 安装本轮 APK，记录文件名和 SHA-256。
- [ ] 有线模式选择“仅 CarLife”。
- [ ] 手机解锁并打开 CarLife。
- [ ] 准备可传数据的 USB 线。
- [ ] 清空旧日志，记录测试手机型号、Android/CarLife 版本。

抓取协议日志：

```bash
adb logcat -c
adb logcat -v threadtime NativeCarLife:I '*:S'
```

日志只包含 AOA 版本、interface/endpoint、channel/service、payload 长度和首视频事件。
不得在日志中补充 USB 序列号或手机标识。

### 8.2 AOA 与握手

- [ ] 首次枚举 VID/PID 为手机原始 USB 身份。
- [ ] 日志出现 AOA 切换开始，无 `CL-102`。
- [ ] 30 秒内重枚举为 `18d1:2d00..2d05`。
- [ ] 附件 interface 成功 claim，bulk IN/OUT 地址已记录。
- [ ] 收到 `65538(matchStatus=1)`。
- [ ] 发出 `98343`、`98307`、`98311`。
- [ ] 收到 `65540`、`65611(true)`、`65544`。
- [ ] 发出 `98313`。
- [ ] 每秒持续发送 `131074` 心跳。
- [ ] 收到首个 `131073`，UI 进入 Running。

### 8.3 负向与资源释放

- [ ] 拒绝 USB 权限显示 `CL-101`。
- [ ] 手机不支持 AOA 显示 `CL-102`。
- [ ] 不重枚举显示 `CL-103`。
- [ ] 不返回版本匹配显示 `CL-201`。
- [ ] `matchStatus!=1` 显示 `CL-202`。
- [ ] 鉴权 false 显示 `CL-203`。
- [ ] 已建立但无首视频显示 `CL-401`。
- [ ] 拔线显示 `CL-301`，USB interface 和线程均释放。
- [ ] 连续连接 10 次，无卡死、残留会话或错误路由。

## 9. 后续阶段

首视频证明通过后再拆分实施：

1. H.264 NAL 解析、MediaCodec surface 解码和尺寸切换。
2. media/TTS/VR 三路音频格式协商与 AudioTrack 路由。
3. 麦克风上行与音频焦点。
4. 触控坐标映射和车机按键。
5. 原生无线 CarLife transport。
