# GKUI 系统应用探测变更单

## 基线与范围

- 仓库：`/Users/bytedance/Projects/WirelessDiPlay`
- 分支：`feat/e01-wireless-on-7b3667c`
- 开发基线：`76c99a403f0efe4bbfa90fa05e36fdeae8dba4c0`
- 唯一探测目标：`ecarx.bluetooth.service`
- 外部配置：无 TCC、Viking、Monad 或服务端配置变更

本次只修改 GKUI 身份判定，不修改蓝牙服务调用、无线连接协议或 GOC 固件流程。

## 变更矩阵

| 判定项 | 变更前 | 变更后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| Build product/display/fingerprint | 可凭 `GKUI` 文本命中 | 完全不参与 | Build 字符串不能证明系统能力 | 同名或伪装字符串不再放行 |
| E01 model/device | `E01 + GE13QJ + 系统包` 特判 | 完全不参与 | 不再绑定单一车型 | 其他搭载目标系统包的 GKUI 可识别 |
| 目标包 | 检查系统标志和 enabled | 只检查系统标志 | 禁用状态不改变系统应用身份 | 禁用的预装包仍识别为 GKUI |
| 更新后的系统包 | 认可 | 继续认可 | OTA/应用更新后仍属于系统应用 | `FLAG_UPDATED_SYSTEM_APP` 放行 |
| 普通用户安装包 | 不认可 | 继续不认可 | 防止同包名伪装 | 无线能力保持关闭 |
| `allowsWireless()` | 无条件返回 `true` | 返回实际系统包探测结果 | 修复门禁失效 | 所有调用方统一执行新标准 |

## 实施步骤

1. 精简 `GkuiPlatformEvidence`，移除 Build 字段及正则判定。
2. 保留 manifest `<queries>` 中的目标包可见性声明。
3. 将 `allowsWireless(context)` 绑定到 `read(context).isGkui`。
4. 更新 shared 单元测试：缺包、普通应用、系统应用、更新后的系统应用、禁用系统应用。
5. 更新 common UI/持久化测试，用模拟系统包代替 `Build.PRODUCT=GKUI`。
6. 运行全量测试和 lint，并构建顺延版本 APK。

## 注意事项

- 只调用 `PackageManager.getApplicationInfo()`，不启动、不绑定目标服务。
- `FLAG_SYSTEM` 与 `FLAG_UPDATED_SYSTEM_APP` 任一命中即可。
- 包存在但仅为普通应用时必须返回 false。
- 包查询异常或不可见时按 false 处理。
- 有线 CarPlay 不受此门禁影响。

## 回滚方案

- 回退本功能独立提交。
- 无配置、数据库、系统分区或车机文件需要回滚。

## 验收标准

- [x] 缺少 `ecarx.bluetooth.service` 时 `isGkui=false`、`allowsWireless=false`。
- [x] 普通用户应用同包名时仍为 false。
- [x] `FLAG_SYSTEM` 时为 true。
- [x] `FLAG_UPDATED_SYSTEM_APP` 时为 true。
- [x] 禁用但仍为系统应用时为 true。
- [x] Build product/display/fingerprint 中含 `GKUI` 不能单独放行。
- [x] 车机信息页与无线开关使用相同结论。
- [x] 全量测试与 lint 通过。

## 验证记录

- `./gradlew test lint`：通过。
- 单元测试：350/350。
  - shared：230
  - common：120
- lint：
  - shared：0 error，11 个既有 warning
  - common：0 error，108 个既有 warning
  - mobile：0 error，3 个既有 warning
- UI 负例：`Build.PRODUCT=GKUI` 且目标系统包缺失时，无线开关禁用、状态显示“无线 CarPlay 仅限 GKUI 车机使用”。

## 本轮复盘

- 平台证据函数与能力门禁必须共用同一数据源；之前 `read()` 有证据逻辑而 `allowsWireless()` 无条件放行，导致诊断与行为不一致。
- 测试不得用 Build 字符串代替真实能力证据；GKUI 正例统一安装模拟系统包。

## APK 产物

- 功能提交：`4a04545 fix(platform): detect GKUI from system Bluetooth app`
- 文件：`geekplay-0.2.16-gkui-system-app.apk`
- 大小：8,824,651 bytes
- SHA-256：`16198492dfa2d0716160b4f6a3eda0f92e8abd0d43f494bb08b15838734f81e4`
- Manifest：`com.shihab.geekplay`，`versionCode 26`，`versionName 0.2.16`，`minSdk 21`
- APK 签名：v1=true、v2=true、单一 signer
- 本地 MFi：APK 内两项资产与 `.private/auth-assets` 逐字节一致
- GOC payload SHA-256：`e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c`
- 私有目录：未被 Git 跟踪
