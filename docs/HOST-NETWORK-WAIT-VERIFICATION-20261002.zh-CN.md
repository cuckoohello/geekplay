# Host 网络等待与恢复验证记录

日期：2026-10-02
仓库：`/Users/bytedance/Projects/WirelessDiPlay`
分支：`feat/e01-wireless-on-7b3667c`
基准 HEAD：`f021b4c6357b1f10d55e6ac5ffc4e311d96d6b0d`

本轮没有 TCC、Viking、Monad、数据库或其他外部配置变更。

## 自动验证

| 项目 | 结果 | 证据 |
| --- | --- | --- |
| Kotlin 编译与全量 JVM 单测 | 通过，421/421，0 failed，0 skipped | `./gradlew :common:testDebugUnitTest :shared:testDebugUnitTest --console=plain` |
| Host 生产布局中英渲染 | 通过，30 张 1920×720 原图，404 个文本块 | `docs/previews/host-network-wait-20261002/revision-3/` |
| 静态差异格式 | 通过 | `git diff --check` |
| Debug APK | 通过 | `geekplay-0.2.28-host-network-recovery.apk` |
| APK 元数据 | `com.shihab.geekplay`，versionCode 38，versionName 0.2.28 | Android `aapt dump badging` |
| 本地认证资产 | 白名单校验通过；APK 中仅核对到文件名 | `assets/offline-mfi/identity.pk8`、`certificate.p7b` |
| GOC payload | 构建期 SHA-256 校验通过 | `:mobile:verifyGocPayload` |

APK SHA-256：
`106a4d53a5b45f85acfb80a57d7f39bcd80216ffd8e7e6232f882ac777a5e8ec`

## 代码证据索引

- E1 请求状态与证据消费：`HostConnectionRequest.kt:40-91`。
- E2 请求所有权、清理、取消及迟到 stop 去重：`CarPlayBackgroundSession.kt:39-184`。
- E3 Host 唯一启动检查、路由复查、设置往返和按钮布局：
  `CarPlayHostActivity.kt:546-557,1303-1305,1630-1781,1814-1821,2162-2265`。
- E4 设置有限候选与失败降级：`HostNetworkSettings.kt:14-47`。
- E5 只读网络三态和权限：`WirelessNetworkReadiness.kt:28-125`。
- E6 自动入口取消抑制和断开周期恢复：
  `WirelessCarPlayAutoConnectReceiver.kt:24-84,150-159`。
- E7 通知 requestId 与旧通知保护：`GeekPlaySessionService.kt:19-107`。
- E8 Controller 清理门禁：`CarPlayController.kt:345-412,1188-1197`。
- E9 AirPlay/VPN/Bonjour/P2P 清理确认：
  `AirPlaySession.kt:110-156`、`CarPlayVpnService.kt:197-308`、
  `CarPlayBonjour.kt:319-349,583-591`、`WifiP2pGroupBackend.kt:116-145`。
- E10 原生布局证据：
  `docs/previews/host-network-wait-20261002/revision-3/source-manifest.json`。

## 38 项验收矩阵

标记：`自动通过` 表示本地确定性测试或生产布局渲染通过；`需实车` 表示仍需 GE13/iPhone
验证；`代码证据` 表示实现路径已核对，但不能替代硬件观察。

| 编号 | 状态 | 本轮证据 / 尚缺验证 |
| --- | --- | --- |
| 01 | 需实车 | 正常状态布局通过 E10；实际无线出画面需 iPhone/车机。 |
| 02 | 需实车 | P2P 自动开 Wi-Fi 路径保留；需验证 GE13 framework 接受调用。 |
| 03 | 代码证据 + 需实车 | 结构化 `WIFI_DISABLED` 进入等待，E1/E3/E5；60 秒无 SPP 需抓日志。 |
| 04 | 代码证据 + 需实车 | 固定热点只观察接口，不套用客户端 Wi-Fi 门禁，E3/E5；需关闭热点实测。 |
| 05 | 代码证据 + 需实车 | `ManualHotspotManager` 保留期限后返回结构化等待；需验证实际接口出现。 |
| 06 | 自动通过 + 需实车 | `ready=null` 不等同关闭，三态测试通过；真实 ROM 观察能力待测。 |
| 07 | 自动通过 + 需实车 | E1 相同 evidence 不重复消费；需用持续接口和失败连接抓 Controller 次数。 |
| 08 | 代码证据 + 需实车 | P2P 有限 BUSY 重试及 Host 5/10/20/30 秒退避保留；需真实 BUSY。 |
| 09 | 代码证据 + 需实车 | `pendingManual`、`observing` 和清理门禁统一，E1/E3；并发 Controller 数待抓日志。 |
| 10 | 代码证据 + 需实车 | 广播/onResume/轮询均汇入 `maybeStartCarPlay`，E2/E3；真实时序待测。 |
| 11 | 自动通过 + 需实车 | 往返标记和等待状态渲染通过；系统面板取消动作待车机。 |
| 12 | 自动通过 + 需实车 | 候选逐个失败后保持手动说明和右栏重试，设置单测及 E4；ROM 启动失败待测。 |
| 13 | 代码证据 + 需实车 | onResume 清标记并复查 E3；实际开 Wi-Fi 后自动连接待测。 |
| 14 | 自动通过 + 需实车 | 清理完成前 `cleaning=true` 阻止启动，AirPlay 清理测试通过；平台释放待测。 |
| 15 | 自动通过 + 需实车 | 同一请求接管、requestId 和等待布局测试通过；通知点击待车机。 |
| 16 | 自动通过 + 需实车 | 请求与 evidence 独立于 Activity，接管单测通过；真实语言切换待测。 |
| 17 | 自动通过 + 需实车 | 取消令牌、迟到 stop 和自动抑制单测通过，E2/E6/E7；广播时序待测。 |
| 18 | 自动通过 + 需实车 | 断开分类和 suppression 清除单测通过；GOC 广播顺序待测。 |
| 19 | 代码证据 + 需实车 | 三类入口最终进入 Host 同一请求门禁；开机/蓝牙真链路待测。 |
| 20 | 自动通过 + 需实车 | API 权限矩阵和 Host 权限双语布局通过；授权弹窗待设备。 |
| 21 | 代码证据 + 需实车 | 有线 route 跳过无线观察，路由切换清 VPN 状态；USB 枚举待测。 |
| 22 | 代码证据 + 需实车 | active 会话提前返回、请求所有权保护；真实重复广播待测。 |
| 23 | 自动通过 + 需实车 | GOC 修复布局和诊断跳过网络分支保留；修复后正式连接待测。 |
| 24 | 代码证据 + 需实车 | 配置 listener 增 revision，模式变化先 retire；设置页锁定行为待测。 |
| 25 | 代码证据 + 需实车 | 观察器不打开设置、不启动 Activity；后台推进需车机长时验证。 |
| 26 | 代码证据 | 请求仅进程内保存，进程重启不恢复计时器；杀进程行为仍建议实测。 |
| 27 | 自动通过 | 中英 30 图、404 文本块无重叠/截断，E10。 |
| 28 | 自动通过 + 需实车 | 主动 claim 解除 suppression，旧清理仍全局阻塞；连点待设备。 |
| 29 | 自动通过 | Wi-Fi false 时手动重试仍被 `ready==true` 门禁阻止，状态机测试通过。 |
| 30 | 代码证据 + 需实车 | `observing` 合并复查，Controller 存在时去重；真实同时触发待抓日志。 |
| 31 | 自动通过 + 需实车 | 标准候选有限降级单测通过；OEM 主页实际语义待测。 |
| 32 | 代码证据 + 需实车 | Intent 派发不当作网络成功，返回后读取实际状态；错误子页待 ROM。 |
| 33 | 代码证据 + 需实车 | 网络广播/onResume 不要求由本应用启动设置；Launcher/实体键待测。 |
| 34 | 自动通过 + 需实车 | Android 30 解析为空 fallback 单测通过；GE13 冷/热启动待测。 |
| 35 | 自动通过 | 全部 30 张状态图均有返回 GeekPlay，E10。 |
| 36 | 代码证据 + 需实车 | 返回显式 `settings/CONNECTION`；Activity 新建/复用栈待设备。 |
| 37 | 自动通过 | 设置/权限/GOC 在中栏，立即重试只在右栏；中英几何断言通过。 |
| 38 | 自动通过 | 左栏只有 GEELY，右栏只表达当前 route；所有生产状态图通过。 |

## GE13 实车人工单

| 步骤 | 精确入口 / 字段 | 目标值或动作 | 验证方式 |
| --- | --- | --- | --- |
| 1 | Host 中栏 Wi-Fi 操作 | Intent action `android.settings.WIFI_SETTINGS` | 冷启动和设置已运行两种情况下均进入 Wi-Fi 页；返回 Host。 |
| 2 | Host 中栏热点操作 | Intent action `android.settings.AP_SETTINGS` | 进入 GE13 `WifiAPView`；返回 Host 后不以 Activity result 判成功。 |
| 3 | 标准降级 1 | `android.settings.WIRELESS_SETTINGS` | 若只到设置主页，按钮文案应为“打开车机设置”，连接仍等待实际状态。 |
| 4 | 标准降级 2 | `android.settings.SETTINGS` | 页面可返回；无 handler/被拒绝时 Host 持久显示手动说明。 |
| 5 | Wi-Fi 关闭样例 | P2P 模式，关闭车机 Wi-Fi | 等待 60 秒，日志中不得出现新一轮 SPP/iAP2；右栏重试可见。 |
| 6 | 固定热点关闭样例 | `HEAD_UNIT_HOTSPOT`，热点关闭 | 不自动打开客户端 Wi-Fi；标题为检查车机热点。 |
| 7 | 并发恢复样例 | 设置返回同时连续点击立即重试 | 按 request generation 统计，最多一轮 Controller。 |
| 8 | 取消周期样例 | 等待态点击取消，保持蓝牙连接 | 重复连接广播不拉起；真正 ACL 断开后重连才恢复自动入口。 |
| 9 | 清理样例 | 连接中断并立即再次连接 | 新 Controller 只能在 `awaitClosed=true` 后出现；失败时停留清理页。 |
| 10 | USB 优先样例 | 无线等待时插入 iPhone USB | 路由切换至有线，VPN 重新征得/确认授权，不受 Wi-Fi 门禁。 |

## 回滚清单

任务前快照：
`/var/folders/00/2q_vsfg931d5661bmj6d99k40000gn/T/geekplay-host-implementation-20261002-9kpc225i`

1. 从快照按相同相对路径恢复 Host、manifest、strings、自动入口、网络 backend、
   Controller 和 `mobile/build.gradle.kts`；该快照保留任务开始时已有的导航音频改动。
2. AirPlay/VPN/Bonjour/NTP 使用快照下 `late-baseline/` 的四个文件选择性恢复。
3. 删除本轮新增的 `CarPlayBackgroundSession.kt`、`HostConnectionRequest.kt`、
   `HostNetworkSettings.kt`、`WirelessNetworkReadiness.kt` 及对应新增测试。
4. 删除 `docs/HOST-NETWORK-WAIT-*` 和 `docs/previews/host-network-wait-20261002/revision-3/`。
5. 删除根目录 `geekplay-0.2.28-host-network-recovery.apk`，不影响 0.2.27 及更早 APK。
6. 不执行 `git reset --hard`；若同一文件随后有人工改动，按函数/资源条目合并回滚。

无需回滚用户热点、配对记录、MFi 身份、数据库或外部配置；本轮没有数据迁移。

## 复盘

- 先用失败测试确认了两个实现缺口：失败设置捷径会重新出现、旧通知可留下空 Service；
  修复后全量 421 项通过。
- 原第 2 版截图把重试放在中栏，已保留为历史设计；第 3 版只使用当前生产渲染器，
  并把中英文按钮列位置作为自动断言。
- 真正的 Wi-Fi/热点互斥、OEM 设置路由、蓝牙广播顺序和平台资源释放仍必须在 GE13
  的有限测试窗口内按人工单集中验证。
