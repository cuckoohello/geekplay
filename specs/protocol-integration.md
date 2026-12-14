# 新投屏协议接入规格

新协议接入完成后，车主应能在同一个首页选择它，按它声明的方式连接手机，看到真实的连接阶段和首帧，遇到故障时可以采取下一步操作，断开后可以切回已有协议。0.9.15 装配的产品协议为 CarPlay 和 CarLife。仓库中的第三协议测试用于验证框架扩展契约，真实手机的兼容结论需要独立验收。[产品协议目录](../app/src/main/java/com/geekplay/HostProtocolCatalog.kt) · [扩展契约测试](../projection-application/src/test/java/com/geekplay/application/ProjectionRuntimeTest.kt)

## 实现前明确的产品行为

每一种拟交付的连接方式都要有自己的场景。至少写明它适用的手机和协议版本、谁发起、需要哪些权限和平台能力、如何判定会话建立和出画、出现什么错误后可以重试。对音频、话筒、触摸、方控、HUD、自动连接，分别标明首版交付范围。下表给出三种现有启动契约，可只选协议实际提供的方式。[连接契约与拒绝原因](../projection-model/src/main/java/com/geekplay/projection/ConnectionOffer.kt)

| 发起方式 | 输入 | 首次可见动作 | 边界场景的预期结果 |
| --- | --- | --- | --- |
| USB 接入 | 系统接入事件、设备描述、当前选择和已启用的精确方式 | 插线后进入授权或连接阶段 | 按当前所选协议识别 USB 设备。设备不匹配或方式已关闭时维持空闲 |
| 主动选机 | 当前方式的候选快照、用户在此方式下选择的设备 | 选择设备并连接 | 候选已消失或属于另一方式时拒绝启动，允许刷新或重新选择 |
| 等待手机 | 已就绪的网络条件及被动等待命令 | 用户启动等待，随后由手机接入 | 其他方式已有选中设备时，本次仍保持监听，等待手机发起连接 |

## 契约与验收

| 编号 | 交付边界 | 通过条件与现有验证入口 |
| --- | --- | --- |
| EXT-01 | 身份和注册 | 每个协议及其连接方式有稳定标识。一个协议提供多种方式时明确首次安装选哪种，全产品只有一个默认协议。重复标识、归属错误或未登记的默认方式应在装配时暴露。[目录约束测试](../app/src/test/java/com/geekplay/HostProtocolCatalogTest.kt) |
| EXT-02 | 发现和发起 | 候选列表和选择只在对应连接方式内有效。用户点击时复核目标、可用性和资源占用。取消后停止更新候选，刷新后只显示本轮发现的结果。被动方式直接进入等待。[发现生命周期测试](../projection-application/src/test/java/com/geekplay/application/ConnectionDiscoveryControllerTest.kt) · [启动决策](../projection-model/src/test/java/com/geekplay/projection/ConnectionStartPolicyTest.kt) |
| EXT-03 | 配置与保存 | 新协议只声明自身能兑现的设置和默认值。修改协议设置后可从共享设置页保存或取消，重新打开和重启均能读回已保存的值，其他协议的设置不受影响。[设置事务](settings-media.md) · [协议设置组合测试](../app/src/test/java/com/geekplay/HostProtocolCatalogTest.kt) |
| EXT-04 | 会话与回收 | 新协议按选定方式启动。资源占用和回收期间，新请求返回忙，当前会话保有资源。部分启动失败时归还已取得的资源。后继会话开始后，即使收到上一次的关闭通知，投屏也应持续。[会话生命周期测试](../projection-application/src/test/java/com/geekplay/application/ProjectionRuntimeTest.kt) |
| EXT-05 | 状态、画面和错误 | 报告真实阶段、稳定诊断码、能否重试和适用的用户动作。手机端会话建立后仍须实际渲染首帧。窗口重建后，只有当前画面接收触摸，坐标映射到它的内容区域。协议识别自身媒体角色，供共享宿主呈现。[失败与用户动作](../projection-model/src/test/java/com/geekplay/projection/ConnectionStartPolicyTest.kt) · [展示所有权测试](../projection-presentation-android/src/test/java/com/geekplay/media/host/HostProtocolPresentationTest.kt) |
| EXT-06 | 可选能力和隔离 | 自动启动只绑定本协议已登记的方式。车辆输入、音频和导航使用平台交付的语义接口，协议设置贡献进入共享设置页。新增协议后，宿主可以枚举它，同一方式下的候选可用，已有协议仍各自可选、可连、可断开。通用编排和共享 UI 通过同一套注册接口使用各协议。[宿主扩展示例](../app/src/test/java/com/geekplay/HostProtocolCatalogTest.kt) · [设置页贡献测试](../ui-host/src/test/java/com/geekplay/ui/host/HostProtocolSettingsContributionCatalogTest.kt) · [依赖检查](../buildSrc/src/main/kotlin/com/geekplay/buildlogic/ArchitectureBoundaryPlugin.kt) |

## 多连接方式的验收场景

以「第三协议同时支持 USB 和主动无线选机」为例，目录中会有两个不同的方式键。选中无线候选手机后，若刷新发现它已离开，再点原来的「连接」，预期拒绝过期目标。USB 入口则只接受当前所选协议匹配的接入事件。重新发现该手机并成功建立无线会话后，在会话仍持有资源时请求 CarPlay，预期返回忙，活动会话数量保持为一。随后断开该无线会话，确认释放，再启动 CarPlay。[同协议多方式示例](../app/src/test/java/com/geekplay/HostProtocolCatalogTest.kt) · [目标隔离](../projection-model/src/test/java/com/geekplay/projection/ConnectionStartPolicyTest.kt) · [会话互斥](../projection-application/src/test/java/com/geekplay/application/ProjectionRuntimeTest.kt)

现有协议的注册、工厂与模块接线可从[技术栈](../docs/tech-stack.md)和[协议接入设计](../docs/architecture.md#protocol-integrations)查阅。

验收分两步。先用契约测试验证注册冲突、竞争启动、跨会话的迟到回调、部分启动失败和回收。再在目标车机与兼容手机上逐种方式记录首帧、已声明音频和触摸能力、切后台返回、断开及协议切换结果。尚未接入手机时，结论止于「宿主契约通过」。

运行协议装配与会话回归的命令见[工程验证入口](../docs/tech-stack.md#按变更运行验证)。
