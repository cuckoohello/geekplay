# GEELY E01 GOC 固件管理

## 1. 边界

- 开发基线：`feat/e01-wireless-on-7b3667c`，`37a35c5b53e1ade6387cd8a1fd9ae385cd5e2538`。
- 目标设备：GEELY E01 / `GE13QJ`。
- App 只携带 UUID128 v2 `gocsdk`，不携带原厂 `gocsdk`。
- 不存在跨车辆通用的“原厂 SHA”。尚无备份时，当前车机内可读的
  `/system/bin/gocsdk` 就是该车原厂文件。
- 原厂备份固定为 `/system/bin/gocsdk.original`，仅在本车首次永久替换前生成。
- 不修改 TCC、Viking、Monad、boot、recovery 或 SELinux policy。
- 已存在的原厂备份不会被覆盖。

## 2. 文件身份

唯一硬编码的 SHA-256 是 App 内候选自身的完整性校验：

| 文件 | SHA-256 |
| --- | --- |
| App 内 UUID128 v2 | `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c` |

本车系统文件按关系识别：

| 条件 | 身份 |
| --- | --- |
| 系统文件不可读 | 不可操作 |
| 无 `gocsdk.original`，系统文件可读 | 本车原厂 |
| 有可读备份，系统 SHA 等于备份 SHA | 本车原厂 |
| 有可读备份，系统 SHA 等于当前候选 SHA | 当前 GeekPlay 版本 |
| 有可读备份，系统 SHA 与备份、当前候选均不同 | 已替换版本，可测试后升级 |
| 备份存在但不可读 | 状态异常，禁止写入 |

## 3. UI 流程

入口：`设置 -> 系统 -> GOC 固件管理`。

正常无线 CarPlay 页面不预判 GOC 版本，直接使用车机当前系统固件建立连接。只有运行时错误
严格匹配 `wireless spp-connect: ...`，也就是 SPP/UUID 建链失败时，连接失败页才显示
“前往 GOC 固件管理”。热点、MFi、网络、AirPlay 等其他错误不显示该入口。

1. **临时兼容性测试**
   - 选择同时连接车机 HFP 和 A2DP 的 iPhone。
   - 不要求热点或无线网络配置，但开始前不能存在其他 CarPlay 会话。
   - App 通过 Root 通道停止 init 管理的系统 `gocsdk`。
   - Root 直接从 App 私有目录启动已校验的 UUID128 v2，不复制到公共临时目录。
   - 候选进程与 `/dev/socket/goc_spp` listener 同时出现后，加载本地 MFi 身份并连接
     目标 iPhone 的 GOC SPP/UUID 通道。
   - 管理页显示四个阶段：候选校验/启动、MFi、SPP/UUID、恢复。
   - 失败时保留精确错误字符串；同一阶段和错误写入私有 session log，并进入诊断报告。
   - `GocSppTransport.connect` 与 `Iap2Session.openWireless` 均成功后即记录兼容性通过，
     不再启动热点、网络、iAP2 control 或 AirPlay。
   - App 随即关闭测试通道，并等待 supervisor 确认系统 `gocsdk` 已恢复；只有恢复成功后
     才解锁永久替换。
   - 用户断开、App 进程退出、候选进程退出或 15 分钟超时后，supervisor 恢复系统服务。

2. **替换系统 gocsdk**
   - 当前系统文件为本车原厂，或已有本车备份的已替换版本，且当前候选完成临时测试后启用。
   - 首次操作把本车当前系统文件保存为 `/system/bin/gocsdk.original`，并校验复制前后 SHA-256
     完全相同。
   - 已存在 `gocsdk.original` 时直接沿用，升级候选也绝不覆盖。
   - 使用同一文件系统内的临时文件和 `mv` 替换 `/system/bin/gocsdk`。

3. **恢复原始 gocsdk**
   - 只要本车 `gocsdk.original` 存在、可读且当前系统文件与它不同即可恢复。
   - 恢复按备份文件当时读取到的 SHA-256 做写入前后校验，不与任何全局 SHA 比较。
   - App 不使用内置或跨车辆原厂文件进行恢复。

## 4. system 挂载与写入顺序

脚本逐行读取 `/proc/mounts`，只接受挂载点恰好为 `/system` 且源路径以 `/dev/`
开头的唯一结果。禁止使用 `mount -o remount,rw /system`。

写入事务：

```text
读取 origin_dev_path
  -> 将当前系统文件复制到 App 私有 rollback 文件并校验 SHA-256
  -> mount -o remount,rw origin_dev_path /system
  -> 从 /proc/mounts 确认 rw
  -> 若备份不存在：cp -p 当前文件到 gocsdk.original.new
  -> 若备份不存在：校验复制前后 SHA-256 并 mv 为 gocsdk.original
  -> 若备份已存在：完全跳过备份写入
  -> stop gocsdk 并确认系统进程退出
  -> cp 候选到 gocsdk.new
  -> chown 0:0 / chmod 700
  -> 校验候选 SHA-256
  -> mv 为 /system/bin/gocsdk
  -> sync
  -> mount -o remount,ro origin_dev_path /system
  -> 从 /proc/mounts 确认 ro
  -> start gocsdk 并确认进程启动
  -> 最多等待 20 秒确认 goc_spp listener
  -> listener 超时：保留新固件、sync 并自动重启车机
```

恢复事务使用同一顺序，但来源固定为 `/system/bin/gocsdk.original`。

## 5. 失败与回滚

- 任意写入前读取当前系统文件 SHA；安装时校验候选，恢复时校验本车备份。
- Root 脚本再次核对当前系统 SHA 与 UI 预检值一致，操作间隙发生外部修改则停止。
- 任意时刻只允许一个固件事务。
- 事务退出 trap 始终尝试重新挂载 `ro`。
- 替换目标后若后续步骤失败，使用操作前已验证的来源回写目标。
- 新服务启动失败仍回写 rollback 文件并重启原服务。
- 新服务进程已启动但 `goc_spp` listener 在 20 秒内未出现时是唯一例外：不回滚，
  保留已校验的新固件并自动重启车机。
- 服务已停止时，退出清理始终尝试 `start gocsdk`。
- 临时测试不 remount，也不写 `/system`。
- 临时 supervisor 监控 App PID、候选进程和停止标记。
- 自动连接广播在临时接管或固件事务期间被拒绝。

若自动回滚失败，停止继续操作，并通过 Root shell：

1. 从 `/proc/mounts` 找到 `/system` 的原始设备路径；
2. 用该路径 remount `rw`；
3. 记录 `/system/bin/gocsdk.original` 的实际 SHA-256；
4. 停止 `gocsdk`；
5. 用 `cp` 和同文件系统 `mv` 恢复 `/system/bin/gocsdk`，确认恢复后 SHA 与第 3 步一致；
6. `sync` 后用原始设备路径 remount `ro`；
7. 启动 `gocsdk`，确认服务与原车蓝牙恢复。

## 6. 变更矩阵

| 项目 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| App payload | 无 GOC 文件 | 仅携带 UUID128 v2 | 支持未替换车辆临时测试 | APK 增加约 2.8 MiB |
| 原厂文件 | 依赖开发机备份 | 首次替换前保存到系统分区 | 每车使用自己的原版 | 占用约 2.8 MiB system 空间 |
| 临时测试 | 人工停止和启动 | Root supervisor 自动接管，SPP/UUID 建链后自动恢复 | 验证所需最小链路并避免长期丢失原车蓝牙 | 不启动热点、网络、iAP2 control 或 AirPlay |
| 无线失败入口 | 无 | 仅 `wireless spp-connect` 失败时显示 | 只在 SPP/UUID 证据成立时引导 | 其他无线错误不受影响 |
| 测试可观测性 | 仅有连接页通用状态 | 管理页持久显示 supervisor、连接阶段、精确错误 | 便于定位失败节点 | 诊断报告增加 GOC 状态段 |
| `/system` 挂载 | 人工命令 | 动态源设备 rw/ro 事务 | 兼容 E01 实际挂载命令 | 写入失败会停止并回滚 |
| 安装后 listener 超时 | 立即判定失败并回滚 | 等待 20 秒后保留新固件并重启车机 | init 启动与 listener 创建存在时序差 | 重启后必须重新核验服务与 listener |
| 替换门禁 | 无 | SPP/UUID 建链且系统服务恢复后解锁 | 直接验证候选固件的目标兼容点 | 必须先完成一次临时测试 |
| 原厂身份 | 固定 SHA 判断 | 首次备份前的当前系统文件即本车原厂 | 适配每车不同固件 | 不再依赖全局原厂 SHA |
| 恢复门禁 | 人工判断 | 仅接受本车可读的既有备份 | 防止跨车辆写错文件 | 无备份车辆需人工恢复 |

## 7. 验收清单

### 静态与构建

- [ ] APK 仅包含 `assets/e01-goc/gocsdk-spp-uuid128-v2`。
- [ ] APK 内候选 SHA-256 为 `e2b71f11…6428c54c`。
- [ ] APK 不包含 `gocsdk-original`。
- [ ] Root、脚本语法、状态门禁和 1920 x 720 UI 测试通过。
- [ ] 代码、脚本和文档中不存在全局原厂 SHA 门禁。
- [ ] 全量单测、lint、APK 签名校验通过。

### 临时测试

- [ ] 系统原文件和候选文件 SHA-256 均匹配。
- [ ] 系统 `gocsdk` 完全退出后才启动候选。
- [ ] 任意时刻只有一个 GOC 进程树。
- [ ] `goc_spp` listener 来自候选进程。
- [ ] 目标 iPhone 完成 UUID128 SPP，测试不进入热点、网络、iAP2 control 或 AirPlay。
- [ ] `WaitingForWirelessSpp` 显示“正在建立 SPP/UUID”。
- [ ] `AttachingNetwork` 仅作为“SPP/UUID 已成功”的完成信号，随后自动关闭测试通道。
- [ ] `wireless spp-connect` 失败显示精确错误及 GOC 管理按钮。
- [ ] 非 `spp-connect` 无线失败不显示 GOC 管理按钮。
- [ ] 诊断报告同时包含 GOC 阶段、supervisor 状态和错误。
- [ ] SPP/UUID 成功、主动断开、App 退出、候选崩溃和超时均恢复系统服务。
- [ ] 只有 supervisor 状态为 `RESTORED` 后，永久替换按钮才可用。
- [ ] 测试期间 `/system` 挂载状态和文件内容不变。

### 替换与恢复

- [ ] rw remount 使用 `/proc/mounts` 返回的原始设备路径。
- [ ] 无备份时将当前系统文件作为本车原厂备份，并校验复制前后 SHA。
- [ ] 已有备份时逐字节不变，不创建或覆盖该文件。
- [ ] 已替换旧版本可在测试新版通过后升级，原厂备份保持不变。
- [ ] 候选写入后的 SHA-256 完全匹配。
- [ ] 成功和失败路径最终都确认 `/system` 为 `ro`。
- [ ] 安装后 listener 超时不会回滚，并在 `sync` 后触发车机重启。
- [ ] 重启后系统 SHA 为候选 SHA、`init.svc.gocsdk=running` 且 `goc_spp` listener 存在。
- [ ] 替换后有线和无线 CarPlay 均正常。
- [ ] 恢复后原车 HFP、A2DP、PBAP 和系统服务正常。
