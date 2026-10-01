# GeekPlay 上游功能迁移操作单

## 边界与基线

- 用户要求：除 H.265 专项修复外迁移已列出的有效改进；重要功能各自独立 commit。
- GeekPlay 基线：`66917a9d8ab05ee41d47e2af04d37443039739fd`，分支 `feat/e01-wireless-on-7b3667c`。
- 独立实施工作区：`../WirelessDiPlay-migration`，分支 `feat/e01-upstream-migration-20261001`。
- xcertplay：`../play/xcertplay`，`master`，`17c92439413638dfd1d7f91d7e1c2e7358398762`。
- DiPlay：`../play/DiPlay`，`main`，`f2d06951b4e8114dbb62f551c12a32a845a3042f`。
- 两个上游引用已在线 fetch 核对。原工作区 `GeekPlayActivity.kt` 有 staged/unstaged 修改，迁移提交不能混入用户改动。
- 保留 API 21、GOC LocalSocket、ECARX/HUD、E01 音频焦点/路由、本地 MFi、GOC 临时验证与固件操作。
- 不迁移 H.265 缺配置专项修复、BYD 硬件数据源、Android 10/16 专项 P2P API 修复、停驻视频播放、远端 MFi 或 automotive 模块。
- 不涉及 TCC、Viking、Monad，不操作车机 `/system`，不执行车机重启。本轮重启策略仅保留既有实现。

## 流程与变更矩阵

现有无线流程：本地 MFi → GOC SPP → 热点与 AirPlay → 蓝牙 iAP2 控制。
现有控制循环默认 60 秒到期，或蓝牙通道关闭后，都清理热点和 AirPlay。
迁移后：建链仍限时；正常控制持续运行；Wi-Fi iAP2 可接管蓝牙控制；未请求隧道时保持有效会话。

| 功能 / 独立提交 | 前 | 后 | 来源 / 原因 | 影响与注意事项 |
| --- | --- | --- | --- | --- |
| 无线控制期限 | 60 秒约束完整控制生命周期 | 建链限时，运行期按次轮询和发送超时 | xcertplay `16e9662` | 保留车辆状态上报；不把无上限等待引入建链 |
| 双向隧道和无线交接 | Type-130 接收落到空回调，蓝牙 EOF 拆链 | 双向 iAP2，SETUP 回包后接入；按会话代次保留有效 Wi-Fi 会话；隧道可选 | xcertplay `1c386f8`、`de9647f`；DiPlay `885dffb` | 保留 GOC，只有真正交接完成才主动关蓝牙；真实断网仍恢复；临时验证早停不进入该流程 |
| H.264 解码配置回退 | 硬解配置失败后无替代配置 | 调优硬解 → 最小格式 → 可用软解 | DiPlay `260a5a0` | 按 API 21 能力检测；不引入 H.265 新功能 |
| 接收与播放诊断 | 少量事件日志 | RTP 丢包/间隔、处理与播放队列指标；FPS/延迟等可选诊断 | DiPlay `b946745`；xcertplay `0c583ef`、`9b3f53b` | 禁止输出密钥、原始协议包和音频内容；高级 API 必须做版本判断 |
| 音频流隔离及声道预览 | 音频主要按 type 管理 | 按 session/type/audioType 管理；预览选定输出 | DiPlay `e0aa67a` | 保留 E01 导航 STREAM/Alfus 策略、共享焦点和原方控逻辑 |
| 主媒体缓冲 | 固定容量和预缓冲 | 主媒体缓冲 100–1000ms 可配置，100ms 步进 | xcertplay `7eb08ff`、`17c9243` | 两笔来源一起迁移；不延迟电话/Siri/导航 |
| 定位连续上报 | 蓝牙/Wi-Fi 请求状态不共享，按循环重复发送 | 跨链路请求延续、每条链路最多每秒一次、双向 STOP 同步；USB 复用节流 | DiPlay `82bf357`、`1c72c0b`、`a2527b1` | 确保控制器传入本地 provider；保留本地时间兼容实现与车辆数据来源 |

## 执行步骤

新增本地配置均存放于应用 `shared_prefs/xcertplay_airplay.xml`，通过界面修改，无跨系统配置操作：

| 字段 | 前 | 后 / 默认值 | 原因 / 影响 | 验证方式 |
| --- | --- | --- | --- | --- |
| `media_metrics_enabled` | 无 | Boolean，`false` | 可选投屏 FPS/本机延迟曲线 | 设置 → 诊断开启；返回投屏观察曲线；关闭后移除 |
| `audio_diagnostics_enabled` | 无 | Boolean，`false` | 可选音频接收/播放统计，不启用录音 | 开启后日志包含 `Receive: audio` / `Audio:` 五秒摘要；关闭后停止新增 |
| `media_audio_channel` | 无 | Int，`0`；0 自动，1–10 标准 STREAM | 媒体独立输出，越界回到自动 | 设置 → 音频 → 媒体输出及试听；下次连接生效 |
| `audio_focus_enabled` | 无 | Boolean，`false` | 非导航流共用焦点，电话/Siri/音乐依次优先 | 两路媒体只请求一次；退出最后一路才放弃；下次连接生效 |
| `navigation_audio_stream_type` | 0–18，默认 10 | 保留 | E01 的 0 是实际 STREAM，不套用上游“0 自动”；API 21 及较新系统都按选定 STREAM 输出 | 保留导航测试音、Alfus 和焦点回归 |
| `main_media_audio_buffer_duration_ms` | 无 | Int，100–1000，步进 100，默认 100 | 仅 type 100/102 且 audioType=media 增加预缓冲；另留 200ms 接收余量，受系统最小容量约束 | 设置 → 音频 → 主媒体缓冲；持久化、PCM 容量、短缓冲启动与非主媒体回归；下次连接生效 |
| `mobile.defaultConfig.versionCode` / `versionName` | 21 / `0.2.11` | 22 / `0.2.12` | 迁移交付必须顺延版本，禁止覆盖既有 APK | `apkanalyzer manifest version-*` 与文件名核对 |
| `releaseTag` | `listener-reboot` | `upstream-wireless` | 文件名明确标识本次上游迁移用途 | 根目录生成 `geekplay-0.2.12-upstream-wireless.apk` |

1. 在独立工作区按上表顺序实现，各组只提交关联生产、测试、资源文件。
2. 对复杂协议时序、生命周期、有限状态和音频隔离编写行为回归；纯文案不用额外测试。
3. 每组定向验证通过后提交，提交描述记录来源 commit 和 E01 适配。
4. 完成后统一运行 shared/common 测试与 `:mobile:lintDebug`，检查 API 21 兼容。
5. 保存原工作区 staged/unstaged 内容再 fast-forward 合回，恢复用户修改及暂存状态，并核对差异。
6. 最后递增版本与用途标签，使用 `.private/auth-assets` 构建鉴权 APK，不覆盖已有根目录 APK。
7. 核验 manifest 版本/minSdk、v1/v2 签名、GOC SHA、MFi 资产一致性和公开树；输出最终提交清单。

## 验收清单

- [ ] 无线鉴权/识别阶段超时仍失败；成功后跨越原 60 秒期限不会结束正常会话。
- [ ] 接收轮询超时继续；EOF 和真实异常仍有明确状态。
- [ ] Type-130 SETUP 响应发送完才启动双向 iAP2；event channel 未就绪可有界等待。
- [ ] 蓝牙引导关闭后，有效 Wi-Fi 会话保持；无交接证据的关闭仍失败。
- [ ] 无 Type-130 请求时不按强制隧道期限拆掉有效会话。
- [ ] 旧会话/代次的回调不清理新会话；主动结束释放所有链路。
- [ ] H.264 各配置尝试失败都释放 codec，全部失败仍可诊断。
- [ ] RTP 序号回绕、丢包、重复和统计窗口正确；诊断开关不会改变媒体行为。
- [ ] 相同 type 的不同 audioType 不互相覆盖；结束旧会话不会关闭新会话音频。
- [ ] 声道预览正确释放 AudioTrack/焦点，保留 E01 导航和方控回归。
- [ ] 媒体缓冲上下界、步进、实际 PCM 容量及持久化一致；非主媒体不受设置影响。
- [ ] 定位请求在 Wi-Fi 接管后延续；突发消息不产生高频定位；任一链路 STOP 同步生效。
- [ ] GOC 临时测试仍只验证 SPP；固件 listener 超时保留候选并重启的策略不变。
- [ ] 全量测试、lint、API 21/1920×720 页面回归及 APK 校验通过。
- [ ] 真车：固定热点/P2P 分别稳定运行至少 30 分钟；音乐、导航、Siri、电话、返回系统页面与主动断连重连通过。

开发机通过不等于真车通过，未接入硬件的条目必须保持未验证。

## 回滚

- 每个重要功能独立 commit，可逆序 `git revert <功能提交>`；有依赖的后续功能先撤销。
- 合回前保留用户 staged/unstaged 快照，禁止 `reset --hard`、覆盖式 checkout 或提交用户暂存内容。
- 软件回退保持当前应用数据与本地鉴权；旧 APK 和固件原始备份保留，不自动覆盖。
- GOC 固件操作逻辑不属于本次迁移变更，不执行固件回退。

## 测试流程记录

- 技能：bits-unit-test-gen；Step1 已运行 prepare_test.sh，EXEC_SOURCE 为空。
- 语言/工具：Kotlin、Android Gradle、JUnit4；common 已使用 Robolectric，shared 以纯 JVM fake/实际协议对象为主。
- 无项目级 AGENTS/CLAUDE 单测约定；沿用相邻测试风格。
- Step6 覆盖率未设数值门禁，按技能 skip；仍执行完整行为回归与 lint。
- 测试技能默认不改生产代码的约束由本次用户明确的功能迁移授权覆盖；不能靠削弱断言使真实缺陷消失。
- 每组测试按生成 → 执行 → 归因/修复记录，最终报告区分静态依据、开发机测试和真车未验证项。
