# GeekPlay Gitee 与 R2 双发布实施手册

日期：2026-10-09

## 1. 基线、目标与边界

| 字段 | 已核对值 |
| --- | --- |
| GitHub 仓库 | `cuckoohello/geekplay` |
| 开发基线 | `main@cc37f796a6ae21ded949944e3344d8e5813f5f65` |
| 开发分支 | `feat/gitee-r2-updates` |
| 当前线上版本 | `0.2.95 / 105` |
| 当前 R2 manifest | `https://pub-3a716fcb07b84097b5d38cf6137cded1.r2.dev/geekplay/latest.json` |
| Gitee 账号 | `cuckoohello` |
| Gitee 发布仓库 | `https://gitee.com/cuckoohello/geekplay-releases` |
| Gitee 当前状态 | 公开、`main` 已初始化、尚无 Release |
| 目标版本 | `0.2.97 / 107` |

本轮允许修改代码、测试、工作流、文档和外部配置，并生成本地开发 APK。未收到新的
明确发布指令前，不创建 `v0.2.97` tag，不运行正式双发布 workflow。

## 2. 数据流

### 2.1 发布

```text
tag vX.Y.Z / 手工发布
  -> GitHub release environment
  -> runner 临时目录重建 MFi 与 Android 签名输入
  -> 查询 R2 不可变 APK：存在则作为 canonical APK；不存在才 test + lintRelease + assembleRelease
  -> 校验 canonical APK 的包名、版本、签名、MFi、内置双更新源与内置变更说明
  -> 创建或复用 R2 不可变版本 manifest：geekplay/manifests/geekplay-X.Y.Z.json
  -> R2 公网回读 APK 与版本 manifest
  -> Gitee 创建或复用同 tag Release
  -> Gitee 上传同一 APK，再上传 geekplay-X.Y.Z.json
  -> 从 Gitee latest API 解析附件并回读比较
  -> 清理 Gitee/R2 的第四旧版本
  -> 最后更新 R2 latest.json
```

首次发布的 R2 APK 与版本 manifest 是同版本的唯一 canonical 输入。Gitee 失败后的
手工恢复传入相同 `release_tag`，只从 R2 读取和重新验证该输入，不重新构建 APK，也不
允许覆盖同名对象。

### 2.2 App 更新

```text
用户点击“检查更新”
  -> GET Gitee /api/v5/repos/cuckoohello/geekplay-releases/releases/latest
  -> 从 assets 精确选择与 tag 对应的唯一 geekplay-X.Y.Z.json
  -> GET Gitee 版本 manifest
  -> 解析 schema 1 manifest
  -> 校验 tag 等于 v + manifest.versionName
  -> 成功：不访问 R2
  -> 网络、HTTP、JSON、附件或 manifest 无效：GET R2 latest.json

用户确认下载
  -> 优先下载所选 Gitee Release 中的 APK
  -> 网络或 APK 校验失败：下载 R2 同名 APK
  -> SHA-256 + 大小 + 包名 + versionCode + Android 签名证书校验
  -> Android 系统安装确认页
```

Gitee 成功返回合法 manifest 但版本不高于本机时，结果为“已是最新”，不额外请求 R2。
正式 workflow 固定先完成 Gitee 后再替换 R2 manifest，避免 R2 比 Gitee 更新而客户端
无法触发回退。

## 3. API 与下载协议证据

- Gitee 最新 Release：
  `GET https://gitee.com/api/v5/repos/{owner}/{repo}/releases/latest`。
- 创建 Release：
  `POST https://gitee.com/api/v5/repos/{owner}/{repo}/releases`。
- 上传附件：
  `POST https://gitee.com/api/v5/repos/{owner}/{repo}/releases/{release_id}/attach_files`。
- 公开附件路径：
  `https://gitee.com/{owner}/{repo}/releases/download/{tag}/{file}`。
- Gitee 普通项目单个 Release 附件上限为 100 MB；当前 GeekPlay APK 约 8 MB。

App 只接受 `https://gitee.com` 下与配置仓库、最新 Release tag 和附件名
`geekplay-X.Y.Z.json` 完全匹配的 URL，不接受 API 返回的任意第三方 URL。

## 4. 变更矩阵

| 节点 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 正式 APK 构建 | GitHub Actions 构建一次并仅发布 R2 | 同一 runner APK 同时发布 Gitee 与 R2 | 避免国内网络只依赖 R2 | 字节、签名、版本完全一致 |
| App manifest 配置 | 单个 `UPDATE_MANIFEST_URL` | Gitee latest API + R2 manifest 两个独立字段 | 明确主备职责 | 旧单 URL 不再作为正式构建接口 |
| 检查更新 | 读取一个 manifest | Gitee API/附件失败后读取 R2 | 国内优先 | 成功命中 Gitee 时不访问 R2 |
| APK 下载 | manifest 同目录单 URL | Gitee APK 失败后尝试 R2 同名 APK | manifest 成功不代表大文件一定可下载 | 两次下载都执行完整 APK 校验 |
| Gitee 仓库 | 私有空仓库 | 公开发布仓库、默认分支初始化 | 车机不能携带 Gitee 凭据 | Release API 与附件可匿名读取 |
| Gitee 凭据 | 无 | 仓库级 Token，仅 `projects` 权限 | workflow 需要创建 Release/附件 | Token 只存 GitHub release environment |
| R2 版本检查点 | 仅有不可变 APK | 不可变 APK + `manifests/geekplay-X.Y.Z.json` | 重试必须复用同一 APK 与 manifest 字节 | Gitee 半完成发布可无构建恢复 |
| Gitee APK 上传 | 单次上传 300 秒、最多三次 | 单次上传 15 分钟、最多两次；每次失败先回读附件 | 跨境链路允许长写入，避免重复附件 | 4xx 不重传；网络/5xx 仅有限重试 |
| 手工发布 | 无版本输入的 workflow dispatch | 必须传 `release_tag=vX.Y.Z` | 明确恢复对象与 tagged source commit | 已有 R2 APK 时跳过 assembleRelease |
| 保留策略 | R2 最多 3 个 APK | R2 最多 3 个 APK；Gitee 最多 3 个 Release | 控制附件空间 | 删除只发生在新版本双端验证后 |
| 发布完成点 | R2 manifest 替换成功 | Gitee 公开回读成功且 R2 manifest 最后替换成功 | 防止 R2 宣告一个 Gitee 未完成的版本 | 失败可安全重跑同 tag |

## 5. 外部系统人工配置单

### 5.1 Gitee

| 路径 | 精确字段 | 当前值 | 目标值 | 验证方式 |
| --- | --- | --- | --- | --- |
| `cuckoohello/geekplay-releases` → 管理 → 基本信息 | 是否开源 | 已开源 | 开源（所有人可见） | 已验证：未登录请求仓库 API 返回 200 |
| 仓库首页 | 默认分支 | `main`，已有 README | `main`，至少包含 README | 已验证：`GET /repos/...` 返回 `default_branch=main` |
| 私人令牌 → 生成新令牌 | 类型 | 未配置 | 仓库级私人令牌 | Token 详情显示仅一个仓库 |
| 私人令牌 | 仓库范围 | 未配置 | `cuckoohello/geekplay-releases` | 不能访问其他私有仓库 |
| 私人令牌 | 权限 | 未配置 | 仅 `projects` | 可创建 Release/附件；无 keys/groups 等权限 |
| 私人令牌 | 描述 | 未配置 | `geekplay-github-actions-release` | Token 列表可追溯 |

仓库公开后不放 MFi、JKS、Token 或源码私有配置。Release APK 本身仍包含可提取的
实验性 MFi 身份，这与当前 R2 发布边界相同。

### 5.2 GitHub

在 `cuckoohello/geekplay` → Settings → Environments → `release` 配置：

| 类型 | 精确名称 | 目标值 |
| --- | --- | --- |
| Environment secret | `GITEE_ACCESS_TOKEN` | 上述仓库级 Gitee Token |
| Repository variable | `GITEE_OWNER` | `cuckoohello` |
| Repository variable | `GITEE_REPO` | `geekplay-releases` |
| Repository variable | `GITEE_TARGET_COMMITISH` | `main` |

验证命令只读取名称或非敏感变量，不打印 Token：

```sh
gh secret list --repo cuckoohello/geekplay --env release
gh variable get GITEE_OWNER --repo cuckoohello/geekplay
gh variable get GITEE_REPO --repo cuckoohello/geekplay
gh variable get GITEE_TARGET_COMMITISH --repo cuckoohello/geekplay
```

## 6. 实施步骤

1. 将版本顺延为 `0.2.97 / 107`，新增内置中英文变更说明。
2. 将 Android manifest 的单更新 URL 拆成 Gitee latest API 与 R2 manifest。
3. App 增加 Gitee Release 响应解析、manifest 主备读取和 APK 下载回退。
4. 为 Gitee 成功、网络失败、无附件、非法附件 URL、非法 manifest、R2 回退、
   Gitee APK 失败和双端失败补单测。
5. 重构 release workflow：首次构建后在 R2 暂存 APK 与版本 manifest，Gitee 发布并
   回读，最后替换 R2 manifest。
6. 对同 tag 重跑实现幂等：存在 R2 检查点时复用并重新验证，不重新构建或覆盖对象。
7. Gitee/R2 两端完成后再删除各自第四旧版本。
8. 更新 BUILD 与发布文档，执行 Python、Android 全量单测、lint 和开发 APK 验收。
9. 只提交到开发分支并创建 Draft PR；不自动发布 0.2.97。

## 7. 注意事项

- App 不携带 Gitee Token，Gitee 仓库与 Release 必须允许匿名读取。
- Gitee API 成功但附件缺失、重复、非 HTTPS、仓库路径不匹配或 tag 非语义版本，
  一律视为主源失败并回退 R2。
- Gitee tag 只定位 Release；客户端还要求 `tag == "v" + manifest.versionName`，
  更新可用性始终根据 Android `versionCode` 判断。
- 已构建但尚未采用 tag 绑定 codec 的旧 APK 会把缺失的 Gitee `latest.json` 视为主源
  失败并回退 R2；不为旧客户端保留 Gitee `latest.json` 兼容附件。
- App 仅接受受控 HTTPS 重定向：同 host，或 Gitee 的
  `gitee.com -> foruda.gitee.com` 附件跳转；其他跨域、降级 HTTP 或含 user-info
  的跳转一律拒绝。
- Gitee manifest 与 R2 manifest 使用同一文件，不能分别生成发布时间或哈希不同的
  两份 JSON。
- workflow 日志不得打印 Token；Token 只通过环境变量和请求体使用。
- Gitee Release 在附件上传期间可能短暂可见，但版本 manifest 最后上传；此时 App
  会把附件缺失视为失败并回退仍指向上一版本的 R2。
- APK 附件上传使用 15 分钟请求超时且不在 HTTP 层自动重放。若连接在写入或响应阶段
  超时，脚本会先最多三次回读同 tag Release；确认附件已存在则直接校验字节，不重复
  上传。仅在附件仍不存在且错误属于网络或 5xx 时，才最多重新提交两次。
- 删除旧 Gitee Release/R2 APK 只在新 APK 已完成 Gitee 与 R2 公开回读后执行；
  R2 `latest.json` 始终最后替换。

## 8. 回滚

### App

1. revert 双源更新提交，恢复单 R2 manifest 配置。
2. 已发布 App 不迁移偏好数据；下一修复版必须使用更高 `versionCode`。
3. Gitee 故障时无需发布新 App，客户端会自动回退 R2。

### Workflow

1. Gitee 失败且 R2 manifest 未替换：以同一 `release_tag` 手工恢复；R2 客户端仍看到旧版。
2. Gitee 成功、R2 最终步骤失败：以同一 `release_tag` 恢复；从 R2 检查点补最终 pointer。
3. R2 版本检查点校验失败：停止发布，不覆盖；调查对象来源后再决定是否递增版本。
4. 需要停用 Gitee 时，先发布恢复单 R2 的更高版本，再撤销 Token 或改回私有。

### 外部配置

1. 在 GitHub 删除 `GITEE_ACCESS_TOKEN`，workflow 将在构建前明确失败。
2. 在 Gitee 撤销对应仓库级 Token。
3. 将仓库改回私有会立即让 Gitee 主源不可用，但已安装双源版本会回退 R2。

## 9. 验收清单

### 静态与单测

- [x] 正式 APK 注入路径已验证：同时存在两个 HTTPS 更新源，且 Gitee 在前、R2 在后。
- [x] Gitee latest API 只接受目标 owner/repo、与合法 tag 对应的唯一版本 manifest。
- [x] Gitee tag 必须与 manifest versionName 一致，否则回退 R2。
- [x] Gitee manifest 成功时不读取 R2。
- [x] Gitee API、附件、manifest 任一失败时读取 R2。
- [x] Gitee APK 下载或校验失败时下载 R2 APK。
- [x] 两端都失败时清理 partial/complete APK 并显示稳定失败类型。
- [x] SHA、大小、包名、版本递增和签名证书校验没有放宽。

### GitHub Actions

- [ ] 缺 `GITEE_ACCESS_TOKEN` 或任一 Gitee variable 时在私有输入落盘前失败。
- [ ] 首次发布 runner 只执行一次 `assembleRelease`；恢复发布不执行 `assembleRelease`。
- [ ] Gitee 与 R2 公网 APK SHA-256、大小均等于 runner 产物。
- [ ] 两端 manifest 逐字节一致，且 APK 内变更说明与 manifest 一致。
- [ ] Gitee APK 或 JSON 半完成时，手工恢复从 R2 版本检查点补齐且字节一致。
- [ ] Gitee 与 R2 均最多保留 3 个版本。
- [ ] 所有私有临时输入在成功或失败后删除。

### 外部系统

- [x] 未登录状态可读取 Gitee 仓库 API、`main` 分支和 README；首个 Release 后复验
  latest API、manifest 和 APK。
- [ ] Gitee 仓库级 Token 仅作用于 `geekplay-releases` 且只有 `projects` 权限。
- [ ] GitHub 普通 PR/push CI 无权读取 `release` environment secrets。
- [ ] 未创建 `v0.2.97`，未运行正式双发布 workflow。
