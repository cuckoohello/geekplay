# GEELY E01 普通应用 Root 执行通道方案

> 本文保留 Root 通道的调查与设计依据。已实现的 UI、临时接管、system 动态 remount、
> 备份、替换和恢复流程以
> [GEELY-E01-GOC-FIRMWARE-MANAGEMENT.zh-CN.md](GEELY-E01-GOC-FIRMWARE-MANAGEMENT.zh-CN.md)
> 为准。

## 1. 目标

目标是在 GEELY E01（Android 5.1 / API 22）上安装普通签名的 DiPlay APK 后，由应用内部
获得一个可控的 Root 执行通道，用于：

1. 核验目标车机、固件和 `gocsdk` 身份；
2. 临时停止 init 管理的原厂 `gocsdk`；
3. 以 Root 身份启动 APK 携带的替代 `gocsdk`；
4. 让 DiPlay 继续通过 `/dev/socket/goc_spp` 使用 Bluetooth RFCOMM 数据通道；
5. 在主动退出、启动失败或应用异常退出后恢复 init 管理的 `gocsdk`。

这里的“Root 执行通道”不等于把 Android 应用进程的 UID 改成 0。推荐模型是：

```text
普通 DiPlay APK
  -> Binder 请求
  -> 原厂 ExtraUtilsService（init 以 root 启动）
  -> 受限 Root 命令 / Root supervisor
  -> 临时接管 gocsdk 生命周期
```

应用 UI、CarPlay 会话和网络逻辑继续运行在普通应用沙箱中，只有经过白名单定义的系统操作
进入 Root 通道。

## 2. 非目标

- 不安装 Magisk、SuperSU 或通用 `su`；
- 不把任意 Shell 终端暴露给用户、Intent、WebView 或网络；
- 不要求平台签名或 `android.uid.system`；
- 不默认修改 boot、recovery、SELinux policy 或 `/system/bin/gocsdk`；
- 不在 Root 通道验证前停止原厂蓝牙服务；
- 不让原厂和替代 `gocsdk` 同时持有 `/dev/goc_stpbt`；
- 不在第一阶段自动开机接管。

## 3. 分析基线

### 3.1 代码仓库

| 项目 | 值 |
| --- | --- |
| Repository | `/Users/bytedance/Projects/WirelessDiPlay` |
| Branch | `feat/e01-wireless-on-7b3667c` |
| HEAD | `c99c0bee95790c2a07e25817c68f6ba9dcda6c29` |
| 状态 | 工作区有用户未提交修改；实施时不得覆盖或回退 |

### 3.2 目标车机

| 项目 | 值 |
| --- | --- |
| 设备 | GEELY E01 / `GE13QJ` |
| Android | 5.1 / API 22 |
| 真车版本 | `SW0GE130703H5070.00013` |
| 原始真车 `gocsdk` SHA-256 | `10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952` |
| UUID128 v2 `gocsdk` SHA-256 | `e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c` |

当前测试车的 `/system/bin/gocsdk` 已由用户手工替换为 UUID128 v2。本文设计的“恢复原服务”
表示重新启动当前 `/system/bin/gocsdk`，并不自动保证它是出厂原版。需要恢复出厂文件时，
必须另外核验原始 SHA-256。

## 4. 已确认的固件能力

以下 `ExtraUtilsService` 证据来自离线固件 `SW0GE130809H5180.00157`。真车运行
`.00013`，因此接口必须先做实车只读验证。

| 证据 | 位置 | 结论 |
| --- | --- | --- |
| init 服务 | `init.project.rc:186-188` | `/system/bin/extra_utils` 以 `user root` 启动 |
| Binder 名称 | `service_contexts:166` | 服务名为 `ExtraUtilsService` |
| Java API | `utils_manager.dex` | `EVENT_SHELL=8`、`ACTION_SHELL_EXEC_CMD=0` |
| Binder 协议 | `IExtraUtilsService` | `getMessage` 的 transaction code 为 `6` |
| 原厂调用 | `EngineerMode` | 使用 `getMessage(8, 0, commandBytes)` 执行命令 |
| native 行为 | `/system/bin/extra_utils` | `EVENT=8/ACTION=0` 后调用 `popen(command, "r")` |
| 权限检查 | native 导入和控制流 | 未发现 `getCallingUid` 或 Android permission 校验 |

离线文件身份：

```text
extra_utils:
fd6816626c117abea6587332a50e255e6d577f53dd7aeb8856a295920438fbfd

utils_manager.dex:
887afc3fb8b4dc02837160fbe176cd26db80d0e5faf0c5f9306a098029ea6327
```

原厂工程模式的 APK 使用 `android.uid.system`。因此它能调用该服务不能证明普通
`/data/app` UID 也能调用。剩余的不确定点是 SELinux 是否允许 `untrusted_app` 查找
`extra_utils_service` 并完成 Binder transaction。

## 5. Binder 调用协议

推荐不复制完整厂商 SDK，也不直接依赖空的 `utils_manager.jar`。应用只实现最小 Binder
客户端，通过反射调用 Android 5.1 的隐藏 `ServiceManager.getService()`。

### 5.1 固定字段

| 字段 | 值 |
| --- | --- |
| Service name | `ExtraUtilsService` |
| Interface descriptor | `com.neusoft.alfus.os.IExtraUtilsService` |
| Transaction | `6` (`getMessage`) |
| Event | `8` (`EVENT_SHELL`) |
| Action | `0` (`ACTION_SHELL_EXEC_CMD`) |
| Payload | UTF-8 命令字节 |
| Reply | `byte[]`，命令标准输出 |

### 5.2 最小调用示意

以下代码只说明 Parcel 布局，不应直接作为开放的通用 Shell API：

```kotlin
private const val SERVICE_NAME = "ExtraUtilsService"
private const val DESCRIPTOR = "com.neusoft.alfus.os.IExtraUtilsService"
private const val TRANSACTION_GET_MESSAGE = 6
private const val EVENT_SHELL = 8
private const val ACTION_EXEC = 0

private fun findExtraUtilsService(): IBinder? {
    val serviceManager = Class.forName("android.os.ServiceManager")
    val getService = serviceManager.getMethod("getService", String::class.java)
    return getService.invoke(null, SERVICE_NAME) as? IBinder
}

private fun transactForProbe(binder: IBinder, command: String): String {
    val commandBytes = command.toByteArray(Charsets.UTF_8)
    require(commandBytes.size <= 220)

    val request = Parcel.obtain()
    val reply = Parcel.obtain()
    return try {
        request.writeInterfaceToken(DESCRIPTOR)
        request.writeInt(EVENT_SHELL)
        request.writeInt(ACTION_EXEC)
        request.writeByteArray(commandBytes)
        check(binder.transact(TRANSACTION_GET_MESSAGE, request, reply, 0))
        reply.readException()
        String(reply.createByteArray() ?: byteArrayOf(), Charsets.UTF_8)
    } finally {
        reply.recycle()
        request.recycle()
    }
}
```

生产实现必须隐藏此低层方法，只向业务代码暴露类型化操作，例如：

```text
ProbeRoot
InspectGocState
StageVerifiedPayload
StartTakeover
StopTakeover
RestoreSystemGoc
```

不得提供 `execute(command: String)` 形式的公共接口。

## 6. 原厂通道的限制

静态反汇编确认：

1. native 命令缓冲区为 256 字节，最多复制 255 字节；
2. 输出缓冲区为 2048 字节，最多返回约 2047 字节；
3. 只返回标准输出，标准错误不会自然进入结果；
4. `popen()` 是同步调用，长时间运行的子进程可能阻塞 Binder 线程；
5. 服务日志会输出完整命令和命令结果，命令中禁止出现密码、证书或配对材料；
6. `pclose()` 的退出状态未作为 Binder 返回值公开，不能把“返回非空”当作执行成功；
7. 输出按 C 字符串处理，不适合传输二进制或包含 NUL 的数据。

命令应使用绝对路径、固定参数并追加短结果标记：

```sh
/system/bin/id; rc=$?; echo __DIPLAY_RC:$rc
```

启动长驻进程时必须关闭并重定向三个标准文件描述符，否则 `getMessage()` 可能一直等待：

```sh
<root-supervisor> </dev/null >/dev/null 2>&1 & echo __DIPLAY_STARTED
```

## 7. 推荐代码边界

### 7.1 `E01RootBridge`

职责：

- 判断设备是否为经过允许的 E01 固件；
- 查找和监控 `ExtraUtilsService` Binder；
- 执行长度受限的固定命令；
- 解析结果标记、超时和 Binder 死亡；
- 输出脱敏诊断状态。

禁止：

- 接收界面输入的任意命令；
- 将 Binder 或命令执行能力暴露给 exported 组件；
- 把密码、MFi 数据、MAC 地址或其他隐私信息写入命令行。

### 7.2 `E01GocTakeoverManager`

职责：

- 串行化接管和恢复操作；
- 核验系统、替代文件和进程身份；
- 确认原厂进程停止后才启动替代进程；
- 确认替代进程退出后才恢复原厂服务；
- 将任意中间失败转换为恢复流程。

建议状态机：

```text
IDLE
  -> PREFLIGHT
  -> STOPPING_SYSTEM_GOC
  -> STARTING_REPLACEMENT
  -> ACTIVE
  -> STOPPING_REPLACEMENT
  -> RESTORING_SYSTEM_GOC
  -> IDLE

任意非 IDLE 状态失败
  -> RESTORING_SYSTEM_GOC
  -> IDLE 或 FAILED_SAFE
```

### 7.3 Root supervisor

不要让 APK 连续发送零散的 `kill`、`nohup` 和 `start` 命令完成接管。推荐由一个小型
Root supervisor 承担事务：

1. 记录 DiPlay owner PID；
2. 请求 init 停止 `gocsdk`；
3. 等待并确认原进程完全退出；
4. 启动经过 SHA-256 核验的替代二进制；
5. 监控替代进程和 DiPlay owner；
6. owner 消失、替代进程崩溃或收到停止请求时清理；
7. 重新启动 init 管理的 `gocsdk`；
8. 验证恢复结果后退出。

这样即使 Android 杀死 APK，也不会让原车蓝牙永久停在无守护进程状态。

## 8. 替代二进制分发

候选 `gocsdk-spp-uuid128-v2` 是 ARM32 PIE：

```text
ELF 32-bit LSB, ARM, interpreter /system/bin/linker
SHA-256 e2b71f11ae17f701469f3b60982dbc7a273bcab947f18fd1979e43df6428c54c
```

优先尝试将它作为仅 E01 使用的 APK native payload 分发。应用启动时使用 Java/Kotlin
重新计算 APK 内 payload 的 SHA-256，Root supervisor 再核验即将执行的文件。

需在只读 Root PoC 通过后分别验证：

- `extra_utils` 域能否读取应用私有目录；
- 是否允许执行 `nativeLibraryDir` 下的 PIE；
- 是否需要复制到 `/data/local/tmp`；
- 复制后的 SELinux label 是否允许执行；
- 动态链接器能否解析现有 `/system/lib` 依赖。

在这些条件未验证前，不确定最终使用 `assets`、`jniLibs/armeabi-v7a` 还是受控 staging
目录。

## 9. 数据流

```text
GeekPlaySessionService
  -> E01GocTakeoverManager
  -> E01RootBridge
  -> ExtraUtilsService.getMessage(8, 0, command)
  -> root /system/bin/sh
  -> Root supervisor
      -> stop init gocsdk
      -> launch verified replacement gocsdk
      -> monitor owner and child
      -> restore init gocsdk on exit
  -> /dev/socket/goc_spp
  -> GocSppTransport
  -> iAP2 / MFi / wireless CarPlay
```

Root 通道只管理进程和文件身份，不承载 iAP2 数据。Bluetooth 数据继续走现有
`GocSppTransport`，避免把高吞吐数据塞入受限的 Binder Shell 返回缓冲区。

## 10. 分阶段实施

### 阶段 0：实车身份核验

通过现有 SSH Root 只读采集：

```sh
getprop ro.build.display.id
service check ExtraUtilsService
ps -Z | grep extra_utils
busybox sha256sum /system/bin/extra_utils
busybox sha256sum /system/framework/arm64/utils_manager.odex
busybox sha256sum /system/bin/gocsdk
getprop init.svc.gocsdk
```

要求所有结果写入独立证据目录。`.00013` 文件未与 `.00157` 匹配前，不使用离线偏移或
哈希作为真车结论。

### 阶段 1：普通 APK 只读 Root 探针

新增仅开发构建可见的内部诊断入口，固定执行：

```sh
id; cat /proc/self/attr/current; getprop init.svc.gocsdk
```

本阶段不携带替代二进制、不停止服务、不写任何系统路径。

通过标准：

- APK 保持普通 `/data/app` 安装和现有签名；
- 能找到 `ExtraUtilsService`；
- transaction `6` 返回且没有 `SecurityException`；
- 输出包含 `uid=0(root)`；
- SELinux context 被完整记录；
- `init.svc.gocsdk`、PID、HFP 和 A2DP 状态均不变化。

### 阶段 2：文件可见性和短进程测试

使用无硬件访问的测试 ELF：

1. APK 解包测试 ELF；
2. Root 通道只执行读取、SHA-256 和一次立即退出；
3. 验证 Root 服务能读和执行该路径；
4. 验证输出标记、超时和错误分类；
5. 删除测试文件。

本阶段仍不得触碰 `gocsdk`。

### 阶段 3：一次性受控接管

必须由用户在前台明确触发：

1. 核验当前系统 `gocsdk` SHA-256；
2. 核验替代二进制 SHA-256；
3. 记录原厂进程、HCI FD、HFP/A2DP 和 socket 基线；
4. 启动 Root supervisor；
5. supervisor 停止 init `gocsdk` 并确认退出；
6. 启动替代 `gocsdk`；
7. 验证唯一进程树和 `/dev/socket/goc_spp` listener；
8. DiPlay 才允许发起一次 UUID128 SPP 连接；
9. 结束后立即走恢复流程。

### 阶段 4：异常恢复

分别测试：

- 用户主动断开；
- DiPlay Activity 退出；
- `GeekPlaySessionService` 停止；
- APK 进程被杀；
- 替代 `gocsdk` 崩溃；
- Binder 服务死亡；
- 蓝牙连接期间拔除或关闭相关链路。

每种情况都必须在限定时间内恢复 init 管理的 `gocsdk`。

### 阶段 5：可选自动接管

只有阶段 1 至 4 全部通过后，才讨论开机自动接管。默认仍应保留用户开关，并在连续启动
失败后永久回退原厂路径，直到用户再次显式启用。

## 11. 变更矩阵

| 项目 | 修改前 | 计划修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| APK 身份 | 普通应用 UID | 保持普通应用 UID | 缩小 Root 权限面 | UI 和协议栈仍受沙箱保护 |
| Root 入口 | 无 | 内部 `E01RootBridge` | 调用原厂 Root Binder | 不安装通用 `su` |
| 命令接口 | 无 | 固定操作枚举 | 防止任意命令注入 | 动态参数必须单独校验 |
| `gocsdk` 管理 | init 常驻 | 会话内由 supervisor 临时接管 | 避免 HCI 双占用 | 接管期间原厂蓝牙依赖替代进程 |
| 替代 ELF | 仓库根目录测试文件 | APK 内携带并校验 | 支持普通安装部署 | APK 体积增加约 2.8 MiB |
| `/system/bin/gocsdk` | 当前设备已手工替换 | 默认不再写入 | 降低启动和升级风险 | 重启仍由 init 启动系统文件 |
| 崩溃恢复 | 依赖人工 | supervisor 自动恢复 | 防止蓝牙长期不可用 | 新增独立生命周期组件 |
| 开机行为 | 原厂服务启动 | 初期不自动接管 | 先验证稳定性 | 无默认行为变化 |

## 12. 建议文件边界

以下仅为计划，不代表已经创建：

| 路径 | 职责 |
| --- | --- |
| `common/src/main/java/com/shilapi/xcertplay/e01/root/E01RootBridge.kt` | Binder 查找、transaction、结果解析 |
| `common/src/main/java/com/shilapi/xcertplay/e01/root/RootOperation.kt` | Root 操作白名单 |
| `common/src/main/java/com/shilapi/xcertplay/e01/goc/E01GocTakeoverManager.kt` | 接管状态机 |
| `mobile/src/main/jniLibs/arm64-v8a/libdiplay_root_supervisor.so` | Root 生命周期守护 |
| `mobile/src/main/jniLibs/armeabi-v7a/libdiplay_gocsdk.so` | UUID128 替代 GOC |
| `common/src/test/.../E01RootBridgeTest.kt` | Parcel、长度、返回码和拒绝路径测试 |
| `common/src/test/.../E01GocTakeoverManagerTest.kt` | 状态机和强制回滚测试 |

二进制最终目录应由阶段 2 的 SELinux 和执行测试决定，不能预先固定。

## 13. 安全要求

1. Root bridge 类和诊断组件均不得 exported；
2. 业务层只能提交枚举操作，不能提交 Shell 字符串；
3. 动态 PID 只允许十进制正整数，并再次读取 `/proc/<pid>/exe` 核验；
4. 所有文件路径由代码固定，不接受 Intent、网络或配置文件注入；
5. 每个 payload 必须有完整 SHA-256 allowlist；
6. 命令不得包含秘密，因为 `extra_utils` 会记录命令和输出；
7. 单条命令的 UTF-8 长度必须小于安全阈值 220 字节；
8. Binder 调用必须在专用工作线程执行并设置上层超时；
9. 同一时刻只允许一个接管事务；
10. 任何未知状态都进入恢复流程，不继续猜测执行；
11. 不开放通用 Root shell、文件浏览器或网络 RPC；
12. 发行构建可以保留类型化 Root 能力，但应移除原始命令调试入口。

## 14. 回滚方案

### 阶段 1 和阶段 2

- 停止应用并卸载测试 APK；
- 未修改系统文件，无额外系统回滚；
- 确认 `init.svc.gocsdk=running`。

### 阶段 3 运行时接管

supervisor 的强制恢复顺序：

1. 禁止新的 `goc_spp` 请求；
2. 关闭 DiPlay 持有的 LocalSocket；
3. 向替代 GOC 发送已验证的断开动作；
4. 终止替代进程并确认 PID 消失；
5. 仅在无 listener 时处理残留 `goc_spp` inode；
6. 执行 `/system/bin/start gocsdk`；
7. 验证 `init.svc.gocsdk=running`；
8. 验证进程 executable 指向 `/system/bin/gocsdk`；
9. 验证 HFP/A2DP 恢复。

若 supervisor 自身无法完成恢复，人工通过现有 SSH Root 执行同一顺序。不要直接启动第二个
`gocsdk`，也不要仅凭 socket 文件存在判断服务正常。

## 15. 完整验收清单

### Root 通道

- [ ] 真车版本、`extra_utils`、framework 和 `gocsdk` 哈希已记录；
- [ ] APK 位于 `/data/app`，没有平台签名或 system UID；
- [ ] `ExtraUtilsService` Binder 可从 APK 获取；
- [ ] 固定探针返回 `uid=0(root)`；
- [ ] SELinux context 已记录且目标操作没有 `avc: denied`；
- [ ] 超长命令、本地空 Binder、Binder death 和超时均失败关闭；
- [ ] 输出截断不会被误判为成功；
- [ ] 日志不包含秘密或真实协议 payload。

### 文件和进程

- [ ] APK payload SHA-256 与 allowlist 完全一致；
- [ ] Root 侧重新计算的 SHA-256 一致；
- [ ] 不修改 `/system/bin/gocsdk`；
- [ ] 任意时刻只有一个 GOC 进程树；
- [ ] 替代进程的 `/proc/<pid>/exe` 指向预期路径；
- [ ] `/dev/socket/goc_spp` 在 listener 和 inode 两层均验证；
- [ ] 替代进程异常退出后原厂服务自动恢复。

### 蓝牙与 CarPlay

- [ ] 停止原厂进程前记录 HFP/A2DP/PBAP 基线；
- [ ] 替代进程启动后 HFP/A2DP 不回归；
- [ ] UUID128 SDP 返回 RFCOMM channel；
- [ ] `SPP_CONNECT_IND result=0` 且 worker PID 稳定；
- [ ] iAP2 收到有效同步数据而不只是本地写成功；
- [ ] AA00、Identification、MFi 和 Wi-Fi handoff 分阶段记录；
- [ ] 主动退出和异常退出后原车电话、媒体与通讯录恢复。

### 重启

- [ ] 未启用自动接管时，重启只启动 init 管理的系统 `gocsdk`；
- [ ] DiPlay 不启动时没有替代进程和残留 listener；
- [ ] 连续失败保护不会形成开机循环；
- [ ] 恢复路径不依赖 ADB。

## 16. 失败即停条件

出现以下任一情况时停止后续阶段并保留证据：

- 普通 APK 无法查找或调用 `ExtraUtilsService`；
- Root 探针不是 UID 0；
- SELinux 拒绝读取、执行或管理 `gocsdk`；
- 真车 `.00013` 的 Binder 协议与离线 `.00157` 不一致；
- 当前 `/system/bin/gocsdk` SHA-256 不在允许列表；
- 原厂 `gocsdk` 停止后仍有进程持有 `/dev/goc_stpbt`；
- 替代 GOC 启动后出现双进程、重启循环或 HFP/A2DP 回归；
- supervisor 无法自动恢复 init 管理的服务；
- 任何步骤要求关闭 SELinux、修改 boot 或覆盖未知系统文件。

候选后续方案按优先级为：

1. 普通 APK 直接访问 `ExtraUtilsService`；
2. 由一个受信任的系统侧 shim 限制并代理 Root 操作；
3. localhost Dropbear 受控客户端，前提是密钥管理可接受；
4. 最后才评估 MTK 临时提权漏洞。

不采用来源不明的一键 Root 工具。

## 17. 外部配置

本方案不涉及 TCC、Viking、Monad 或云端配置。唯一人工配置项应放在 DiPlay 本地设置中：

| 字段 | 默认值 | 测试值 | 验证 |
| --- | --- | --- | --- |
| E01 Root 通道诊断 | 关闭 | 阶段 1 临时开启 | 仅出现只读探针 |
| E01 GOC 运行时接管 | 关闭 | 阶段 3 手工开启 | 显示完整 preflight 结果 |
| 开机自动接管 | 关闭 | 阶段 5 才允许 | 重启验收通过后启用 |

所有开关默认关闭，应用升级不得自动改变已有用户选择。
