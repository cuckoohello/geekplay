# 高德兼容 HUD 广播通用化操作与验收单

日期：2026-10-02

## 1. 边界与依据

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 基准提交：`231199fa054daa9e5a984f6ded7e4165ed6d453e`
- 基准版本：`0.2.20` / `versionCode 30`
- 目标版本：`0.2.21` / `versionCode 31`
- 目标产物：`geekplay-0.2.21-amap-hud-broadcast.apk`
- 参考 APK：`Auto_9.1.0.600087_release_signed.apk`
- 参考 APK SHA-256：
  `2418635818cd3e3294cfaa66a1fcb2d94d3a903dee81956e399a960e67f07d9f`

反编译证据：

- 高德 `GuideInofDisptachAction` 创建无 component/package 的 `Intent`，写入
  `KEY_TYPE=10001` 和导航字段。
- `BroadcastConnection` 固定 Action 为 `AUTONAVI_STANDARD_BROADCAST_SEND`。
- 默认发送实现直接调用 `Context.sendBroadcast(intent)`。
- APK 全量 smali 中没有 `queryBroadcastReceivers` 调用。

本次只修改 HUD 输出适配和说明，不修改 CarPlay 导航帧解析、导航音频、蓝牙、热点、
车辆状态或 HUD 仪表协议字段。

## 2. 数据流

`CarPlay iAP2 0x5201/0x5202`
→ `RouteGuidanceState`
→ `AmapNavigationInfo`
→ `AUTONAVI_STANDARD_BROADCAST_SEND`
→ Android 向匹配 Intent Filter 的 Receiver 分发。

## 3. 变更矩阵

| 节点 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| Bridge 名称 | `EcarxHudBridge` | `AmapHudBroadcastBridge` | 实现依赖的是高德广播协议，不是 ECARX SDK | 名称与职责一致 |
| 广播寻址 | 写死 Neusoft package/receiver | 不设置 package/component 的隐式广播 | 与高德 9.1 原版行为一致 | 所有兼容 Receiver 均可接收 |
| Receiver 探测 | 发送前查询一个固定 Receiver | 不查询，直接 best-effort 发送 | 高德原版不枚举 Receiver | 无接收方时静默降级 |
| 平台门禁 | 仅 GKUI 创建 Bridge | 仅由 HUD 用户开关控制 | 协议能力不等于 GKUI 身份 | 普通 Android 也可使用 |
| 开关说明 | 指向 E01 HUD | 说明采用高德车机广播协议 | 避免误导为车型专属能力 | 用户可理解兼容边界 |

## 4. 注意事项

- `AUTONAVI_STANDARD_BROADCAST_SEND` 是高德兼容协议标识，仍需保持固定。
- 隐式广播不会返回接收方数量或显示结果；发送成功不代表仪表已显示。
- 匹配该 Action 的其他应用也可能收到下一道路、距离和 ETA 等数据。
- 为保持高德原版兼容性，本轮不增加自定义权限、包名白名单或 Receiver 枚举。
- 无接收方、Receiver 禁用或协议不兼容时，不得影响 CarPlay 主链。
- 不修改 `shared/src/main/AndroidManifest.xml`，也不新增包可见性声明。

## 5. 回滚方案

1. 使用 `git revert <发布提交> <功能提交>` 回滚，不重写历史。
2. 安装上一版 `geekplay-0.2.20-hotspot-credentials.apk`。
3. HUD 开关偏好键保持不变，无需清除应用数据。

## 6. 验收标准

- [x] 类名改为 `AmapHudBroadcastBridge`，生产源码不再引用 `EcarxHudBridge`。
- [x] HUD Intent 的 Action 为 `AUTONAVI_STANDARD_BROADCAST_SEND`。
- [x] HUD Intent 的 package 和 component 均为空。
- [x] 不调用 `queryBroadcastReceivers`，不写死 Neusoft Receiver。
- [x] 普通 Android 与 GKUI 均只由 HUD 开关决定是否创建 Bridge。
- [x] 关闭 HUD 后不创建 Bridge，不处理导航帧。
- [x] 开关说明明确采用高德车机广播协议。
- [x] 状态开始、导航更新、到达、结束及超时清理逻辑保持。
- [x] `./gradlew :shared:test :common:test` 全部通过。
- [x] `./gradlew :mobile:lintRelease` 为 0 error。
- [x] 1920x720 普通 Android 与 GKUI 设置页无重叠或文字截断。
- [x] APK 版本、签名、MFi 资产和 GOC payload 校验通过。

## 7. 真车验收

- [ ] E01：开启 HUD 后转向、距离、道路名、到达和结束状态正常。
- [ ] 非 GKUI 且支持高德广播协议的车机：同一组导航信息可显示。
- [ ] 不支持该协议的普通 Android：打开 HUD 不影响 CarPlay 连接和导航。
- [ ] 关闭 HUD：两类车机均不再收到 GeekPlay 导航广播。

## 8. 当前结果

- 功能提交：`6cef322 refactor(hud): use implicit AMap broadcasts`。
- 发布提交：本提交（`chore(release): prepare GeekPlay 0.2.21`）。
- 自动化：391 个 JVM/Robolectric 测试通过，0 failure / 0 error。
- Lint：0 error；保留 3 条与本轮无关的既有 warning。
- 公开树：`python3 scripts/check_public_tree.py` 通过。
- UI：`driving-standard-android.png` 为 1920x720，HUD 说明完整且无重叠。
- APK：`geekplay-0.2.21-amap-hud-broadcast.apk`，8,863,984 bytes，
  SHA-256 `c3ede74f6b28c3c80a45b69f014325576260b910bda8bb164c9ce8c64cd0d0ea`。
- Manifest：`com.shihab.geekplay`，`versionCode 31`，`versionName 0.2.21`，
  `minSdk 21`，`targetSdk 37`。
- 签名：v1=true、v2=true、单一 Android Debug signer；zipalign 通过。
- APK 内仅有两项 `offline-mfi` 资产，均与 `.private/auth-assets` 逐字节一致。
- GOC payload SHA-256：
  `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`。
