# CarPlay Phase 2：Now Playing 与 artwork

## 基线与边界

- 目标分支：`feat/e01-wireless-on-7b3667c`
- 基线 commit：`5b1e20d060858179f14b1efb5fb6450d289105ff`
- 交付版本：`versionCode=40` / `versionName=0.2.30`
- 参考 commit：
  - `f7cef6e4bcc60d81f155ac07e95a87f1452c50d9`
  - `0876f6640d2555e764634d92efc46660c3f08707`
- 无 TCC、Viking、Monad、GOC 或车辆 RPC 配置依赖。

本阶段修复当前协议声明与实现不一致的问题：

```text
StartNowPlayingUpdates 请求 attribute 26
Link Synchronization 宣告 session 12
                  |
                  v
当前实现只分发 session 10，artwork 被丢弃
```

只接入 iAP2 Now Playing 读路径和文件类型 `0x0002` 的 artwork。不会接入通用文件写入、
磁盘缓存、Media3 服务、Ultra RCS/APTransport 或车辆控制。

## 数据流

```text
iPhone 0x5001 incremental update (session 10)
  -> Iap2NowPlayingAccumulator
  -> title / artist / album / duration / status / elapsed / queue / artwork ID

iPhone file transfer (session 12)
  -> Iap2LinkEngine
  -> bounded Iap2LinkChannel queue
  -> Iap2FileTransferHandler
  -> size/type/order validation + ACK
  -> in-memory artwork bytes

matched state + artwork ID
  -> CarPlayController
  -> AirPlaySessionListener
  -> existing Android MediaSession
```

## 变更矩阵

| 项目 | 变更前 | 变更后 | 原因 | 影响 |
|---|---|---|---|---|
| Link session 12 | 已宣告但丢弃 | 独立事件和有界队列 | 接收已请求的 artwork | 不影响 session 10 |
| 文件类型 | 无处理 | 仅接受 `0x0002` | 限定为 Now Playing artwork | 其他类型返回失败 |
| 内存 | 无 | 单文件、并发数、总缓冲均限制 | 防止畸形传输耗尽内存 | 图片不落盘 |
| `0x5001` | 透传后丢弃 | 增量累积成 canonical state | iAP2 只发送变化字段 | 可发布稳定元数据 |
| MediaSession | 固定 PLAYING、无 metadata | 映射实际状态、进度、文字与封面 | 复用现有系统媒体入口 | 不新增服务 |
| 生命周期 | 无 session 12 worker | 每个 iAP2 session 独立启动/停止 | 兼容有线、蓝牙 bootstrap、Wi-Fi tunnel | 断开即释放 |

## 注意事项

1. artwork 仅在 transfer ID 与当前 Now Playing ID 相同后发布。
2. 新曲目或新 artwork ID 会清除旧图片，不能串图。
3. 非法长度、错误片段顺序、超时、未知文件类型只终止对应 transfer。
4. session 12 队列溢出属于 link 异常；单个 artwork 解码失败只忽略图片。
5. 原有方向盘媒体键仍走现有 AirPlay HID，不新增 iAP2 HID 身份。

## 验收清单

- [x] session 10 控制消息继续正常分发。
- [x] session 12 数据以独立事件到达，不进入 CSM framer。
- [x] setup/first/data/last/first-only/cancel/pause 均有确定行为。
- [x] 非 artwork 类型、超限、长度不符、顺序错误返回失败 ACK。
- [x] 超时 transfer 被清理，不长期占用内存。
- [x] `0x5001` 缺失字段沿用上次值，播放转暂停时进度冻结。
- [x] artwork ID 变化时旧图立即失效。
- [x] Activity 重建后可重新获得当前媒体快照。
- [x] 有线、无线 bootstrap、Wi-Fi tunnel 结束时 receiver 均停止。
- [x] 全量单测、lint、APK 构建和认证资产核验通过。

## 自动验证结果

- `:shared:testDebugUnitTest`：275/275 通过。
- `:common:testDebugUnitTest`：172/172 通过。
- `:mobile:lintDebug`：通过。
- APK：`geekplay-0.2.30-now-playing-artwork.apk`
- SHA-256：`d527fabbca180339dd77bb339e967964f71b41d2674c6f913f13c674ca9d671e`
- Manifest：`com.shihab.geekplay`，versionCode `40`，versionName `0.2.30`，
  minSdk `21`，targetSdk `37`。
- APK v1/v2 签名验证通过。
- APK 内仅有两项 `offline-mfi` 认证资产，且与 `.private/auth-assets` 来源逐字节一致。
- 真车仍需核对歌曲切换、暂停/继续、封面变化与有线/无线断开清理。

## 回滚

本阶段以独立 commit 提交：

```bash
git revert <phase-2-commit>
```

全部状态只在内存中，回滚无需清理文件、数据库或车机配置。
