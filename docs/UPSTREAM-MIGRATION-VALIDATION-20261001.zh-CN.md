# 上游迁移验证记录

基线、来源、操作步骤、变更矩阵和回滚见 `UPSTREAM-MIGRATION-20261001.zh-CN.md`。
所有命令在独立工作区执行，使用本机 Android SDK；开发机结果不代表真车稳定性。

## Step5：无线控制期限

- 范围：`Iap2WirelessControlClient.run`，保留 E01 车辆状态上报。
- 静态问题：原 60 秒 deadline 在鉴权后仍约束控制循环；退出后调用者拆除 AirPlay。
- 新增用例：通过真实 iAP2 内存双向链路完成建链，越过建链期限后仍回复 0x4301 并转发未知帧；无响应手机仍在建链阶段超时。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*Iap2WirelessControlClientTest'`，退出码 0，7 个用例通过，`all-pass`，无测试修正。
- 上述缺陷为源码和上游修复证据，未对原版本执行红测，不标记为“原版本测试实锤”。

## Step5：双向隧道和交接

- 范围：Type-130 双向桥接、SETUP flush 顺序、无线会话归属和资源关闭。
- 新增用例：SETUP 响应在启动回调执行时已可从 TCP 对端读取；事件通道未就绪时有界返回；回包后才接入 relay；分片读取和超时；回包前 TEARDOWN 取消 relay；出站消息和关闭后拒绝发送。
- 状态用例：无 Wi-Fi 证据不能保活；有 RECORD/首帧时无需 Type-130；请求和 tunnel-ready 以任意顺序到达时正确释放蓝牙；仅请求为临时证据；旧会话不能设置证据或结束当前会话。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*CarPlayMediaEngineTest' --tests '*WirelessHandoffStateTest' --tests '*Iap2WirelessControlClientTest' --tests '*AirPlaySessionIapTest'`，退出码 0，22 个用例通过，`all-pass`。
- 修改资源关闭的并发边界后重新验证，新增 TCP 顺序用例后再次验证，均退出码 0；没有降低断言。
- 完整 GOC/Android 网络驱动、后台回调时序和长时间保活仍需真车验证。收到真实 AirPlay 结束或已建立的 iAP2 隧道失败时仍报告失败并释放资源。

## Step5：H.264 解码配置回退

- 范围：`AndroidMediaSink.VideoDecoder.configureDecoder`；DiPlay `260a5a0` 的调优格式 → 最小格式 → 软件解码器序列。
- API 21 适配：API 29 起使用 `isSoftwareOnly`，早期系统仅识别已知平台软件 codec 名称；`KEY_PRIORITY` / `KEY_LOW_LATENCY` 保留 API 版本判断。H.265 继续使用原单次配置路径。
- 新增用例：每个回退层级成功；创建失败和所有层级失败；配置失败后的释放；释放失败保留原始错误；致命错误立即抛出；旧系统 codec 名称识别和去重。
- 生成 → 验证：`:shared:testDebugUnitTest --tests '*VideoDecoderFallbackTest' --tests '*MediaCodecSupportTest' --tests '*VideoDecodeQueueTest' --tests '*VideoReferenceChainTest'`，退出码 0。实际执行的三个测试类共 15 个用例通过（引用链用例位于队列测试，仓库没有单独的 `VideoReferenceChainTest` 类）。
- 增补释放失败场景后重跑，退出码 0，`all-pass`，没有编译或用例失败。
- 测试验证选择顺序、资源所有权和字节转换；车机厂商 MediaCodec 的实际配置/画面效果仍需真机确认。

## 尚未执行

- 诊断、音频隔离、缓冲和定位各组验证。
- Step6 完整测试及 lint；覆盖率没有数值门禁，按技能 skip。
- Step7 `utree flush`、合回原分支、最终鉴权 APK 和真车验收。
