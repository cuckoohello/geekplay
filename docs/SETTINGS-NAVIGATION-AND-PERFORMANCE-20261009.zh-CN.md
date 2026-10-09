# GeekPlay 设置侧栏与弱性能车机优化手册

日期：2026-10-09

## 1. 基线与边界

- 仓库：`cuckoohello/geekplay`
- 分支：`fix/carlife-cl207-profile-fallback`
- 本轮基线：`3e047ab51e4efe29774527bc264816d0d3bf20e6`
- 目标：优化设置页左侧导航比例，并消除功能未使用时的 GPS、主题监听和 HUD
  周期唤醒。
- 不改变：协议开关默认值、现有偏好键、GPS/主题/HUD 报文格式、发布版本号。
- 发布门禁：PR #7 保持 Draft；不合并、不打 tag、不运行 R2 发布。

## 2. 证据与数据流

### 2.1 设置侧栏

当前每个分类使用 `height=0 + weight=1`，五个条目均分整列高度。1920×720 时左栏占
20%（384dp），选中条目接近 130dp 高，而文字仅 18sp；800×480 时按钮仍被纵向拉伸，
造成字体、留白和选中框比例失衡。

目标结构：

```text
固定约束侧栏（176..288dp）
  -> 16dp 内边距
  -> 5 × 56dp 分类行，6dp 间距
  -> 选中项：低对比背景 + 4dp 绿色标记
  -> 剩余空间
  -> 子页返回按钮
```

### 2.2 按需资源

```text
CarLife GPS
  旧：Established -> GpsStatusMonitor.observe -> GPS + 卫星 + NMEA 持续采集
  新：Established AND 手机发送 GPS START -> observe
      手机发送 STOP -> 立即 close subscription

CarPlay GPS
  旧：MFi 就绪 -> prewarm provider -> GPS/fused/network 持续采集
  新：手机发送 iAP2 StartLocationInformation -> provider.start
      StopLocationInformation -> provider.stop

CarLife 主题
  旧：session 构造 -> 注册 SharedPreferences + ComponentCallbacks
  新：Established -> 首次同步并注册回调

CarLife HUD
  旧：Established -> 每 1 秒唤醒检查过期，导航为空时仍持续
  新：收到 SHOW/UPDATE -> 安排一次 30 秒过期任务
      UPDATE 重排任务，HIDE/STOP/close 取消任务
```

## 3. 变更矩阵

| 节点 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 设置侧栏宽度 | 屏幕宽度固定占比 20% | `(screenWidthDp × 16%)`，限制在 176..288dp | 宽屏避免侧栏过宽，紧凑屏保留英文标记与文字宽度 | 工作区获得更多有效宽度 |
| 分类按钮高度 | 通过 weight 均分全高 | 固定 56dp，条目间 6dp | 消除字体与按钮区域失配 | 点击区域仍满足车机触控 |
| 分类选中态 | 大面积描边框 | 低对比底色、4dp 绿色左标记、17sp 中等字重 | 降低视觉噪声并明确层级 | 点击与路由不变 |
| CarLife GPS | Established 后始终订阅 GPS | 仅本地允许且手机 START 后订阅；STOP 立即退订 | GPS、卫星状态和 NMEA 均有持续成本 | 报文与 1 秒发送频率不变 |
| CarPlay GPS | 进入手机发现前预热 | 仅 iAP2 START 后启动 | 未请求位置时不应持有三类定位源 | 手机请求后的行为不变 |
| CarLife 主题监听 | session 构造即注册 | Established 后注册 | 未连上手机时监听和任务无输出 | 首次及变化发送规则不变 |
| CarLife HUD 过期检查 | 每秒固定调度 | 有导航时单次延迟任务 | 无导航时不唤醒 CPU | 30 秒清理语义不变 |

## 4. 已审计但本轮保留

| 路径 | 保留原因 |
| --- | --- |
| CarPlay `AmapHudBroadcastBridge` 1 秒调度 | 当前同时承担向原车 AMap 广播的持续重发，不只是过期检查；删除可能导致 HUD 数据过早消失 |
| `E01VehicleStatusProvider` 10 秒轮询 | iAP2 Identification 需要先根据有效读数缩减能力声明；延迟到手机 START 会改变声明内容 |
| CarLife 心跳、无线 watchdog、七路 TCP worker | 仅在真实会话中运行，分别承担协议保活、掉线检测和独立媒体通道 |
| 音视频与麦克风线程 | 均由对应流 INIT/START 创建，并在 STOP/close 回收 |

## 5. 实施步骤

1. 将设置侧栏改为有上下限的固定宽度，分类行改为固定高度和稳定间距。
2. 新增统一的分类行背景与左侧选中标记，不改变测试使用的文字点击入口。
3. 将 `DefaultCarLifeGpsPublisher` 改为 Established/手机请求双门控，STOP 释放订阅。
4. 本地位置共享关闭时由 CarLife GPS factory 返回 NoOp publisher。
5. 删除 CarPlay `startPhone()` 的位置预热，保留 `Iap2LocationReporter` 按 START 启动。
6. CarLife 主题回调推迟到 Established；close 仅注销已注册回调。
7. CarLife HUD 改为导航事件驱动的单次过期任务。
8. 更新单测，生成中英文 1920×720 与 800×480 截图并逐张检查。
9. 运行 Python、全量 Android 单测、debug/release lint 与本地签名构建。
10. 更新 APK 内置 0.2.94 变更说明，提交并推送 Draft PR #7。

## 6. 注意事项

- CarLife GPS START 可能先于 Established，也可能后于 Established；必须支持两种顺序，
  只有两个条件同时满足才订阅。
- GPS STOP 必须关闭 `GpsStatusMonitor` subscription；当它是最后一个观察者时，
  `GpsStatusMonitor` 会移除 GPS location、卫星状态、NMEA 和 fix expiry。
- 主题首次状态仍在 Established 同步发送，监听注册不能导致重复发送。
- HUD UPDATE 必须取消并重排旧过期任务；旧任务不得清除较新的导航。
- 不减少侧栏文字点击范围；分类 TextView 本身继续持有点击监听。
- 不删除根目录历史 APK，不改版本号，不覆盖已发布 R2 对象。

## 7. 回滚

- UI：恢复 `buildWideSettingsScreen()` 的 20% 权重和分类 `weight=1` 参数。
- CarLife GPS：恢复 `start()` 立即订阅；风险是重新出现无请求 GPS 常驻采集。
- CarPlay GPS：恢复 `startPhone()` 预热块；协议行为不受版本迁移约束。
- 主题：恢复构造期回调注册。
- HUD：恢复 `scheduleWithFixedDelay`；30 秒清理结果相同，仅功耗不同。
- 所有偏好键和协议报文保持不变，因此回滚不需要数据迁移。

## 8. 验收标准

### UI

- [x] 1920×720 侧栏宽度不超过 288dp，分类行均为 56dp。
- [x] 800×480 侧栏宽度至少 176dp，英文 `Connection` 等最长分类无截断。
- [x] 选中项的绿色标记、文字和底色垂直居中，无大面积空框。
- [x] 中英文主页面及子页均无文字截断、重叠或路由失效。

### 性能

- [x] CarLife Established 但手机未 START GPS：`GpsStatusMonitor.observe` 调用数为 0。
- [x] GPS START 后恰好一个 subscription；重复 START 不重复订阅。
- [x] GPS STOP 后 subscription 关闭；再次 START 可重新订阅。
- [x] 本地位置共享关闭时 CarLife factory 不创建真实 GPS publisher。
- [x] CarPlay provider 在 iAP2 START 前不启动，START/STOP 行为由 reporter 测试覆盖。
- [x] CarLife 主题在 Established 前不注册/执行变化任务。
- [x] CarLife HUD 在无导航时无周期任务；SHOW/UPDATE 后仅保留一个过期任务。

### 回归

- [x] Python update manifest 测试通过。
- [x] `common`、`shared` 全量单测 0 failure。
- [x] debug/release lint 0 error，两个 APK 均成功生成。
- [x] APK 仍为 `104 / 0.2.94`、minSdk 21、固定签名线和两项 MFi 资产。
- [ ] Draft PR CI 成功；未触发 merge、tag 或 R2。

## 9. 本地验收结果

- Python 发布清单测试：6 项通过。
- Android 单元测试：`common` 457 项、`shared` 352 项，0 failure、0 error。
- Debug/release lint：0 error。
- Debug/release APK 分别输出到
  `mobile/build/outputs/apk/debug/geekplay-0.2.94.apk` 与
  `mobile/build/outputs/apk/release/geekplay-0.2.94.apk`。
- 两个 APK 均为 `com.shihab.geekplay`、`104 / 0.2.94`、`minSdk 21`，
  v1/v2 签名证书 SHA-256 为
  `1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871`。
- Release APK 内两项 MFi 资产与本地输入逐字节一致，未包含 JKS、PKCS#12、
  PEM 或额外密钥容器；内置 0.2.94 中英文变更均非空。
- 中英文 1920×720 与 800×480 截图位于
  `common/build/reports/settings-*.png`，已逐张检查。
- APK 内含 Git revision，任何验收文档提交都会改变最终 APK 哈希；最终 HEAD
  重建后的大小、SHA-256 和嵌入 revision 记录在 Draft PR #7 验证区。
