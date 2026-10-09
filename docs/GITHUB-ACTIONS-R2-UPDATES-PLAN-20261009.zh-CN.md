# GitHub Actions、Cloudflare R2 与应用更新实施手册

> 从 `0.2.97` 起，正式发布和客户端更新源改为 Gitee 主源、R2 备用。当前操作、
> 人工配置、回滚与验收以
> [`GITEE-R2-DUAL-RELEASE-20261009.zh-CN.md`](GITEE-R2-DUAL-RELEASE-20261009.zh-CN.md)
> 为准；本文件保留 R2 初版和迁移阶段的历史证据。

## 1. 当前边界

| 字段 | 已核对值 |
| --- | --- |
| 本地分支 | `feat/e01-wireless-on-7b3667c` |
| 本地 HEAD | `273062b14c55ffd69521c4dde7eaea9293f54544` |
| 私有 GitHub 仓库 | `https://github.com/cuckoohello/geekplay` |
| GitHub 默认分支 | `main` |
| 远端 `main` | `9f263cb31d33b5a5782e03b52d4043c872144ffa` |
| R2 Account ID | `511c6f3b6b540bb54ce2d6f4c2ad6f4c` |
| R2 bucket | `release` |
| R2 S3 endpoint | `https://511c6f3b6b540bb54ce2d6f4c2ad6f4c.r2.cloudflarestorage.com` |
| 当前公开地址 | `https://pub-3a716fcb07b84097b5d38cf6137cded1.r2.dev` |
| 当前 R2 对象 | 空 |
| 当前 GitHub Actions 私密配置 | 无 secret、variable、environment |

`git fetch geek --prune`、`git ls-remote --heads geek` 和 GitHub API 都只看到
远端 `main`。远端没有当前分支，且不包含本地 HEAD。本轮不能把“当前分支已推送”
作为既定事实。

R2 的 Public Access 已启用，但没有自定义域名。Cloudflare Dashboard 和官方文档均
说明 `r2.dev` 是限流的开发地址，不推荐生产发布。实施会把公开基址做成 GitHub
variable，允许先使用当前地址，之后无代码改动切换到自定义域名。

## 2. 目标数据流

```text
tag vX.Y.Z / 手工发布
  -> GitHub environment: release
  -> 解码 MFi 两个文件和 Android JKS 到 runner 临时目录
  -> test + lintRelease + assembleRelease
  -> 校验 package/version、MFi 文件、APK v1/v2 签名和固定证书指纹
  -> 上传带版本文件名的 APK 到 R2
  -> 公开地址下载并复算 SHA-256
  -> 清理旧 APK，仅保留最近 3 个
  -> 最后覆盖 latest.json

GeekPlay 系统设置
  -> 用户点击“检查更新”
  -> HTTPS 读取 latest.json
  -> versionCode 比较
  -> 用户确认下载
  -> SHA-256 + packageName + versionCode + APK 签名证书校验
  -> Android 系统安装确认页
```

更新检查不在应用启动或投屏时弹窗，避免驾驶干扰。入口放在
“设置 > 系统 > 软件更新”，所有下载和安装都由用户主动触发。

## 3. R2 对象协议

Bucket 中 GeekPlay 只长期保留在专用前缀：

```text
geekplay/
├── latest.json
├── geekplay-<versionName>.apk
├── geekplay-<versionName>.apk
└── geekplay-<versionName>.apk
```

`latest.json` schema：

```json
{
  "schemaVersion": 1,
  "packageName": "com.shihab.geekplay",
  "versionCode": 104,
  "versionName": "0.2.94",
  "minSdk": 21,
  "apkFile": "geekplay-0.2.94.apk",
  "sha256": "<64 lowercase hex>",
  "sizeBytes": 0,
  "publishedAt": "<UTC ISO-8601>",
  "releaseNotes": {
    "en": "<release notes>",
    "zh-CN": "<release notes>"
  }
}
```

APK 使用 `Cache-Control: public, max-age=31536000, immutable`；`latest.json`
使用 `Cache-Control: no-store`。发布顺序固定为“APK -> 公开下载复核 -> 清理旧 APK
-> latest.json”，因此失败不会让客户端看到尚未可用的版本。

## 4. GitHub 人工配置单

创建 GitHub environment：`release`。所有私密值只放 environment secrets，
不放 repository variables、工作流参数、Git 历史或构建日志。

### Environment secrets

| 精确名称 | 来源 | 用途 |
| --- | --- | --- |
| `MFI_IDENTITY_PK8_BASE64` | `.private/auth-assets/offline-mfi/identity.pk8` 的单行 Base64 | runner 重建 MFi 私钥 |
| `MFI_CERTIFICATE_P7B_BASE64` | `.private/auth-assets/offline-mfi/certificate.p7b` 的单行 Base64 | runner 重建 MFi 证书 |
| `ANDROID_KEYSTORE_BASE64` | 当前安装线 keystore（本机为 `~/.android/debug.keystore`）的单行 Base64 | release APK 签名 |
| `ANDROID_KEYSTORE_PASSWORD` | 当前 JKS store password | Gradle signing config |
| `ANDROID_KEY_ALIAS` | 当前 JKS alias | Gradle signing config |
| `ANDROID_KEY_PASSWORD` | 当前 alias key password | Gradle signing config |
| `R2_ACCESS_KEY_ID` | Cloudflare R2 API token 的 Access Key ID | S3 API |
| `R2_SECRET_ACCESS_KEY` | 同一 token 的 Secret Access Key | S3 API |

R2 token 必须选择 `Object Read & Write`，并限制为 `release` bucket；不要授予
账户级 Admin 权限。Secret Access Key 只显示一次。

### Repository variables

| 精确名称 | 目标值 |
| --- | --- |
| `R2_ACCOUNT_ID` | `511c6f3b6b540bb54ce2d6f4c2ad6f4c` |
| `R2_BUCKET` | `release` |
| `R2_PREFIX` | `geekplay` |
| `R2_PUBLIC_BASE_URL` | 暂定 `https://pub-3a716fcb07b84097b5d38cf6137cded1.r2.dev`，生产应改为自定义域名 |
| `ANDROID_SIGNING_CERT_SHA256` | `1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871` |

注意：签名证书指纹必须是独立固定值，不能在 workflow 中仅从本次 JKS 自己推导后
再与自己比较，否则错误 JKS 仍会被发布。

最近交付的 0.2.89、0.2.90、0.2.91 和本轮 0.2.92 debug APK 均使用上述
`1e604d...` 证书。本地旧 `.private/android-signing/geekplay-release.jks` 的证书为
`c963d6...`，与当前安装线不兼容，不得用于 R2 更新发布，否则应用校验和 Android
Package Manager 都会拒绝覆盖安装。

## 5. 代码变更矩阵

| 节点 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| `.github/workflows/android.yml` | 只构建无 MFi 的 debug APK | 保持源代码 CI，不接触 release secrets | PR/push 不应接触私密资产 | 无发布权限 |
| 新 release workflow | 无 | tag / 手工触发，使用 `release` environment | 隔离发布权限与普通 CI | 可撤销、可审批 |
| Gradle 私有资产输入 | 本地目录或环境变量 | CI 从临时目录传入同一既有接口 | 不新增隐式凭据来源 | 仍只允许两个 MFi 文件 |
| R2 发布 | 无 | 上传 APK、公开复核、最多保留 3 个、最后更新 manifest | 防止半发布和无限增长 | bucket 只保留 3 个 APK |
| R2 只读诊断 | 无 | 手工触发，仅执行 manifest/APK `head`、公开比对和数量检查 | 凭据轮换后先验证再撤销旧 Token | 不上传、不删除对象 |
| R2 对象前缀 | 根目录 | `geekplay/` | 与 PaperPlay 及其他产物隔离 | 根目录旧对象在新发布验证后删除 |
| Android manifest | 无更新安装能力 | `FileProvider` 和用户发起的安装入口 | API 24+ 禁止直接暴露文件 URI | 不静默安装 |
| 更新检查 | 无 | 系统页手工检查、下载、校验、调用系统安装器 | 适合车机且不打扰投屏 | 需要联网 |
| 更新信任 | 仅 HTTPS/R2 | SHA、包名、版本递增和相同 APK 签名证书四重校验 | R2 manifest 本身不能替代 APK 身份 | 拒绝篡改、错包和降级 |
| 版本 | `0.2.92 / 102` | `0.2.93 / 103` | 更新地址和发布协议变化必须产生新版本 | 不覆盖已发布 0.2.92 |

## 6. 注意事项

1. MFi 身份一旦打进 APK，APK 接收者仍可提取；GitHub Secret 只保护源码和 CI
   输入过程，不能让已发布 APK 中的共享密钥保密。
2. Android 签名 JKS 永远不能打进 APK 或上传到 R2。
3. release job 不在 `pull_request`、普通 branch push 或 fork 上运行。
4. 日志不得打印 Base64、密码、R2 key、MFi hash 或 JKS 内容。
5. Android 8+ 需要用户允许“安装未知应用”；应用只能打开系统设置和安装确认页，
   不尝试静默安装。
6. 当前应用不是 Google Play 分发；若未来上架，需重新评估
   `REQUEST_INSTALL_PACKAGES` 的 Play policy。
7. `r2.dev` 不作为长期生产 SLA。配置自定义域名后只修改
   `R2_PUBLIC_BASE_URL` 并重新发布。

## 7. 回滚

### 发布失败

1. `latest.json` 未更新时，客户端继续看到旧版本，无需回滚。
2. 如果新 `latest.json` 已发布但 APK 有问题，用保留的前一版本信息重新生成并覆盖
   `latest.json`。
3. 不删除前一版本 APK，直到新版本完成公开下载和真机安装验收。

### 工作流回滚

1. revert release workflow 和发布脚本提交。
2. 在 Cloudflare 撤销对应 R2 API token。
3. 删除 GitHub `release` environment secrets。
4. R2 已发布对象需单独删除；Git revert 不会删除远端对象。

### 应用回滚

1. revert 更新管理器、FileProvider、字符串与设置页入口提交。
2. 版本号不得回退复用；生成下一个更高 `versionCode` 的修复版。
3. 已安装用户仍由 Android 签名一致性保护，不能用不同签名覆盖。

## 8. 验收标准

### GitHub Actions

- [x] 远端目标 commit 与本地确认 commit 一致。
- [x] 普通 CI 无权读取 `release` environment secrets。
- [x] 缺任一 secret/variable 时在构建前明确失败。
- [x] Release APK 只包含两个预期 MFi 文件，不包含 JKS。
- [x] APK package、version、minSdk 与 Gradle 一致。
- [x] `apksigner verify` 通过 v1/v2，证书指纹等于固定 variable。
- [x] Actions 日志和 artifact 名称不包含任何 secret。

### R2

- [x] 公开下载 APK 的 SHA-256 与 runner 本地一致。
- [x] `latest.json` 指向已存在且可下载的 APK。
- [x] 每次发布都校验 GeekPlay APK 数量不超过 3；当前 Dashboard 实测为 1。
- [x] 清理失败时 release job 失败，不覆盖 `latest.json`。
- [x] `latest.json` 不缓存，版本 APK 使用 immutable cache。

### 应用

- [x] 当前已是最新版本时显示明确状态。
- [x] 有新版本时显示版本、大小和本地化说明。
- [x] 离线、超时、无效 JSON 均可重试且不阻塞主线程。
- [x] SHA 不匹配、包名错误、版本不递增、签名不同均拒绝安装。
- [x] API 22 可进入系统安装确认页。
- [x] API 26+ 未授权未知来源时先打开对应系统设置。
- [x] 用户取消下载或安装后不影响投屏和其他设置。
- [x] 重复下载使用临时文件，失败文件不会被当作完整 APK。

## 9. 已采用的实施决定

1. 以本地 `273062b1` 为基线，发布功能经 PR `#1`、签名线纠正经 PR `#2`
   合入私有 `main`；`v0.2.92` 精确指向 `5fd0acbc`。
2. 首版使用当前 `r2.dev` 地址验证，公开基址保持 GitHub variable 可替换。
3. 二进制、签名和 R2 凭据只存于 GitHub `release` environment secrets。
   R2 凭据轮换后先运行只读诊断，再撤销旧 Token。

## 10. 当前实施状态

已完成：

- `c48a2976`：本手册。
- `b00b1578`：独立 release workflow、`latest.json` 生成器及 Python 单测。
- `3bebc48e`：应用内手工检查、下载、身份/完整性校验、FileProvider 和系统安装入口。
- PR `#1` 由 merge commit `7660d5f3` 合入；PR `#2` 将当前安装签名线纠正后
  由 merge commit `5fd0acbc` 合入；两次 PR 与 `main` CI 均成功。
- PR `#3` 由 `79dbb634` 合入只读 R2 诊断工作流；PR CI
  `37858030280` 与 `main` CI `37858790118` 均成功。
- GitHub `release` environment 已创建。
- `R2_ACCOUNT_ID`、`R2_BUCKET`、`R2_PUBLIC_BASE_URL` 和
  `ANDROID_SIGNING_CERT_SHA256` repository variables 已配置。
- 三个二进制 environment secrets 已通过标准输入写入：
  `MFI_IDENTITY_PK8_BASE64`、`MFI_CERTIFICATE_P7B_BASE64`、
  `ANDROID_KEYSTORE_BASE64`。签名 keystore 已纠正为当前安装线的 `1e604d...`
  证书。
- `ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS` 和
  `ANDROID_KEY_PASSWORD` 已写入 environment secrets。
- `R2_ACCESS_KEY_ID` 和 `R2_SECRET_ACCESS_KEY` 已写入 environment secrets。
  替代凭据经只读运行 `37858823588` 验证成功，旧 GeekPlay R2 Token 已撤销；
  撤销后的复验运行 `37860420558` 再次成功。
- 本地 `0.2.92 / 102` debug 验收：146 Gradle tasks、786 tests、0 failures、
  lint 0 errors；APK 内更新 URL、FileProvider、安装权限和两个 MFi 文件均已核对。
- 标签 `v0.2.92` 指向 `5fd0acbc`；正式发布运行 `37855919335` 成功。
- 公网 `latest.json` 为 schema 1、`com.shihab.geekplay`、`0.2.92 / 102`、
  `minSdk 21`，指向 `geekplay-0.2.92-r2-updates.apk`。
- 公网 APK 大小为 `7921974` bytes，SHA-256 为
  `665d213661c3ac368c2ea1d7da507508890e1effb734a623011c94c4d5d27ea4`。
  独立下载后哈希与大小一致，v1/v2 签名通过，证书 SHA-256 为
  `1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871`。
- APK 仅包含预期的 `identity.pk8` 与 `certificate.p7b` 两项 MFi 资产，
  不包含 JKS、PKCS#12、PEM 或裸私钥容器。
- Cloudflare Dashboard 实测 `release` 根目录有 1 个 GeekPlay APK 和
  `latest.json`；`updates/` 为 PaperPlay 独立命名空间，不计入 GeekPlay 三版本保留。
- `latest.json` 响应为 `Cache-Control: no-store`，版本 APK 为
  `public, max-age=31536000, immutable`。

当前无缺失的外部配置。实体 E01 上从旧版 APK 触发系统安装器的端到端操作，留待下次
可连接车机时做发布后实机确认；API 22/26 分支、下载失败清理和签名拒绝路径已由
Robolectric 单测覆盖。

## 11. `geekplay/` 前缀迁移（0.2.93）

### 决策与边界

- 保持当前 `1e604d...1871` Android 签名线，保证后续同签名覆盖安装。
- 当前没有设备依赖 `0.2.92` 根目录更新地址，因此不保留根目录兼容副本。
- PaperPlay 的 `updates/` 目录不属于本次迁移，禁止移动、覆盖或删除。
- 先发布并验证 `geekplay/`，再删除根目录 `latest.json` 和
  `geekplay-0.2.92-r2-updates.apk`。

### 人工配置单

| 系统 | 路径 | 字段 | 目标值 | 验证方式 |
| --- | --- | --- | --- | --- |
| GitHub | `cuckoohello/geekplay` → Settings → Secrets and variables → Actions → Variables | `R2_PREFIX` | `geekplay` | `gh variable get R2_PREFIX --repo cuckoohello/geekplay` |
| Cloudflare R2 | `release/geekplay/` | `latest.json` | 0.2.93 manifest | 公网下载内容与 runner 一致 |
| Cloudflare R2 | `release/geekplay/` | `geekplay-0.2.93-r2-updates.apk` | 已签名 APK | SHA、大小、签名与 MFi 校验 |
| Cloudflare R2 | `release/` 根目录 | 旧 GeekPlay 发布对象 | 删除 | Dashboard 根目录不再显示两项旧对象 |

### 操作步骤

1. 配置 repository variable `R2_PREFIX=geekplay`。
2. 合并路径迁移代码，并确认普通 `main` CI 成功。
3. 创建 `v0.2.93`，等待 release workflow 完成。
4. 独立验证 `/geekplay/latest.json` 与 `/geekplay/<apk>`。
5. 删除根目录旧 `latest.json` 与旧 APK，保持 `updates/` 不变。
6. 运行只读 R2 workflow；它必须确认目录内 APK 不超过 3 且根目录旧对象为 0。

### 回滚

1. 根对象删除前：revert 路径迁移提交，旧 `0.2.92` 发布保持可用。
2. 根对象删除后：如需恢复，将 `geekplay/` 中已经验证的 manifest 与 APK
   复制回根目录；不要重新构建同版本不同字节的 APK。
3. 代码回滚仍必须使用更高 `versionCode`，不得复用已发布的 `103`。

### 验收

- [x] `v0.2.93` 精确指向合并后的目标提交。
- [x] Release APK 内更新地址为 `/geekplay/latest.json`。
- [x] `geekplay/latest.json` 指向同目录已存在 APK。
- [x] `geekplay/` 内 GeekPlay APK 数量不超过 3。
- [x] 根目录旧 `latest.json` 和旧 GeekPlay APK 均不存在。
- [x] `updates/` 内容在迁移前后保持不变。
- [x] APK SHA、大小、v1/v2 签名、证书指纹和两项 MFi 资产全部通过。

### 发布证据

- PR `#5` 以 `cc341fde70cc02567e3d79e7e8cf094293106563` 合入 `main`；
  PR CI `37863312685` 与 `main` CI `37864028203` 均成功。
- repository variable `R2_PREFIX` 已配置为 `geekplay`；标签 `v0.2.93`
  精确指向 `cc341fde70cc02567e3d79e7e8cf094293106563`。
- 正式发布运行 `37864829256` 成功。公开 manifest 为 schema 1、
  `com.shihab.geekplay`、`0.2.93 / 103`、`minSdk 21`，并指向
  `geekplay-0.2.93-r2-updates.apk`。
- 独立下载的 APK 为 `7921977` bytes，SHA-256 为
  `b925264f5642372f369e2b81d90de9ce9f3593e32feb3affe217e57671e4a608`；
  manifest、实际文件和 HTTP `Content-Length` 三者一致。
- APK 的 v1/v2 签名均通过，证书 SHA-256 为
  `1e604dc09dfc25eb9161c23462b1040972e509e9169f64ba10eafb2e4cef1871`。
  包内更新地址为
  `https://pub-3a716fcb07b84097b5d38cf6137cded1.r2.dev/geekplay/latest.json`。
- APK 仅包含 `assets/offline-mfi/identity.pk8` 与
  `assets/offline-mfi/certificate.p7b`；两项内容均与当前本地私有输入逐字节一致，
  且 APK 内没有 JKS、keystore、PKCS#12、PEM 或额外裸私钥容器。
- `geekplay/latest.json` 返回 `Cache-Control: no-store`；版本 APK 返回
  `Cache-Control: public, max-age=31536000, immutable`。
- 删除前，Cloudflare Dashboard 根目录仅有 `geekplay/`、`updates/`、
  `geekplay-0.2.92-r2-updates.apk` 和 `latest.json`。删除后仅剩两个目录；
  两个旧根 URL 均返回 HTTP 404，两个新前缀 URL 均返回 HTTP 200。
- `updates/` 在删除前后均显示 `bundles/`、`keys/`、`releases/` 和 `stable/`，
  本轮没有选择或修改该前缀。
- 删除后的只读复验运行 `37865752447` 在 `main@cc341fde` 成功，验证
  `geekplay/` 内 APK 数量不超过 3、manifest 指向对象存在，且根目录遗留计数为 0。

## 12. 版本名对象与 APK 内置发布说明（0.2.94 起）

- 新版本对象统一命名为 `geekplay-<versionName>.apk`，不再添加功能后缀。
- 已发布的 `0.2.92`、`0.2.93` 旧对象名属于历史证据，不重命名、不覆盖。
- `common/src/main/assets/geekplay-release-notes.json` 是发布说明唯一来源，并随 APK
  打包。每次递增 `versionName` 必须新增唯一的中英文条目。
- `release-r2.yml` 不再接收手工发布说明。它从已签名 APK 解出该 JSON，按 APK
  `versionName` 精确取值后生成 `latest.json`。
- 当前版本条目缺失、重复、中英文为空、APK 文件名不等于
  `geekplay-<versionName>.apk` 时，发布任务必须失败且不得替换 `latest.json`。

### 本轮复盘

1. zsh 中 `path` 是与 `PATH` 绑定的特殊数组变量；工具探测脚本不得将局部变量命名为
   `path`，应使用 `tool_path`，避免后续命令临时不可见。
2. `gh run watch` 在 PTY 中会重复输出完整历史；后续长构建使用
   `gh run view --json` 做有界状态检查，只在终态读取完整步骤结果。
3. Cloudflare R2 bucket 列表页是 `/buckets/release`，目录通过 `?prefix=...`
   进入；`/buckets/release/objects` 会被解释为名为 `objects` 的对象详情路径。

## 13. GitHub Actions 唯一发布源（0.2.94 起）

### 边界与变更矩阵

| 节点 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 正式 APK 构建 | 文档仍允许把本地 `assembleRelease` 视为发布构建 | 仅 `release-r2.yml` 在 GitHub runner 构建正式 APK | 本地环境不能代表受保护的 release environment | 本地 APK 只能用于开发验证 |
| APK SHA-256/大小 | 本地构建后预填“最终”值 | workflow 构建签名 APK 后动态计算并写入 `latest.json` | APK 包含构建提交信息，发布前无法预知最终字节 | PR 不记录尚未产生的正式 SHA/大小 |
| 本地发布入口 | `scripts/build-beta.py` 指向本地 release 命令 | 删除该 legacy helper | 避免产生第二套发布入口 | 正式发布只有 tag/手工 dispatch 两种触发方式 |
| 仓库根目录 APK | 旧文档要求复制或比较根目录 APK | 不创建、不比较、不跟踪根目录 APK | 根目录镜像来自旧手工交付流程 | Gradle 本地产物仅位于 `mobile/build/outputs/apk/` |
| 完整性校验 | 本地记录可能被误当成正式发布证据 | runner 本地、R2 私有端和公网下载三方字节比较 | 发布哈希只能基于 workflow 实际产物 | `create_update_manifest.py` 的动态 SHA 逻辑保留 |

### 操作步骤

1. 开发分支只运行源码测试、lint 和按需的 debug APK 验证。
2. 删除本地发布 helper；保留 Gradle 的私有资产、签名和更新地址环境变量接口，
   供 `release-r2.yml` 在 runner 临时目录中注入。
3. 合并经审核的源代码后，仅在收到明确发布指令时创建版本 tag 或手工运行
   `release-r2.yml`。
4. workflow 在 runner 构建并验证签名 APK，再动态计算 SHA-256 和大小，生成
   `latest.json`。
5. workflow 上传 APK、从公网回读并比较字节、清理旧版本，最后替换 manifest。

### 注意事项

- 不得在 PR 描述、源代码或发布前文档中预填正式 APK SHA-256 或大小。
- 本地 `assembleDebug`/`assembleRelease` 的输出可用于开发诊断，但不是 R2 发布产物，
  也不得复制到仓库根目录作为交付物。
- 不删除 `GEEKPLAY_AUTH_ASSETS_DIR`、`ANDROID_KEYSTORE_*`、
  `GEEKPLAY_GITEE_RELEASE_API_URL` 或 `GEEKPLAY_R2_UPDATE_MANIFEST_URL`；
  这些是 workflow 的显式输入接口，不是本地发布机制。
- 不删除 workflow 内的 SHA、签名、MFi、包名、版本、文件名和公网回读校验。
- 已发布版本文档中的历史 APK SHA-256 继续保留，作为当时远端对象的可追溯证据。

### 回滚

1. 文档或脚本清理有误时，以新提交 revert 本节对应提交，不改写分支历史。
2. 不恢复根目录 APK 镜像或本地发布 helper；若 workflow 不可用，应先修复 workflow，
   不得改走未审计的本地上传。
3. 本轮不创建 tag、不运行 release workflow、不修改 R2，因此无需远端对象回滚。

### 验收标准

- [x] `scripts/build-beta.py` 不再存在，且没有其他本地发布 wrapper。
- [x] 现行构建文档明确区分本地开发产物与 GitHub Actions 正式产物。
- [x] 现行流程不要求复制、比较或提交仓库根目录 APK。
- [x] PR 验收不要求预先提供正式 APK SHA-256 或大小。
- [x] `release-r2.yml` 仍在 APK 构建后动态计算 SHA-256/大小，并执行公网回读校验。
- [x] `scripts/check_public_tree.py` 和 manifest 单测通过。
- [x] Draft PR #7 保持 Draft，未创建 tag、未合并、未触发 R2 发布。
