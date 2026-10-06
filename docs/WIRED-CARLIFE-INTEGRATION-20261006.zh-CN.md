# 有线 CarLife 集成与验收手册

## 1. 任务边界

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 目标基线：`dadb606646c17991901a672ce3d4d4a0a62cc96f`
- CarLife SDK：2.1.8
- SDK DEX SHA-256：
  `2460b2e89736953ed8d61982fb1adfb6090b26b1a025d646081b58a6d2a63abb`
- 不纳入本次变更：
  - `docs/GEELY-E01-AUDIO.md`
  - `docs/GEELY-E01-DISPLAYS.md`

有线设置只保留三个选项：

1. 自动识别
2. 仅 CarPlay
3. 仅 CarLife

自动模式下，iPhone 使用有线 CarPlay，已识别的 Android 手机使用有线
CarLife。未知 USB 外设和单接口 U 盘保持静默。

## 2. 输入、输出与数据流

### 2.1 输入

- USB attach/detach 与权限广播。
- USB VID/PID、制造商/产品描述符和接口类型。
- 持久化字段 `xcertplay_airplay/wired_projection_mode`。
- CarLife 手机端协议版本、设备信息、鉴权、H.264、音频和触控状态。

### 2.2 输出

- Apple 设备路由到 `CarPlayHostActivity`。
- Android 手机路由到 `CarLifeHostActivity`。
- CarLife 视频、音频和触控由哈希锁定的 SDK DEX 处理。
- 连接页显示阶段、稳定错误码、脱敏详情和重试入口。

### 2.3 数据流

```text
USB_DEVICE_ATTACHED
  -> UsbProjectionRouterActivity
  -> 模式 + 设备分类
     -> Apple                         -> CarPlayHostActivity
     -> AUTO + 已识别 Android 手机    -> CarLifeHostActivity
     -> CARLIFE_ONLY + 非 Apple 设备  -> 排除 U 盘后尝试 CarLife
     -> 未知设备 / 单接口 U 盘        -> 静默
  -> USB permission
  -> AOA 51/52/53
  -> Google accessory 重枚举
  -> CarLife 协议、鉴权、媒体与触控
```

## 3. 路由矩阵

| 模式 | iPhone | 已识别 Android 手机 | 未知非 Apple | 单接口 U 盘 |
|---|---|---|---|---|
| 自动识别 | CarPlay | CarLife | 静默 | 静默 |
| 仅 CarPlay | CarPlay | 静默 | 静默 | 静默 |
| 仅 CarLife | 静默 | CarLife | 尝试 CarLife | 静默 |

自动模式识别以下 Android VID：

| 厂商 | VID |
|---|---|
| Google | `0x18d1` |
| Huawei | `0x12d1` |
| Honor | `0x339b` |
| OPPO | `0x22d9` |
| Xiaomi | `0x2717` |
| OnePlus | `0x2a70` |
| vivo | `0x2d95` |

描述符包含 `HUAWEI` 或 `HONOR` 时也视为 Android 手机。

通用 AOA `18d1:2d0x` 只有满足以下任一条件才在自动模式进入 CarLife：

- 当前处于 30 秒 CarLife 重枚举窗口；
- 描述符包含 `Baidu` 或 `CarLife`。

没有归属证据的通用 AOA 设备保持静默。

## 4. CarLife 运行资产

| 字段 | 目标值 |
|---|---|
| SDK 路径 | `mobile/src/main/assets/carlife/carlife-sdk-2.1.8.dex` |
| SDK SHA-256 | `2460b2e8...3abb` |
| 提示音 | `mobile/src/main/assets/bdspeech_recognition_start.pcm` |
| `channel` | `20352101` |
| `CONNECT_TYPE` | `2` |
| `VEHICLE_PROTOCOL_VERSION` | `4` |
| 显示上限 | `1920x1080 @ 30 fps` |

构建期必须校验 DEX 和 PCM 哈希。DEX 复制到应用私有 code-cache 后设为只读，
再由 `DexClassLoader` 加载。

## 5. 变更矩阵

| 对象 | 变更前 | 变更后 | 原因 | 影响 |
|---|---|---|---|---|
| 有线模式 | 四个选项 | 自动/CarPlay/CarLife | 删除废弃协议入口 | 旧废弃值回退自动 |
| Android 默认路由 | 厂商分流 | 已识别 Android 全部 CarLife | 单一 Android 协议 | OPPO/Xiaomi 等改走 CarLife |
| USB target | 三种协议目标 | CarPlay/CarLife/None | 收敛状态空间 | `when` 分支减少 |
| AOA 归属 | 两套重枚举标记 | 仅 CarLife 标记 | 删除废弃状态 | 无归属 AOA 静默 |
| 会话互斥 | 多 Android Host | CarPlay 与 CarLife | 单一 Android Host | 协调器简化 |
| 本地证书 | 构建可注入 `ccd.data` | 物理删除并加入拒绝清单 | 防止遗留资产入包 | 外部目录残留会构建失败 |
| UI 文案 | 四协议描述 | CarPlay/CarLife | 与实际能力一致 | 中英文同步 |

## 6. 实施步骤

1. 删除废弃 Host、Renderer、协议包、测试、脚本和专属手册。
2. 删除废弃 target、routing mode、持久化 enum 和设置按钮。
3. 将支持的 Android VID 在自动模式统一路由到 CarLife。
4. 保留未知 USB、U 盘和无归属 AOA 的静默边界。
5. 简化 CarPlay/CarLife 会话互斥。
6. 删除本地废弃证书并增加构建拒绝门禁。
7. 更新中英文资源、活跃文档和路由测试。
8. 执行引用清零、全量测试、lint、release 构建和 APK 内容校验。

## 7. 注意事项

- 自动模式不能把所有非 Apple USB 都当作 Android 手机。
- Google VID 同时用于 Pixel 和 AOA，必须先判断 AOA product ID。
- AOA detach/attach 属于正常重枚举，30 秒窗口内不能显示物理拔线错误。
- CarLife SDK 关闭时必须释放 USB、媒体、Receiver 和代理对象。
- 日志不得记录 USB 序列号、bus path、手机名或完整描述符。
- 本地 `offline-mfi` 资产属于 CarPlay，不在本次删除范围。

## 8. 回滚方案

本轮使用单一提交：

```bash
git revert <remove-legacy-android-projection-commit>
```

Git 回滚可恢复代码、脚本和文档。已物理删除且未受 Git 管理的
`.private/auth-assets/ccd.data` 不会自动恢复。

旧持久化模式值不会被覆写；回滚后仍可由旧版本重新识别。

## 9. 验收标准

### 9.1 静态与自动化

- [x] 设置页只显示自动、CarPlay、CarLife。
- [x] 旧废弃持久化值解析为自动模式。
- [x] 七类 Android VID 在自动模式进入 CarLife。
- [x] iPhone 在自动模式进入 CarPlay。
- [x] 未知 USB、单接口 U 盘和无归属 AOA 保持静默。
- [x] CarLife AOA 描述符和重枚举窗口正确回流。
- [x] 源码、Manifest、资源和 APK 不含已删除协议实现。
- [x] APK 不含 `ccd.data`。
- [x] 全量测试、`lintRelease` 和正式签名构建通过。

### 9.2 E01 实车

- [ ] AUTO + iPhone：只进入 CarPlay。
- [ ] AUTO + Huawei/Honor：进入 CarLife。
- [ ] AUTO + OPPO/Xiaomi/OnePlus/vivo：进入 CarLife。
- [ ] CarPlay-only + Android：保持静默。
- [ ] CarLife-only + iPhone：保持静默。
- [ ] CarLife-only + U 盘：保持静默。
- [ ] AOA 重枚举后继续同一 CarLife 会话。
- [ ] H.264 首帧、音频、触控和比例正确。
- [ ] 拔线、心跳超时和连续连接 10 次无资源残留。

## 10. 错误码

| 错误码 | 含义 | 可重试 |
|---|---|---|
| `CL-001` | SDK 资产缺失 | 否 |
| `CL-002` | SDK 完整性校验失败 | 否 |
| `CL-003` | SDK 加载失败 | 否 |
| `CL-101` | USB 权限未授予 | 是 |
| `CL-102` | 手机不支持 AOA | 是 |
| `CL-103` | AOA 重枚举超时 | 是 |
| `CL-201` | 协议握手超时 | 是 |
| `CL-202` | 协议版本不兼容 | 否 |
| `CL-203` | 鉴权失败 | 否 |
| `CL-204` | 手机不支持 CarLife | 否 |
| `CL-205` | 手机投屏权限未允许 | 是 |
| `CL-301` | USB 已断开 | 是 |
| `CL-302` | 心跳超时 | 是 |
| `CL-401` | 视频或音频启动失败 | 是 |
| `CL-900` | 未分类内部错误 | 是 |

模拟器不能证明真实 USB AOA、手机端鉴权、媒体和触控结果。第 9.2 节必须在
E01 实车窗口完成。

## 11. 本轮验证记录

日期：2026-10-06。

- `./gradlew test`：541 项，0 failure，0 error，0 skipped。
- `./gradlew lintRelease`：通过。
- `./gradlew assembleRelease`：通过。
- 源码与资源扫描：
  - 已删除协议包、Host、Renderer、Manifest 入口、文案、测试和脚本。
  - 本地 `.private/auth-assets/ccd.data` 已物理删除。
  - 外部认证资产目录若包含 `ccd.data`，构建门禁会拒绝打包。
- UI 截图：
  - 中文 `1920x720` 仅显示自动、CarPlay、CarLife。
  - 中文 `800x480` 三个有线选项无截断。
- 正式 APK：
  - `geekplay-0.2.65-remove-legacy-android-projection.apk`
  - SHA-256：
    `8e2750e52b45f2bc6b579fa98509ceb9d168cbc90801ec5580f4839f730ef395`
  - `versionCode=75`，`versionName=0.2.65`，`minSdk=21`，`targetSdk=37`
  - APK 不含已删除类、Activity 或 `ccd.data`。
  - CarLife SDK DEX SHA-256：
    `2460b2e89736953ed8d61982fb1adfb6090b26b1a025d646081b58a6d2a63abb`
  - v1/v2 签名通过。
  - 证书 SHA-256：
    `c963d635b0cbad92a64aa2ef79734d4c2a4c3a506dc32d6ccbe2da509552b6c8`
