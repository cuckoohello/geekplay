# 吉利车机一键修复验证记录

## 基线

- 分支：`feat/e01-wireless-on-7b3667c`
- 开发基线：`e425ecf5473ce2f6a9def47cc78ce7ea6a8cd51e`
- 操作单：`docs/GOC-ONE-CLICK-REPAIR-20261001.zh-CN.md`
- 目标版本：`0.2.15` / `versionCode 25`

## 自动验证

### 代码与状态机

- 只有 `wireless spp-connect:` 失败进入修复入口。
- 修复入口直接携带当前无线 iPhone 的蓝牙地址与名称，无确认弹窗。
- 修复进度持久化覆盖测试、MFi、SPP、handoff、安装、重启和重连。
- 旧 `goc_firmware` / `goc_operation` 页面路由不可达，旧页面实现已删除。
- 系统页只在 `E01GocFirmwareSnapshot.canRestore == true` 时显示恢复按钮。
- 重启续接优先于普通开机启动设置，并阻止受信设备自动连接抢占。

### Root 脚本

- `/bin/sh -n` 校验全部生成脚本通过。
- 临时监督脚本在 handoff request 后保持候选运行，等待安装 claim。
- 安装脚本先注册 cleanup trap，再写入 claim；claim 后失败会启动旧系统服务，写入后失败会恢复操作前文件。
- listener 20 秒超时仍保留新固件并重启，不触发回滚。
- 生成脚本不含 `printf`、`cat`、`sed`、`awk`、`touch`、`head`、`tail`、`cut`、`tr`、`xargs`。
- 新流程未增加固件外部命令依赖；handoff 标记使用既有 `echo` 和重定向。

### 测试与静态检查

- `./gradlew test lint`：通过。
- 单元测试：`347/347` 通过。
  - `shared`：228
  - `common`：119
- lint：
  - `common`：0 error，108 个既有 warning
  - `mobile`：0 error，3 个既有 warning
- minSdk 21：连接页 Switch 着色改用 `DrawableCompat`，不调用 API 23 的直接 tint setter。

### 1920x720 UI

- `common/build/reports/goc-one-click-repair-mfi.png`
- `common/build/reports/goc-one-click-repair-failed.png`
- `common/build/reports/system-without-goc-restore.png`

检查结果：标题、设备名、五个步骤、原始错误和确认按钮均无截断或重叠；系统页在无有效差异备份时不显示恢复按钮。

### APK 产物

- 功能提交：`7f4a79d feat(goc): add one-click E01 repair`
- 文件：`geekplay-0.2.15-goc-one-click-repair.apk`
- 大小：8,825,534 bytes
- SHA-256：`bdf732428bbc289fcbca3fba6d2b939fb8eede88ef2a2dd6f9b4b6effce7aaf8`
- Manifest：`com.shihab.geekplay`，`versionCode 25`，`versionName 0.2.15`，`minSdk 21`
- APK 签名：v1=true、v2=true、单一 Android Debug signer
- 本地 MFi：APK 内 `identity.pk8`、`certificate.p7b` 与 `.private/auth-assets` 逐字节一致
- GOC payload：APK 内 SHA-256 为 `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`
- 私有目录：`git ls-files .private` 为空

## 真车验收清单

- [ ] 用未修复系统 GOC 复现 `wireless spp-connect:` 失败，只出现“吉利车机一键修复”。
- [ ] 点击后无确认弹窗，修复页显示触发失败的同一台 iPhone。
- [ ] 临时候选启动后，MFi 和 SPP 步骤依次推进。
- [ ] SPP 成功后，旧系统 GOC 不被中间拉起；监督状态进入 `handoff-ready`，安装状态进入 `stopping-service`。
- [ ] 正常安装成功后等待约 4 秒，自动继续同一台 iPhone 的无线 CarPlay。
- [ ] 模拟 listener 20 秒未出现，确认新固件保留、车机重启、开机后只续接一次。
- [ ] 在写入前制造失败，确认旧系统 GOC 自动恢复且页面显示原始错误码。
- [ ] 在写入后制造失败，确认 `/system/bin/gocsdk` SHA 恢复、`/system` 为只读且旧服务运行。
- [ ] 修复完成后系统页出现“恢复原始 gocsdk”；恢复后该按钮消失。

## 回滚核对

- 代码：回退本功能提交及后续版本提交。
- 车机：使用系统页的“恢复原始 gocsdk”，来源固定为本车 `/system/bin/gocsdk.original`。
- 不删除或覆盖已有 `gocsdk.original`。

## 本轮复盘

- 不能在候选测试成功后先恢复旧服务，否则会与紧随其后的正式安装形成无意义的服务竞争。
- handoff 必须有 request/claim 双阶段；仅靠停止候选后再启动安装，会在 Root 调用失败时留下服务空窗。
- 重启命令会主动断开 Root 通道，成功判定必须以持久化 firmware state 为准。
- 完整 lint 暴露了 API 21 的 Switch tint 兼容问题；已改为兼容层实现，并纳入全量验收。
