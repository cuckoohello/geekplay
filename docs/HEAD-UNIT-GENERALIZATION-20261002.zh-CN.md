# GeekPlay 整机通用化操作与验收单

日期：2026-10-02

## 1. 边界与基线

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 基准提交：`7ada23882ab0952f10c12ac43a6bc16d0161cf67`
- 基准版本：`0.2.17` / `versionCode 27`
- 目标版本：`0.2.19` / `versionCode 29`
- 目标产物：`geekplay-0.2.19-routing-correction.apk`
- 基线验证：`./gradlew :shared:test :common:test` 通过

本次目标是在同一个 APK 中自动识别 GKUI 与普通 Android 车机。GKUI 保留已有
GOC、E01 音频和车辆定制能力；普通 Android 只进入公开 Android API 路径。

明确不在本次范围：

- 不修改 E01 HUD 的实现、页面、开关、协议或数据字段。
- 不开发通用 HUD。
- 不增加通用 CAN、车辆状态或 Root 适配器。
- 不修改系统分区、系统应用、固件、SELinux 或车机配置。

## 2. 运行时路由

唯一平台判断依据是 `ecarx.bluetooth.service` 是否以系统应用或已更新系统应用存在。

| 能力 | GKUI | 普通 Android |
| --- | --- | --- |
| 无线蓝牙 Bootstrap | GOC LocalSocket | Android RFCOMM |
| 热点 | “车机热点”自动读取/开关；或 Wi-Fi Direct | “车机热点”人工填写/开启；或 Wi-Fi Direct |
| 导航音频 | 0..18 stream + E01 Alfus/NAVI_MIX_SWITCH | 0..18 stream + 标准 AudioFocus |
| Siri 方向盘键 | Geely VR 广播 + 通用媒体键 | 通用媒体键 |
| GOC 固件管理 | 可见且可执行 | 不探测、不展示、不执行 |
| Root 探针/接管 | 仅 GOC 固件流程按需执行 | 不探测、不执行 |
| 车辆状态 | 保留 E01 实现 | 禁用 |
| 诊断 | 通用项 + GKUI 专项 | 仅通用项 |
| HUD | 保持现状 | 不开发 |

## 3. 变更矩阵

| 字段/节点/流程 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 平台能力判断 | 各入口零散判断 | 单一能力画像统一路由 | 防止漏掉私有 API | 普通 Android 不触碰 GKUI 能力 |
| GOC 固件启动恢复 | 可能按历史偏好恢复 | 先验证 GKUI，非 GKUI 清除待恢复状态 | 避免 Root/GOC 副作用 | 仅 GKUI 保留自动恢复 |
| GOC 固件 UI | 页面恢复时可触发探测 | 非 GKUI 不加载、不展示、不操作 | 避免私有文件与 Root 探测 | 普通 Android 设置页更精简 |
| 导航音频混音 | 启动时总是尝试 E01 策略 | 仅 GKUI 调用 E01 策略 | `Alfus` 与系统设置是 OEM 私有能力 | 普通 Android 使用标准焦点 |
| 导航音频流选择 | 所有设备可选 stream 0..18 | 所有设备继续可选 0..18 | 该能力不是 GKUI 独占 | 普通 Android 也保留用户选流 |
| 强制音量控制流 | 所有设备反射调用隐藏 API | 仅 GKUI 调用 | 隐藏 API 兼容风险 | 普通 Android 无反射依赖 |
| Geely VR 广播 | Manifest 常驻，接收后执行 | Receiver 内 GKUI 硬门禁；普通设备隐藏 OEM 开关 | 广播属于 OEM 契约 | 通用媒体键仍可触发 Siri |
| 热点模式 | 技术实现直接暴露为三种选项 | 页面固定为“车机热点 / Wi-Fi Direct”两项 | 用户不应理解内部适配器 | 两类车机操作模型一致 |
| 车机热点 | 全平台调用隐藏 SoftAP | GKUI 自动读写；普通设备人工填写并打开系统热点 | 隐藏 API 在标准系统不可用 | 普通设备无需系统签名 |
| 诊断导出 | 含 GOC/MTK/系统属性/隐藏热点项 | 非 GKUI 省略全部 OEM 项 | 防止无意义探测与噪声 | 报告按平台聚焦 |
| CarPlay 身份 | 固定 GEELY 设备信息 | 普通 Android 默认 GeekPlay；GKUI 保留 GEELY 默认值 | 去除非 GKUI 伪装 | 已保存用户值不覆盖 |
| 品牌界面 | 全平台显示 Geely 默认身份/标识 | GKUI 保留；普通 Android 使用 GeekPlay 中性默认值 | 与实际车机一致 | 用户自定义内容保持 |

## 4. 实施步骤

1. 新增不可变的平台能力画像，所有 OEM 路径从该画像取得开关。
2. 为 GOC 固件管理、Root 探针、启动恢复、后台停止和自动连接增加入口硬门禁。
3. 全平台保留 0..18 导航 stream；只隔离 GKUI 的 Alfus、混音设置和隐藏音量控制。
4. 保留 Geely VR Receiver，但在执行前做 GKUI 门禁；补齐通用媒体键 Siri 命令。
5. 用户侧固定为车机热点和 Wi-Fi Direct 两种模式；车机热点内部按平台选择自动或人工实现。
6. 按平台裁剪诊断内容和设置页面。
7. 将非 GKUI 默认品牌与 CarPlay 身份改为 GeekPlay，同时保留现有用户设置。
8. 执行专项测试、全量测试、Lint、API 兼容、UI 和 APK 校验。
9. 功能提交后再递增版本并生成独立发布提交。

## 5. 注意事项

- 禁止把 `.private/auth-assets` 内容、签名材料或诊断中的真实设备标识提交到 Git。
- 不用蓝牙失败跨栈回退；平台选定 GOC 或 RFCOMM 后保持单一路径。
- 普通 Android 路径不得反射调用隐藏 Wi-Fi、音频或 GKUI API。
- 人工热点只负责验证现有网络，不代表 APK 获得了创建热点的系统权限。
- Wi-Fi Direct 可用性和厂商实现存在差异，失败必须给出人工热点入口。
- 不删除或重写既有用户偏好；只对未设置值使用平台默认值。
- 本次不改任何 HUD 文件；最终以 `git diff --name-only` 复核。

## 6. 回滚方案

代码回滚：

1. 保留功能提交和发布提交哈希。
2. 使用 `git revert <发布提交> <功能提交>` 生成可追踪回滚，不重写历史。
3. 重新执行全量测试和 Lint。

车辆回滚：

1. 停止 GeekPlay 后安装上一稳定版 `geekplay-0.2.17-dual-bluetooth.apk`。
2. 不清除应用数据，以保留蓝牙、热点、显示和身份设置。
3. 若 GKUI 正处于临时 GOC 测试，必须先由当前版本的恢复动作还原原厂进程，再降级 APK。
4. 普通 Android 仅需在系统设置关闭 Wi-Fi Direct 分组或用户自建热点。

## 7. 验收清单

### 7.1 静态与自动化

- [x] `GkuiPlatform` 仍只依据 `ecarx.bluetooth.service` 系统应用标志。
- [x] 普通 Android 的启动、连接、停止、诊断和设置流程不调用 GOC/Root API。
- [x] 普通 Android 热点路径不调用隐藏 SoftAP API。
- [x] 普通 Android 音频路径不调用 Alfus、`NAVI_MIX_SWITCH` 或隐藏音量 API。
- [x] Geely VR Receiver 在非 GKUI 上无副作用。
- [x] 既有 GKUI GOC、E01 音频、车辆状态能力保持。
- [x] HUD 源码和资源无 diff。
- [x] `./gradlew :shared:test :common:test` 全部通过。
- [x] `./gradlew :mobile:lintRelease` 为 0 error。
- [x] `python3 scripts/check_public_tree.py` 通过。

### 7.2 页面与样例

- [x] API 23 普通 Android：不显示 GOC 固件、Root、Geely VR 专项选项。
- [x] API 23 普通 Android：只显示车机热点和 Wi-Fi Direct，默认 Wi-Fi Direct。
- [x] API 23 普通 Android：导航音频显示并保存 0..18 stream。
- [x] GKUI 样例：GOC 固件、E01 导航混音和 Geely VR 设置仍显示。
- [x] 1920x720 设置页各分类无重叠、截断或不可达控件。
- [x] 现有用户已保存的名称、制造商、型号、图标设置升级后不变化。

### 7.3 APK

- [x] APK 为 `versionCode 29` / `versionName 0.2.19` / `minSdk 21`。
- [x] APK 文件名为 `geekplay-0.2.19-routing-correction.apk`，不覆盖旧产物。
- [x] v1/v2 签名有效且 signer 唯一。
- [x] APK 内仅含预期的两项本地 MFi 资产且与输入逐字节一致。
- [x] GOC payload SHA-256 保持 `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。

### 7.4 真车待验

- [ ] E01：有线、GOC 无线、GOC 临时测试/恢复、导航混音、VR Siri。
- [ ] 普通 Android 5.1：有线、RFCOMM、Wi-Fi Direct、人工热点。
- [ ] 普通 Android 12+：附近设备权限、RFCOMM、Wi-Fi Direct。
- [ ] 两类车机：电话、Siri、导航播报、媒体焦点、后台重连和断开清理。

## 8. 实施结果

- 功能提交：`0535476 feat(platform): isolate GKUI-specific integrations`。
- 语义修正提交：`bf42b31 fix(platform): align hotspot and audio routing`。
- 发布提交：本提交（`chore(release): prepare GeekPlay 0.2.19`）。
- 自动化：385 个 JVM/Robolectric 测试通过，0 failure / 0 error。
- Lint：0 issue / 0 error。
- 公开树：`python3 scripts/check_public_tree.py` 通过。
- UI：已人工检查 `connection-android-rfcomm.png`、`connection-no-bluetooth-iphone.png`、
  `audio-standard-android.png`、`migration-audio-navigation.png` 和
  `migration-diagnostics.png`，均为 1920x720，无重叠或文字截断。
- HUD：`git diff --name-only` 未包含 HUD 源码、资源或文档。
- `0.2.18` 已因热点展示为三模式且错误限制通用导航 stream 而停止交付；文件保留，
  不覆盖、不作为最终产物。
- APK：`geekplay-0.2.19-routing-correction.apk`，8,860,438 bytes，
  SHA-256 `bb45f7f28e9dd4964ad3f5d4ab40c5254f9c252780eb82ecb2604c32a78b32a2`。
- Manifest：`com.shihab.geekplay`，`versionCode 29`，`versionName 0.2.19`，
  `minSdk 21`，`targetSdk 37`。
- 签名：v1=true、v2=true、单一 Android Debug signer；本机未配置独立 release keystore。
- 资产：APK 内仅有两项 `offline-mfi` 资产，均与 `.private/auth-assets` 逐字节一致；
  GOC payload SHA-256 为
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。
- 真车项目保持未勾选，不以 Robolectric 或静态结果代替。
