# GEELY E01 车辆数据与 CarPlay 接入

## 范围与基线

- 实施仓库：`WirelessDiPlay`
- 实施分支/基线：`feat/e01-wireless-on-7b3667c@f823bfa4b694394ed324a1281717218da0b6205f`
- 车辆数据提交：`8bdb7e6 feat: collect GE13 vehicle data for CarPlay`
- 同步参考：`origin/main@11dc9581df5323170e8033efb6f6b318857a5c81`
- 固件分析仓库：`GE13@8154ac6c494a831edc3e20f7e3438188bffe1104`
- 静态样本：`SW0GE130809H5180.00157`
- 实车目标：`SW0GE130703H5070.00013`
- 本改动不依赖 TCC、Viking、Monad 或其他远端配置。

本轮建立完整、只读、可空的 `E01CarDataSnapshot`。只有已验证 iAP2
`A100/A101/A102` schema 的续航、SOC 和充电状态会发送给 iPhone。仪表、告警、
TPMS、车身、空调、环境、PDC、收音机、音响和新能源扩展数据仅进入 canonical
数据层，不猜测 CarPlay Ultra 的 OEM/MFi 私有消息。

## 安全边界

- 车辆、HVAC、TPMS、PDC、音响和 WPC 只调用 `IRpcService` transaction 6
  `getMessage(control=0, opcode, byte[])`。
- `E01RpcClient` 不暴露 `sendMessage`、listener 注册或 opcode 订阅接口。
- 收音机只使用 `IRadioSvc` transaction 12-16/20。
- Radio 绑定 flags 为 0，不使用 `BIND_AUTO_CREATE`，不会启动或控制调谐器。
- 只读取 `Settings.System` 的 `EQHZ`、`speedModeDriveSwitch`、`speedModeDrive` 和
  `NAVI_MIX_SWITCH`，不写系统设置。
- 不修改 MCU、固件文件、车辆配置或远端配置。

## 数据流与时序

```text
RpcService transaction 6 ------------------------\
  1881 standard subcodes -> shared response map   |
  TPMS/WPC/audio custom reads -> pure decoders    +--> E01CarDataSnapshot
                                                    |      |
RadioService transactions 12-16/20 ---------------/       |
                                                           +--> A101
                                                                only range/SOC/charging
```

- 标准车辆 subcode 每 10 秒读取一次，同一 subcode 每轮只请求一次。
- TPMS、WPC 和音响每 30 秒读取一次。
- Radio 当前状态每 10 秒读取，台站目录最多每 60 秒读取一次。
- vehicle、instrument、tires、body、climate、environment、parking、radio、audio、
  energy 各自带单调时钟时间戳；超过 90 秒即从有效快照剔除。
- CarPlay 控制器和设置页分别向进程级 `E01CarDataMonitor` 申请 lease，共享同一个
  `E01CarDataProvider`；首个 lease 启动轮询，最后一个 lease 释放后关闭 worker 和
  Radio 绑定。
- 设置页仅在“设置 > 车辆”可见且 Activity 处于前台时持有 lease，每秒只刷新已创建
  的值视图；切换分类或进入后台立即释放，不重建整页。

## 设置页展示矩阵

“车辆”是独立的只读状态域，导航位置固定在“驾驶与控制”之后、“画面”之前。首屏遵循
“异常优先、核心指标靠前、身份信息最小化”，未知值一律显示“不可用”，不把缺失值渲染
为 `0`、正常或关闭。

| 顺序 | 分组 | 展示内容 | 设计原因 |
|---|---|---|---|
| 1 | 概览 | 数据源、更新时间、可用数据组、当前告警、未关闭部位 | 先判断数据可信度和需要立即处理的异常 |
| 2 | 能源与续航 | SOC、续航、充电状态/枪、里程、油耗/油量换算值 | 驾驶前最常查看的能源信息 |
| 3 | 行驶 | 车速、挡位、电源、驾驶模式、位置灯 | 聚合当前行驶状态 |
| 4 | 告警 | 信号覆盖率、活动告警 | 未知信号不宣称“无告警” |
| 5 | 轮胎 | 四轮压力、温度、压力告警、快速漏气 | 保留轮位并突出异常 |
| 6 | 车身 | 四门、尾门、四窗、天窗 | 部分未知不宣称“均已关闭” |
| 7 | 空调 | HVAC、循环/风量、温度、除霜、座椅和扩展状态 | 只展示，不提供控制入口 |
| 8 | 座舱空气 | PM2.5、CO2、AQS、净化、外温 raw、香氛 | 未确认换算继续标记 raw |
| 9 | 泊车 | 工作状态、模式 raw、前后 8 路距离等级 | 明确为 0-7 等级，不伪造厘米 |
| 10 | 收音机与声音 | 电台、目录、EQ、声场、随速音量、导航混音 | 与驾驶控制设置解耦 |
| 11 | 新能源系统 | EPT READY、BMS raw/current、阈值、WPC | 未确认方向和单位继续标记 raw |

值颜色仅表达状态：绿色表示已确认正常/实时，黄色表示活动异常，灰色表示不可用；普通
原始数据使用正文色。颜色不替代文本语义。

## 固件证据矩阵

### 车辆、仪表与告警

| 字段 | 只读入口 | 字节 | 规范化 |
|---|---|---|---|
| 电池 SOC | 1881/sub 25 | `[3..4]` BE | `/10 %` |
| EV 续航 | 1881/sub 7 | `[10..11]` BE | km |
| 充电阶段 | 1881/sub 3 | `[22]` | 1 充电、2 完成、3 错误、7 放电 |
| 充电枪 | 1881/sub 29 | `[1]` | 0/1 |
| 总里程 | 1881/sub 24 | `[2..4]` BE | `/10 km` |
| 平均油耗 | 1881/sub 24 | `[5..6]` BE | `*0.01`，单位待实车确认 |
| 燃油量 | 1881/sub 19 | `[4]` | `*0.5`，单位待实车确认 |
| 车速 | 1881/sub 2 | `[10..11]` BE | `*0.05625 km/h` |
| 档位 | 1881/sub 23 | `[23]` | P/R/N/D/1-7 |
| 驾驶模式 | 1881/sub 4 | `[18]` | GE13: ECO/ECO+/SPORT |
| 电源/READY | 1881/sub 6、9 | `[11]`、`[16]` | OFF/ACC/CRANK/READY |
| 油量/机油/EBD/ESC 告警 | 1881/sub 19 | `[3,5,10,13]` | 0/1 |
| 冷却液温度告警 | 1881/sub 45 | `[1]` signed | `-47..-1` 为告警 |
| 气囊/EPB 告警 | 1881/sub 44、41 | `[1]` | 0/1 |
| ACC/LDW/坡道辅助告警 | 1881/sub 50、52、53 | `[1]` | 14/1/1 为告警 |
| TCU 告警 | 1881/sub 46-49 | `[1]` | 故障聚合；sub47 保留两级过热 |

### 车身、空调与环境

| 字段 | 只读入口 | 字节 | 规范化 |
|---|---|---|---|
| 四门 | 1881/sub 57 | FL/FR/RL/RR=`[4,2,1,3]` | 0/1 |
| 尾门 | 1881/sub 58 | `[1]` | 0/1 |
| 四窗/天窗位置 | 1881/sub 3 | `[14,15,17,18,16]` | 0-100 原始百分比 |
| 四窗/天窗开闭 | 1881/sub 28 | `[5,3,4,2,1]` | 保留 raw，并按固件枚举映射 |
| 位置灯 | 1881/sub 2 | `[9]` | 0/1 |
| HVAC 主状态 | 1881/sub 17 | `[1,9,10,11,13,14,16,17,19,20]` | AC/AUTO/MAX/循环/风量/双区/模式/电源/温度 |
| 除霜 | 1881/sub 22 | `[2,3]` | 前/后 0/1 |
| 后排锁/负离子 | 1881/sub 17 | `[18]`、`[15]` | 0/1、raw mode |
| 座椅加热/通风 | 1881/sub 3 | `[1,2]`、`[4,3]` | level 0-4 |
| 主驾按摩 | 1881/sub 4 | `[1]` | level 0-4 |
| 驻车空调 | 1881/sub 20 | `[1]` | 1 为开启 |
| PTC/ECO/座椅显示 | 1881/sub 18 | `[4,6,15]` | 0/1 |
| 内外 PM2.5 | 1881/sub 17 | `[2..3]`、`[4..5]` | 0-999 |
| PM 等级/传感器 | 1881/sub 17 | `[6,7,8]` | level 0-5 + 状态枚举 |
| AQS | 1881/sub 17 | `[12]` | 0/1 |
| CO2 | 1881/sub 18 | `[9..10]`、`[11]` | value `*10 ppm` + level 0-3 |
| 空气净化 | 1881/sub 18 | `[16]` | 0/1 |
| 外温 | 1881/sub 22 | `[1]` | 仅保留 raw，物理换算待实车确认 |
| 香氛 | 1881/sub 22 | `[17,18,19]` | 开关/类型/等级 |

### TPMS、PDC、音响与新能源

| 字段 | 只读入口 | 字节 | 规范化 |
|---|---|---|---|
| 四轮胎压 | 1881/request `[0,8,7]` | `[3,4,5,6]` | `raw*1.373 kPa` |
| 四轮胎温 | 同上 | `[7,8,9,10]` | `raw-50 C`；固件 getter 返回 bug 待实车确认 |
| 胎压告警 | 1881/request `[0,3,18]` | `[8,9,10,11]` | 0 无、2 低、3 高 |
| 快速漏气 | 1881/request `[0,5,19..22]` | response `[3]` | 0/1 |
| PDC 工作模式 | 1881/sub 3 | `[10]` | raw + active；车型能力位未在读取层暴露 |
| PDC 8 路距离 | 1881/sub 6 | `[3..10]` | 0-7 离散等级，不声明厘米 |
| EQ 预设 | opcode 812/request `[1]` | response `[1]` | 7 个预设 |
| 自定义 EQ | opcode 827/request `[1]` + `EQHZ` | `[1..5]` + setting | 6 段 `raw-9 dB` |
| Fader/Balance | opcode 805/request `[1]` | `[1,2]` | `raw-9`，范围 -9..9 |
| 随速音量/导航混音 | `Settings.System` | 4 个精确 key | 只读规范化 |
| BMS 模式/电流极性 | 1881/sub 87 | `[3]`、`[4..5]` | mode/raw；仅区分低于/等于/高于 5000，物理方向和单位未知 |
| EPT READY | 1881/sub 9 | `[16]` | 0/1 |
| 放电 SOC 阈值 | 1881/sub 7 | `[12]` | 20-100% |
| 低频充电模式 | 1881/sub 26 | `[2]` | 0/1 |
| 手机无线充电 | opcode 1649/request `[0]` | `[1,2]` | 模式、充电/FOD/错误/取走手机 |
| 收音机 | `IRadioSvc` transaction 12-16/20 | typed Binder reply | 波段、频率、目录、状态 |

主要证据位置：

- `GE13/analysis/services/sources/com/neusoft/alfus/os/IRpcService.java:27-104`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/vehicle/sensor/SensorImpl.java:991-1491`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/vehicle/dashboard/Dashboard.java:565-797`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/vehicle/bcm/DoorAndWindowImpl.java:43-141,604-668`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/hvac/specific/AcBean.java:125-238`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/tpms/TireState.java:18-193`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/vehicle/pdc/PDCStateImpl.java:23-193`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/impl/EqualizerImpl.java:30-193`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/impl/FaderBalanceImpl.java:15-76`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/vehicle/newenergy/EptStateImpl.java:82-184`
- `GE13/analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/wpc/specific/WPCBean.java:40-122`

## iAP2 与 Ultra 边界

| 数据 | Canonical | 当前 iAP2 | 原因 |
|---|---|---|---|
| 续航 | 已接入 | A101 param 3/11 | 已有可追溯 schema |
| SOC | 已接入 | A101 param 24，千分比 | 已有可追溯 schema |
| 是否充电 | 已接入 | A101 param 25 | 已有可追溯 schema |
| Wh 容量/最大续航 | 数据源不足 | 不发送 21-23/30 | 禁止伪造 |
| 仪表/TPMS/告警 | 已接入 canonical | 不发送 | 缺 Ultra OEM/MFi schema |
| 空调/环境/PDC | 已接入 canonical | 不发送 | 缺 Ultra OEM/MFi schema |
| 收音机/音响 | 已接入 canonical | 不发送 | 缺 Ultra OEM/MFi schema |

`IdentificationInformation` group 24 parameter 5 的含义是
`WirelessCarPlayTransport.isEnabled`，不是 Ultra 标记。当前实现的 group 20/21 和
`A100/A101/A102` 只证明车辆状态订阅能力，不等于完成 CarPlay Ultra 多屏合成、
仪表模板、空调或收音机 OEM 协议。

## 变更矩阵

| 对象 | 修改前 | 修改后 | 原因 | 影响 |
|---|---|---|---|---|
| `E01RpcClient` | 无 | 仅 transaction 6/control 0 | 绕过原厂 Java 签名门槛读取 Binder | 权限失败时全字段可空降级 |
| `E01RadioDataSource` | 无 | transaction 12-16/20，flags 0 | 获取已运行 Radio 状态 | 不启动、不控制 Radio |
| Canonical snapshot | vehicle/climate/radio | 10 个独立数据组 | 覆盖固件可提供数据 | 后续 Ultra schema 可直接消费 |
| 轮询 | 各功能可重复查询 | 标准 subcode 每轮共享一次 | 降低 Binder 压力 | 10 秒核心、30 秒外设 |
| 无效数据 | 易被默认值掩盖 | 短包/错 subcode/哨兵/未知枚举为 null | 不制造状态 | 字段级降级 |
| Identification | 无车辆组件 | 有有效 SOC/续航时声明 EV + GB/T | 允许 iPhone 发 A100 | 无数据自动取消声明 |
| A101 | 无 | 仅续航/SOC/充电 | schema 可追溯 | 不包含 Ultra 私有字段 |
| 生命周期 | 无 | A100 立即上报、30 秒周期、A102 停止 | 对齐订阅流程 | 断开释放 worker/Radio |
| 数据源所有权 | CarPlayController 独占 provider | `E01CarDataMonitor` 按 lease 共享 | 避免设置页和 CarPlay 重复 Binder 轮询 | 最后使用方离开才关闭 |
| 设置导航 | 无车辆状态入口 | 新增独立“车辆”分类 | 只读车辆状态不属于控制或诊断 | 位于驾驶与控制之后、画面之前 |
| 状态展示 | 无 | 11 个稳定分组、双列指标 | 异常优先且覆盖全部 canonical 组 | 1 秒刷新值，不重建布局 |
| 缺失语义 | 无 | null 显示不可用；部分未知不宣称全正常 | 防止把采集失败误判为车辆状态 | 不伪造 0、单位或正常状态 |

## 人工操作单

本轮没有 TCC/Viking/Monad 或车辆配置人工改动。实车只需安装 APK 和采集证据：

| 系统 | 路径/字段 | 目标值 | 验证 |
|---|---|---|---|
| Android package | `mobile/build/outputs/apk/debug/geekplay-0.2.4-gocsdk-wireless-devices.apk` | 本轮构建 APK | `adb shell dumpsys package com.shilapi.xcertplay` |
| Binder | service `RpcService` | transaction 6 可读 | 日志无 `SecurityException`/SELinux denial |
| Binder | component `com.ecarx.radio.service/.RadioService` | 已运行时可 bind | `radio=true`；未运行时应降级 |
| iAP2 | A100/A101/A102 | start/update/stop | 控制通道日志逐条对应 |

## 操作手册

1. 核对分支与 commit：

   ```bash
   git fetch origin
   git branch --show-current
   git rev-parse HEAD
   git rev-parse origin/main
   git status --short
   ```

2. 执行构建门禁：

   ```bash
   ./gradlew :shared:testDebugUnitTest --rerun-tasks
   ./gradlew test
   ./gradlew lint
   ./gradlew :mobile:packageDebug
   git diff --check
   shasum -a 256 mobile/build/outputs/apk/debug/geekplay-0.2.4-gocsdk-wireless-devices.apk
   ```

3. 安装并清空日志：

   ```bash
   adb install -r mobile/build/outputs/apk/debug/geekplay-0.2.4-gocsdk-wireless-devices.apk
   adb logcat -c
   adb logcat -v threadtime -s xcertplay-usb
   ```

4. 核对日志：

   ```text
   E01 car data vehicle=true instrument=true tires=true body=true climate=true ...
   iap2 rx=0xa100 start-vehicle-status provider=true
   iap2 tx=0xa101 vehicle-status
   iap2 rx=0xa102 stop-vehicle-status
   ```

5. 打开“设置 > 车辆”：

   - 确认分类顺序为“连接、驾驶与控制、车辆、画面、声音、系统”。
   - 首次进入显示“采集中”，拿到首帧后显示“实时”和更新时间。
   - 向下滚动，确认 11 个分组均存在，最长文本无省略、重叠或横向滚动。
   - 切换到其他分类后确认设置页停止持有 lease；CarPlay 活跃时车辆上报不得中断。

6. 车辆静止并确保安全后，按下面 checklist 逐项制造状态变化并保存仪表照片、原始
   Binder 数据和应用日志。不要在行驶中操作测试界面。

## 全量验收清单

- [ ] `.00013` 的 `RpcService` transaction 6 无权限或 SELinux 拒绝
- [ ] 30 个标准 subcode 均返回预期首字节；短包和错 subcode 不生成字段
- [ ] SOC、续航、充电阶段、充电枪、总里程、油耗、燃油量、车速逐字段比对
- [ ] P/R/N/D 和 1-7 档全部比对
- [ ] ECO、ECO+、SPORT 以及 OFF/ACC/CRANK/READY 全部比对
- [ ] 12 类仪表告警逐项触发或用诊断样本验证
- [ ] 四门、尾门、四窗、天窗、位置灯逐项开闭并比对 raw/规范化值
- [ ] HVAC 主状态、温度、风量、模式、除霜、后排锁、座椅、PTC/ECO 全部比对
- [ ] PM2.5、AQI、CO2、净化、外温 raw、香氛逐字段比对
- [ ] 四轮胎压、胎温、低/高压和快速漏气逐轮比对
- [ ] 胎温确认采用 `raw-50 C`；若实车不符，只修换算，不改 raw 采集
- [ ] PDC 8 路 0-7 等级逐路比对，并确认目标车型确有 CAN radar
- [ ] FM/AM 波段、频率、名称、扫描/收藏目录和播放状态全部比对
- [ ] 7 个 EQ 预设、6 段 EQ、Fader、Balance、随速音量、导航混音全部比对
- [ ] BMS raw mode/current、READY、放电阈值、低频充电模式逐项比对
- [ ] WPC 无设备、充电、FOD/过热、故障、取走手机状态全部比对
- [ ] A101 只含已声明的 3/11/24/25，不含未证实的 21-23/30
- [ ] A100 后立即上报，30 秒更新；A102 后停止
- [ ] group 24 parameter 5 不作为 Ultra 成功依据
- [ ] 任一数据组超过 90 秒后独立失效，不污染其他数据组
- [ ] CarPlay 断开后 worker 与 Radio 绑定释放
- [x] 1920x720 中文设置页顶部/底部截图非空、无重叠、无文本省略
- [x] “车辆”分类顺序、11 个分组和异常优先顺序有 Robolectric 断言
- [x] 部分告警/开闭信号未知时，不显示“未检测到告警”或“均已关闭”
- [ ] 设置页单独进入/退出时首个 lease 启动、最后一个 lease 释放
- [ ] CarPlay 与设置页同时打开时只有一个 Binder poller，任一方退出不影响另一方
- [ ] 实车数据从“采集中”切换至“实时”，10 个 canonical 数据组逐项显示
- [ ] 有线、无线各完成一次完整回归

## 回滚

本改动没有固件或配置写入。代码回滚时删除新增的 `vehicle/`、
`Iap2VehicleStatus.kt`、`E01VehicleDataPresentation.kt`、对应测试和本文档，并反向恢复：

- `common/.../CarPlayHostActivity.kt`
- `common/.../GeekPlayActivity.kt`
- `common/src/main/res/values/strings.xml`
- `common/src/main/res/values-zh-rCN/strings.xml`
- `shared/.../CarPlayController.kt`
- `shared/.../Iap2IdentificationClient.kt`
- `shared/.../Iap2WiredControlClient.kt`
- `shared/.../Iap2WirelessControlClient.kt`
- `shared/src/main/AndroidManifest.xml`

重新构建并安装基线 APK 即完成运行时回滚。

## 待实车确认与复盘

- `.00013` Binder/SELinux 权限仍未验证。
- 平均油耗、燃油量、外温和胎温的物理单位/换算仍需零基准实车验证。
- PDC raw reader 不包含离线配置能力位，必须结合车型配置判断。
- 完整 CarPlay Ultra 仍需要官方 MFi/OEM schema、协商流程和多显示合成实现。
- 本轮纠正了两个易误判点：固件 TPMS getter 的返回 bug，以及 group 24 parameter 5
  并非 Ultra 标记。后续协议结论必须继续绑定代码位置、原始帧或官方 schema。
- 设置页设计中再次确认：缺失数据不是正常状态。所有摘要都必须先检查覆盖率，再给
  “无告警”或“均已关闭”结论；该规则已固化为 presenter 单元测试。
