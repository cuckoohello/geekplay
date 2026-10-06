# 几何 E01 三屏系统：HUD、仪表盘与车机屏幕

状态：2026-10-03

## 1. 范围与基线

本文汇总几何 E01 / GE13 平台三块显示设备的边界、GeekPlay 当前实现、固件证据、
可扩展数据源和真车验证方法。

| 项目 | 值 |
| --- | --- |
| 仓库 | `/Users/bytedance/Projects/WirelessDiPlay` |
| 分支 | `feat/e01-wireless-on-7b3667c` |
| 分析基线 | `ca0998de9cef61ef32f210ea423cf21fef9000cc` |
| 远端 `origin/main` | `45563135a3d05a17315a84f57434fdb5dfa43a5f` |
| 目标平台 | Geely E01 / GE13QJ / Android 5.1 / API 22 |
| 固件目录 | `/Users/bytedance/Projects/xcertplay/upgrade_unpack/GE13` |
| 高德实车样本 | `Auto_9.1.0.600087_release_signed.apk` |
| 高德样本 SHA-256 | `2418635818cd3e3294cfaa66a1fcb2d94d3a903dee81956e399a960e67f07d9f` |

本文只描述已经找到的能力和验证方案，不修改仪表 MCU、车辆配置、系统分区或
GeekPlay 业务代码。

## 2. 三块显示设备的边界

E01 共有三块独立的显示设备，不能把 HUD 和仪表盘视为同一个目标。

| 显示设备 | 启动主体 | Android 启动前 | 已知车机入口 | 当前结论 |
| --- | --- | --- | --- | --- |
| 车机主屏 | Android 车机 SoC | 不可用 | `display 0`、`fb0` | GeekPlay 主界面和 CarPlay 视频 |
| 仪表盘 IPK | 独立仪表 ECU | 可工作 | 方控焦点、DIM、`fb2`、候选 IPK 网络 | 不是普通 Android 第二屏 |
| HUD | 独立 HUD/车辆显示链 | 可随车辆系统工作 | 高德兼容广播、RPC `1886/1898` | GeekPlay 已实现导航字段输出 |

基本拓扑：

```text
                           +----------------------+
                           | Android 车机主屏     |
iPhone -- CarPlay -------->| display 0 / fb0      |
   |                       +----------------------+
   |
   | iAP2 0x5201/0x5202
   v
GeekPlay RouteGuidance
   |
   +-- 高德兼容导航广播 --> Extraservice --> RPC 1886/1898 --> HUD
   |
   +-- 候选 DIM/IPK 数据 -----------------------------> 仪表原生页面

Android fb0 -- 厂测复制 --> fb2 -- 仪表输入切换 ------------> 仪表像素画面

方控 Menu --> MCU 键值 --> WORK_MODE / RPC 1887 ------------> 车机/仪表控制权
```

## 3. 证据等级

| 等级 | 定义 |
| --- | --- |
| L4 | 已有实车日志或实车显示结果 |
| L3 | 固件中存在完整调用链，但尚未在当前车上验证 |
| L2 | 存在接口或通用车型代码，GE13 是否启用未知 |
| L1 | 仅有字符串、资源或命名线索 |

重要原则：

- 固件里存在接口，不等于 GE13 生产环境一定启用。
- 广播或 RPC 调用成功，不等于物理屏幕已经显示。
- 不使用合成值填充安全相关字段。
- 未找到恢复命令的写入路径，不进入真车写入阶段。

## 4. HUD

### 4.1 GeekPlay 当前实现

GeekPlay 已经实现 HUD 导航主链，且 `hudEnabled` 默认开启：

```text
iPhone iAP2 0x5201 / 0x5202
  -> RouteGuidanceState
  -> AmapNavigationInfo
  -> AUTONAVI_STANDARD_BROADCAST_SEND
  -> Extraservice AutoNaviReceiver
  -> AutoNaviRpc.setHud_E01
  -> RPC 1886 / 1898
  -> HUD
```

核心代码：

- `shared/src/main/java/com/shilapi/xcertplay/hud/RouteGuidanceState.kt`
- `shared/src/main/java/com/shilapi/xcertplay/hud/AmapHudBroadcastBridge.kt`
- `shared/src/main/java/com/shilapi/xcertplay/orchestration/CarPlayController.kt`
- `common/src/main/java/com/shilapi/xcertplay/AirPlayPersistence.kt`

当前已输出：

| 信息 | GeekPlay 状态 | 输入来源 |
| --- | --- | --- |
| 导航开始、结束 | 已实现 | iAP2 路线状态 |
| 到达提示 | 已实现 | iAP2 到达状态 |
| 转向图标 | 已实现 | `CPManeuverType 0..53` |
| 环岛出口 | 已实现 | CarPlay maneuver 类型 |
| 下一道路名 | 已实现 | `0x5202` |
| 距下一路口距离 | 已实现 | `0x5201` |
| 剩余路线距离 | 已实现 | `0x5201` |
| 剩余时间 | 已发送；E01 HUD 是否消费待实车确认 | `0x5201` |
| 超时、断连清理 | 已实现 | GeekPlay 状态机 |

当前仍发送占位值或未发送：

| 高德字段 | 当前值 | GE13 能力 | 缺口 |
| --- | --- | --- | --- |
| `CAR_DIRECTION` | `-1` | 支持 | 当前 CarPlay 导航帧没有车辆航向 |
| `SEG_REMAIN_TIME` | `-1` | 部分支持 | 没有可靠的路口剩余时间 |
| `ROAD_TYPE` | `-1` | 支持 | 当前 iAP2 未提供 |
| `LIMITED_SPEED` | `-1` | E01 HUD 使用有限 | 当前 iAP2 未提供 |
| `CAMERA_DIST` | `-1` | 支持 | 当前 iAP2 未提供 |
| `CAMERA_TYPE` | `-1` | 支持 | 当前 iAP2 未提供 |
| `CAMERA_SPEED` | 未发送 | 支持 | 当前 iAP2 未提供 |
| `SAPA_DIST` | `-1` | 支持 | 当前 iAP2 未提供 |
| `SAPA_TYPE` | `-1` | 支持 | 当前 iAP2 未提供 |
| `SAPA_NAME` | 空字符串 | E01 路径基本不消费 | 当前 iAP2 未提供 |
| 车道级引导 | 未发送 | 新版 DIM 模型支持 | 当前高德广播路径不支持 |

### 4.2 Apple/CarPlay 数据边界

当前 `RouteGuidanceState` 从 `0x5201` 解析：

- 路线状态；
- 当前道路名；
- 到达时间；
- 剩余时间；
- 剩余距离；
- 距当前 maneuver 的距离；
- maneuver 索引列表。

从 `0x5202` 解析：

- maneuver 索引；
- maneuver 类型；
- maneuver 后道路名；
- 左右行驶方向。

当前固件、抓包和 CarPlay SDK 类型中没有发现以下结构化字段：

- 固定或移动摄像头；
- 摄像头距离和限速；
- 当前道路法定限速；
- 服务区类型、名称和距离。

因此不能仅靠现有 `0x5201/0x5202` 补齐这些信息，也不能从导航画面或播报文本中
猜测后写入 HUD。

### 4.3 原生高德真实数据源

高德导航引擎生成 `GuideInfoProtocolData` 后，通过
`AUTONAVI_STANDARD_BROADCAST_SEND`、AIDL 和 JSON AIDL 分发。

`KEY_TYPE=10001` 包含：

```text
CAMERA_DIST
CAMERA_TYPE
CAMERA_SPEED
CAMERA_INDEX
LIMITED_SPEED
SAPA_DIST
SAPA_TYPE
SAPA_NAME
NEXT_SAPA_DIST
NEXT_SAPA_TYPE
NEXT_SAPA_NAME
```

高德还单独输出区间测速：

```text
KEY_TYPE=12110
STATE
SLAT / SLON
DLAT / DLON
CAMERA_TYPE
LIMITED_SPEED
AVERAGE_SPEED
START_DISTANCE
END_DISTANCE
INTERVAL_DISTANCE
```

可访问入口：

| 入口 | 方向 | 作用 | 当前证据 |
| --- | --- | --- | --- |
| `AUTONAVI_STANDARD_BROADCAST_SEND` | 高德到客户端 | 持续 GuideInfo | L4，实车已收到真实 `10001` |
| `ProtocolService` | 双向 AIDL | 请求及订阅模型 | L3 |
| `JsonProtocolService` | 双向 JSON AIDL | 避免直接依赖 Parcelable 类 | L3 |
| `30407 RequestGuideInfoModel` | 客户端到高德 | 读取最近 GuideInfo | L3 |
| `80099 ReqGuideInfoOutputModel` | 客户端到高德 | 开关 GuideInfo 输出 | L3 |

固件中的 `ProtocolService` 没有组件权限，其鉴权方法直接返回 `true`。实车安装的是
高德 `9.1.0.600087`，仍需在该精确 APK 上复核 Binder 描述符和 transaction。

高德摄像头类型：

| 值 | 类型 |
| ---: | --- |
| `0` | 限速摄像头 |
| `1` | 监控摄像头 |
| `2` | 交通设施 |
| `3` | 视频摄像头 |
| `4` | 专用摄像头 |
| `5` | 应急车道 |
| `6` | 非机动车道 |

E01 HUD 的摄像头链使用 `CAMERA_TYPE`、`CAMERA_DIST` 和 `CAMERA_SPEED`。
`CAMERA_DIST` 超过约 `255m` 时不会显示摄像头警告。

### 4.4 SLIF/TSR 真实限速

E01 的 `navigation.speed.SpeedImpl` 注册：

```text
opcode 1822
subcode 4
bytes[3] = TSR 识别到的限速
bytes[4] = 限速功能状态
```

对应回调：

```text
onTsrSpeedLimit(bytes[3])
onSpeedLimitEnableChanged(bytes[4] != 0)
```

车型是否装备 SLIF 由离线配置 `250` 控制。该值来自车辆前视系统识别的交通标志，
不是地图限速；它只能补充当前限速，不能提供电子眼距离或服务区。

### 4.5 建议的数据融合规则

| 目标字段 | 首选来源 | 次选来源 | 失效规则 |
| --- | --- | --- | --- |
| 转向、道路、路线距离 | CarPlay RouteGuidance | 无 | CarPlay 断开或 30 秒无更新即清除 |
| 摄像头类型/距离/限速 | 高德后台巡航 | 高德原生导航 | 高德发出无效值或超时即清除 |
| 当前道路限速 | E01 TSR | 高德 `LIMITED_SPEED` | TSR 超时后才允许回退地图值 |
| 区间测速 | 高德 `KEY_TYPE=12110` | 无 | `STATE` 结束立即清除 |
| 服务区 | 与当前路线一致的高德导航 | 无 | 未证明路线一致时禁止显示 |

CarPlay 仍是路线和 maneuver 的唯一权威源。高德仅补充位置相关的电子眼和限速，
不得覆盖 CarPlay 的道路名、转向或路线距离。

### 4.6 当前阻塞点

原生高德收到 `carplay_navigation_activated` 后会停止自身导航。GeekPlay 当前没有发送
该广播，但高德后台巡航是否能在 CarPlay 前台持续输出，仍需实车确认。

服务区依赖完整导航路线。当前 CarPlay RouteGuidance 不提供目的地坐标，无法让高德
自动生成同一路线。因此服务区功能保持关闭，直至出现以下任一证据：

1. iPhone 提供真实路线或目的地坐标；
2. 原生高德与 CarPlay 的路线 ID/关键路段可以可靠对齐；
3. 用户明确在两套导航中选择同一目的地，并完成全路线偏差验证。

## 5. 仪表盘 IPK

### 5.1 启动边界

仪表盘由独立 ECU 驱动，在 Android 车机启动前已经工作。这排除了“仪表只是 Android
第二块普通 Display”的模型。

Android 启动后可以向仪表提供数据、控制输入焦点，并可能切换到 Android 像素输入。
仪表的基础车速、挡位、告警和安全灯不应依赖 GeekPlay。

### 5.2 方控 Menu 与控制权

固件中的链路为：

```text
MCU hard key 58
  -> Android key 268
  -> KeyExclusion
  -> Settings.System["WORK_MODE"]
  -> RPC 1887, payload[0] = 27, payload[1] = mode
  -> 车机/仪表方控归属切换
```

已确认资源：

```text
keyFY   = 方向盘控制已切至仪表
keyNoFY = 方向盘控制已切至本机
```

代码在 `WORK_MODE=0/1` 之间切换；结合资源和实车行为，`0` 对应车机侧，
`1` 对应仪表侧。具体 MCU 状态机仍以真车日志为准。

纠错记录：

- `view 27` 才映射到 `SteeringwheelswitchView`。
- `LostControlCallback` 打开的是 `view 70 / LostControlView`。
- 因此 `LostControlCallback` 不能作为方控归属证据。

### 5.3 结构化仪表数据

固件存在 `DimInteraction` 的导航、媒体、电话和语音接口。导航页面控制还存在：

```text
Action: ecarx.intent.action.DIM_PRESENTATION_CTRL
Extra:  act = open | close
RPC:    1885
Payload:
  [0] = 74
  [1] = 1  导航已开始时打开
  [1] = 2  关闭
  [1] = 0  其他状态
```

该链可以控制仪表是否展示导航 Presentation，但尚未证明 GeekPlay 可以直接更新
GE13 仪表原生页面里的所有导航、媒体和电话字段。

### 5.4 `fb2` 像素输入

`Extraservice` 的厂测类 `LineDiag_IPK_Screen` 执行：

```text
sendMessage(1882, [0, 4, 27, 1, ...])
sleep 200 ms
sendMessage(1882, [0, 4, 25, 2, ...])
sleep 200 ms
sendMessage(1882, [0, 4, 25, 0, ...])

dd if=/dev/graphics/fb0 of=/dev/graphics/fb2
```

随后每秒重复一次 `fb0 -> fb2`。这证明固件预留了仪表屏幕厂测像素入口，但仍有
三个未解决问题：

1. `fb2` 的真实分辨率、stride 和像素格式未做真车读取；
2. 三条 `1882` 数据的精确 CAN 含义尚未解码；
3. 厂测类没有明确停止循环和恢复仪表原生视频源的代码。

在恢复命令明确前，禁止直接触发该厂测流程。

### 5.5 IPK 网络链

车机启动脚本配置：

```text
eth0 = 172.30.100.10
peer = 172.30.100.11
```

通用 `IPKServer` 包含端口 `28887`，并包含导航、媒体、电话和系统模块。但
`InstrumentService` 检测到 `ro.product.device` 包含 `GE13` 时会直接返回，不启动
该服务。因此：

- `172.30.100.11` 是有效仪表网络线索；
- `28887` 是其他车型或其他配置的通用 IPK 协议；
- 不能把 `28887` 直接认定为 GE13 生产仪表通道。

### 5.6 高德多屏能力

高德 APK 包含通用仪表多屏、DIM Presentation、导航图标和仪表权限代码。这些能力
可能服务于多个车型，不能仅凭类存在认定 GE13 已启用。

当前分级：

| 能力 | 等级 | 结论 |
| --- | --- | --- |
| 方控切换车机/仪表控制权 | L4 | 用户实车行为与固件链一致 |
| DIM 导航页面开关 | L3 | 调用链完整，待实车显示确认 |
| 导航/媒体/电话结构化数据 | L2-L3 | 接口存在，GE13 实际消费者待确认 |
| `fb2` 整帧像素输入 | L3 | 厂测代码完整，恢复路径未知 |
| `28887` IPK TCP | L2 | 通用实现存在，但 GE13 主动禁用 |

## 6. 能力与风险矩阵

| 方案 | 可显示内容 | 自由布局 | 路线一致性 | 风险 | 建议 |
| --- | --- | --- | --- | --- | --- |
| HUD 现有 RouteGuidance | 转向、道路、距离 | 否 | 高 | 低 | 保持 |
| HUD + 高德后台巡航 | 摄像头、电子眼限速 | 否 | 位置相关，不依赖完整路线 | 中 | 优先验证 |
| HUD + E01 TSR | 当前识别限速 | 否 | 与路线无关 | 低到中 | 配置存在时使用 |
| HUD + 高德服务区 | 服务区类型和距离 | 否 | 当前无法保证 | 中到高 | 默认关闭 |
| 仪表 DIM 原生页面 | 导航、媒体、电话 | 否 | 取决于协议 | 中 | 先只读探测 |
| 仪表 `fb2` | 任意像素 | 是 | 由应用自行保证 | 高 | 最后研究 |

## 7. 候选变更矩阵

以下内容仅是后续实现建议，本次没有应用这些变更。

| 节点 | 当前 | 候选方案 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| HUD 数据模型 | 仅 CarPlay RouteGuidance | 增加可选 enrichment snapshot | 保持路线数据与环境数据解耦 | 新字段必须有来源时间戳 |
| 高德输入 | GeekPlay 只发送广播 | 增加只读广播监听或 AIDL client | 获取摄像头和地图限速 | 必须过滤 GeekPlay 自己发送的广播 |
| TSR 输入 | 无 RPC callback | 增加只读 `1822/sub4` 监听 | 获取真实交通标志限速 | 仅配置 `250=1` 时启用 |
| 服务区 | 固定无效值 | 保持禁用，等待路线对齐 | 防止错误服务区提示 | 无行为变化 |
| 仪表 DIM | 未接入 | 独立诊断模块先探测 | 避免影响 HUD 主链 | 默认关闭 |
| 仪表 `fb2` | 未接入 | 独立 PoC，禁止进入发布版 | 恢复路径未知 | 仅驻车测试 |

## 8. 真车操作手册

### 8.1 阶段 A：只读盘点

前置条件：

- 车辆驻车；
- 不触发厂测 `LINE_DIAG_IPK_SCREEN`；
- 不发送 `1882/1885/1887`；
- 不修改高德后台巡航设置；
- 保存完整日志到外部 U 盘。

命令：

```sh
adb shell getprop ro.product.device
adb shell dumpsys package com.autonavi.amapauto
adb shell dumpsys display
adb shell 'cat /proc/fb; ls -l /dev/graphics'
adb shell 'for f in /sys/class/graphics/fb*; do echo $f; cat $f/name $f/virtual_size $f/bits_per_pixel 2>/dev/null; done'
adb shell settings get system WORK_MODE
adb shell 'ip addr show eth0; ping -c 1 -W 1 172.30.100.11'
```

验收：

- [ ] 记录精确 `ro.product.device`；
- [ ] 记录高德版本、APK 路径和 SHA-256；
- [ ] 确认 `ProtocolService` 和 `JsonProtocolService` 的导出状态；
- [ ] 记录 `fb0/fb1/fb2` 的名称、分辨率和像素格式；
- [ ] 记录 `WORK_MODE` 初始值；
- [ ] 记录 `172.30.100.11` 是否可达；
- [ ] 全程没有屏幕模式、方控归属或车辆配置变化。

### 8.2 阶段 B：被动数据采集

使用独立工程 `/Users/bytedance/Projects/xcertplay/api17probe`，补充监听字段：

```text
CAMERA_DIST
CAMERA_TYPE
CAMERA_SPEED
CAMERA_INDEX
LIMITED_SPEED
SAPA_DIST
SAPA_TYPE
SAPA_NAME
NEXT_SAPA_DIST
NEXT_SAPA_TYPE
NEXT_SAPA_NAME
KEY_TYPE=12110 的全部区间测速字段
```

测试场景：

1. 不开导航，仅开启高德巡航，经过已知固定摄像头；
2. 原生高德导航经过高速服务区；
3. 启动 GeekPlay/CarPlay 后重复场景 1；
4. 经过明确限速标志，捕获 `1822/sub4`；
5. 对照车机屏、高德播报、HUD 和实际道路标志。

验收：

- [ ] 摄像头距离单调下降，经过后及时清除；
- [ ] `CAMERA_SPEED` 与道路标志一致；
- [ ] `CAMERA_TYPE` 的实际值与事件类型一致；
- [ ] `LIMITED_SPEED` 与 `CAMERA_SPEED` 分开记录；
- [ ] TSR 值与实际识别标志一致；
- [ ] 服务区名称、类型和距离与高德当前路线一致；
- [ ] CarPlay 前台时高德后台仍持续输出，或明确记录停止条件；
- [ ] 无导航、GPS 丢失、退出巡航时所有字段恢复无效值。

### 8.3 阶段 C：受控显示验证

只有阶段 A、B 全部通过后才能进入。

要求：

- 摄像头和限速先进入日志，不直接写 HUD；
- 每个字段单独启用，不一次全开；
- 只接受带时间戳、来源和有效状态的数据；
- CarPlay 导航字段始终优先；
- 高德/TSR 数据超时后立即清空；
- 服务区默认关闭；
- 仪表 `fb2` 不与 HUD 字段验证同轮进行。

## 9. 回滚方案

### 9.1 被动探针

1. 停止并卸载独立 `api17probe`；
2. 确认没有持久化设置变更；
3. 重启高德或车机，确认原生导航行为恢复。

### 9.2 HUD 数据增强

1. 关闭 GeekPlay 的 HUD 导航开关；
2. 发送原有 HUD clear/end 状态；
3. 回滚到上一版 APK；
4. 确认转向、摄像头、限速和服务区字段全部清除。

### 9.3 仪表 DIM 或 `fb2`

1. 停止测试进程；
2. 恢复执行前记录的 `WORK_MODE`；
3. 重启 Android 车机；
4. 如仪表未恢复原生画面，整车下电并等待仪表完全休眠后重新上电；
5. 在明确恢复帧前，不再次发送 `1882`。

注意：厂测 `LineDiag_IPK_Screen` 会循环复制 `fb0 -> fb2`，代码中没有可靠停止和
恢复逻辑，不能作为日常验证入口。

## 10. 全面验收标准

### HUD

- [ ] 导航开始时显示，结束、断连和超时后清除；
- [ ] 转向图标、环岛出口、道路名和距离逐项验证；
- [ ] 摄像头类型、距离、限速分别验证；
- [ ] 当前道路限速明确标记来源是 TSR 还是地图；
- [ ] 无效值不显示，不保留上一次有效值；
- [ ] 不将摄像头限速误当成当前道路限速；
- [ ] 服务区只有在路线一致性成立时显示；
- [ ] 不影响导航音频、电话、Siri 和主屏 CarPlay。

### 仪表盘

- [ ] Menu 每次切换都能确定当前方控归属；
- [ ] 车机和仪表分别接管方向键后没有双重响应；
- [ ] 切回车机后 `WORK_MODE` 和提示一致；
- [ ] DIM 导航打开、关闭和退出导航都能恢复；
- [ ] 车速、挡位、故障灯和安全告警始终可见；
- [ ] `fb2` 测试只在驻车状态执行；
- [ ] Android 重启和整车下电均可恢复原生仪表。

### 失败边界

出现以下任一情况立即停止写入：

- HUD 或仪表无法清除；
- 车速、挡位或车辆告警消失；
- 方控无法切回；
- 高德和 CarPlay 路线出现不一致提示；
- 摄像头、限速或服务区字段停止更新但仍留在屏幕；
- RPC 返回异常、Binder 服务死亡或 `fb2` 参数与预期不符。

## 11. 待解决问题

1. 高德后台巡航能否在 GeekPlay CarPlay 会话中持续运行；
2. 实车高德 `9.1.0.600087` 的 AIDL transaction 是否与 GE13 固件样本一致；
3. 离线配置 `250` 在当前车辆上是否为 `1`；
4. TSR `bytes[3]` 的无效值、超时和限速解除语义；
5. `SAPA_TYPE` 的实车枚举；
6. `fb2` 的分辨率、格式和权限；
7. `1882` 三条厂测帧的精确含义与恢复帧；
8. GE13 仪表实际消费 DIM 数据的进程和协议；
9. 是否存在不依赖完整导航路线的服务区前向查询接口。

## 12. 关键证据索引

### GeekPlay

- `shared/src/main/java/com/shilapi/xcertplay/hud/RouteGuidanceState.kt`
- `shared/src/main/java/com/shilapi/xcertplay/hud/AmapHudBroadcastBridge.kt`
- `shared/src/main/java/com/shilapi/xcertplay/orchestration/CarPlayController.kt`
- `common/src/main/java/com/shilapi/xcertplay/AirPlayPersistence.kt`
- `docs/GEELY-E01-HUD.md`
- `docs/AMAP-HUD-BROADCAST-20261002.zh-CN.md`

### GE13 固件

- `/tmp/ge13-extraservice-jadx-63749d64/sources/com/neusoft/extraservice/receiver/AutoNaviReceiver.java`
- `/tmp/ge13-extraservice-jadx-63749d64/sources/com/neusoft/extraservice/Rpc/AutoNaviRpc.java`
- `/tmp/ge13-extraservice-jadx-63749d64/sources/com/neusoft/extraservice/Rpc/e.java`
- `/tmp/ge13-extraservice-jadx-63749d64/sources/com/neusoft/extraservice/receiver/BaiduScreenTestReceiver.java`
- `/tmp/ge13-extraservice-jadx-63749d64/sources/com/neusoft/extraservice/LineDiag/n.java`
- `/tmp/ge13-popview-jadx-d54279ca/sources/com/neusoft/optimus/wheeljack/popview/filters/b.java`
- `/tmp/ge13-popview-jadx-d54279ca/sources/com/neusoft/optimus/wheeljack/popview/utils/f.java`
- `/tmp/ge13-popview-jadx-d54279ca/sources/com/neusoft/optimus/wheeljack/popview/b/w.java`
- `/tmp/ge13-popview-jadx-d54279ca/sources/com/neusoft/optimus/wheeljack/popview/KCview/ay.java`
- `/tmp/ge13-navi-jadx-8ddf73e1/sources/defpackage/ou.java`
- `/tmp/ge13-navi-jadx-8ddf73e1/sources/defpackage/vs.java`
- `/tmp/ge13-navi-jadx-8ddf73e1/sources/com/autonavi/amapauto/protocol/model/service/GuideInfoModel.java`
- `/Users/bytedance/Projects/xcertplay/upgrade_unpack/GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/navigation/speed/SpeedImpl.java`
- `/tmp/ge13-ipkserver-jadx-04925fd5/sources/com/neusoft/shockwave/instrumentserver/specific/service/InstrumentService.java`
- `/Users/bytedance/Projects/xcertplay/upgrade_unpack/GE13/firmware/system_extracted/bin/iface_conf_usb0.sh`

## 13. 本轮复盘

- HUD、仪表盘和车机屏幕必须分别建模。
- 类名和变量名不能代替调用链证据；`LostControlCallback` 就是反例。
- 高德广播字段是显示协议，不等于 Apple 已提供相同数据。
- 摄像头限速、当前道路限速和 TSR 是三个不同概念。
- 服务区属于路线数据，未经路线一致性验证不能跨导航引擎拼接。
- 仪表像素入口存在不代表具备安全的生产级恢复机制。
