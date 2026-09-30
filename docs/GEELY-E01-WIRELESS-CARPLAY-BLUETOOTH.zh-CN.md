# GE13/E01 无线 CarPlay 蓝牙链路调查

## 1. 目标与边界

目标：从 GE13 固件中还原原车蓝牙实现，确认无线 CarPlay 所需的蓝牙
iAP2/RFCOMM 与 Wi-Fi 接力能力，并为后续真车 PoC 提供可追溯依据。

本轮只做静态取证和方案设计：

- 不修改固件、APK、native 二进制或 DiPlay 源码；
- 不执行蓝牙栈切换、设备节点改名或服务启停；
- 不停止 `gocsdk`、不启用 `mtkbt`，不改变系统蓝牙控制器归属；
- 不发送 MFi 证书、Wi-Fi 密码或 iAP2 控制消息；
- 不假定 SDK 中存在的接口和常量在本车固件中真实可用；
- 不涉及 TCC、Viking、Monad 或云端配置。

证据等级：

- **已确认**：可由固件文件、反编译代码或 ELF 指令直接证明；
- **高概率**：静态证据充分，但仍依赖真机运行时状态；
- **待验证**：必须通过车机和 iPhone 实测才能确认。

## 2. 版本基线

### 2.1 离线解包固件

来源：`firmware/system_extracted/build.prop`

| 字段 | 值 |
| --- | --- |
| `ro.build.display.id` | `SW0GE130809H5180.00157` |
| `ro.build.version.release` | `5.1` |
| `ro.build.version.sdk` | `22` |
| `ro.product.model` | `E01` |
| `ro.product.device` | `GE13QJ` |
| `ro.mediatek.platform` | `MT6735` |
| `ro.build.type` | `user` |
| `ro.build.tags` | `test-keys` |

关键文件 SHA-256：

| 文件 | SHA-256 |
| --- | --- |
| `/system/bin/gocsdk` | `5edf2271550e7b1ee862ecc06528d94325d18c2040994cf53476db85bee0a58f` |
| `/system/bin/mtkbt` | `66571d6a6db29364a3b4ccf084b7da78de2442412b70be22cf4a764eac89eb87` |
| `Bluetooth-GocBtAPI.apk` | `aff5a4de709f95392e92158a348ad0c9a584d616d1e07203da307437ee009674` |
| `XCBTService.apk` | `034b0548ddb4288819a0ac0448fc628e1ff486fb3b42bad4901541ec6b92a71e` |
| `XCBTPhone3.apk` | `40ed2ee9ccfdcf1a7d6b298f9635c4aa83c5ff6d13b33df0ede4a8db66b9a094` |
| `btphoneNF.apk` | `e387f0e12bfbc495bc210d30908d057b0e25c2148bb2719b995ac879f626667d` |
| `Bluetooth.apk` | `eedbafc38a791f836ffc9e3d1bc32554bd562bff9b311348888609d2f67419d5` |
| `/system/lib64/libserial_goc.so` | `35d53ac92ee16360d309fc300bc530c4bbe8f40b865160416a1f5e3b51bc0f06` |

当前 GE13 分析目录没有 Git remote，也没有提交；固件显示版本和以上哈希是本调查
的版本锚点。

### 2.2 真车运行固件

2026-09-28 通过 `root@192.168.43.1` 执行只读 SSH 采集：

| 字段 | 真车值 |
| --- | --- |
| `ro.build.display.id` | `SW0GE130703H5070.00013` |
| Build fingerprint | `NEUSOFT/full_ge13_qj_2wk/ge13_qj_2wk:5.1/LMY47D/1593758676:user/test-keys` |
| Android | `5.1 / API 22` |
| 设备 | `E01 / GE13QJ / MT6735` |
| root 身份 | `uid=0(root) gid=0(root) context=kernel` |
| 真车 `/system/bin/gocsdk` SHA-256 | `10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952` |

已拉取到本地并完成校验的 `.00013` 组件：

| 文件 | 大小（字节） | SHA-256 | 与 `.00157` 比较 |
| --- | ---: | --- | --- |
| `/system/bin/gocsdk` | 2,841,668 | `10e594dff333a9b49b939439db6ac7992c23d1df1a4486894b63967dd003f952` | 不同 |
| `/system/lib64/libserial_goc.so` | 34,256 | `35d53ac92ee16360d309fc300bc530c4bbe8f40b865160416a1f5e3b51bc0f06` | 完全相同 |
| `Bluetooth-GocBtAPI.apk` | 465,615 | `6f06c72d6e418440cf62848bd88b8dbeb146dc015965acc6116d813e4667f45f` | 不同 |
| `XCBTService.apk` | 1,880,024 | `390f0664f6ce0fc4fb7330722018de093b07e9527053130bb289826136f1156b` | 不同 |
| `XCBTPhone3.apk` | 10,339,435 | `00a3851dd8d1dd5dce05f0d2c7470dab37f10bc32357b19517dacae52812d61d` | 不同 |
| `btphoneNF.apk` | 901,429 | `677096677fcc96eca0b352199a6366005d7357a1e9f5d433d8eee82deafe4344` | 不同 |
| `/system/framework/ecarx-adapter.jar` | 4,993 | `94516d8ac93804db834fcbaf7db47348e265413d5ce630a7df08b96c86cf8649` | 不同 |
| `/system/config.ini` | 13,587 | `e3a016b3920d35906b7a23666e9209487591351154bc10bd5bea6ac994b0537a` | 完全相同 |

`/data/goc/libtransport.so` 的本地文件为 0 字节，远端曾报告大小 116,496 字节、
SHA-256 `133b7f0034838ef3567b5d1646d270bc1c9483dcb96a256644a6e828ca8498c1`。
该副本无效，本轮不把它作为证据。

真车版本 `.00013` 早于离线包 `.00157`，且 `gocsdk` 哈希不同。因此第 5 节的具体
ELF 偏移按版本分别记录，不能跨版本直接套用。

### 2.3 DiPlay

- 仓库：`/Users/bytedance/Projects/DiPlay`
- 当前分支：`feat/android-5.1-wired-carplay`
- 2026-09-28 本轮复核 HEAD：`88f5d58f1bb3503892d2f547b991b18c6f61d9ec`
- 调查时最新远端：`origin/main=eae4e7babafb91f2768687061b5f22515b8cf444`
- 无线准备分支：`feat/e01-wireless-prep=b8b6f8d686989a2c8cf239ddd1d1d45da34141b1`

当前分支相对本地记录的 `origin/main` 为 ahead 18、behind 3，且存在用户未跟踪
调试文件。本轮未修改 DiPlay，也未重新访问远端；不能直接将本地文件视为最新主线。

## 3. 原车蓝牙架构

### 3.1 业务数据流

```text
XCBTPhone3
  -> ecarx.bluetooth API / XCBTService
  -> ecarx-adapter BtImpl
  -> btphoneNF BtManagerService
  -> com.nforetek.bt NfService*
  -> /dev/goc_serial，AT# 文本协议
  -> /system/bin/gocsdk
  -> 蓝牙控制器
  -> iPhone
```

关键证据：

1. `XCBTPhone3` 使用 `ecarx.bluetooth.*`，不是 `android.bluetooth.*`。
2. `BtImpl` 绑定
   `com.neusoft.geely.btphone.nf/.BtManagerService`：
   `analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/bt/BtImpl.java:30-42,115-119`。
3. `BtManagerService` 再绑定 `com.nforetek.bt` 的 HFP、PBAP 和 Bluetooth 服务：
   `analysis/btphoneNF/sources/com/neusoft/geely/btphone/nf/BtManagerService.java:42-84,176-205`。
4. `GocsdkService` 默认 `use_socket=false`，打开 `/dev/goc_serial`，波特率
   `115200`：
   `analysis/gocbtapi/sources/com/goodocom/gocsdkserver/GocsdkService.java:55,895-1036`。
5. 命令格式为 `AT#<两字符命令>\r\n`：
   `analysis/gocbtapi/sources/com/goodocom/gocsdkserver/GocsdkService.java:1030-1036`。
6. init 以 root 常驻启动 `/system/bin/gocsdk`：
   `firmware/boot_unpacked/ramdisk_extracted/init.rc:688-692`。

### 3.2 AOSP/MTK 栈仍存在

固件同时包含：

- `com.android.bluetooth`，版本 `5.1-1628440753`；
- `/system/bin/mtkbt`；
- `/system/lib/hw/bluetooth.default.so`；
- `/vendor/lib/hw/bluetooth.blueangel.so`；
- `/dev/stpbt` 的 uevent 权限定义；
- `bt_stack.conf` 中 RFCOMM、SDP、GATT 配置。

`mtkbt` 在 `init.mt6735.rc:1069-1075` 中定义为 `late_start` 服务。

但是 `gocsdk` 内存在条件执行的：

```text
stop mtkbt
rename("/dev/stpbt", "/dev/goc_stpbt")
```

对应 ELF 代码区域约为 `0xFA9A-0xFB04`；当检测到模块类型 `0x8009` 或
`0x800A` 时，还会在 `0xBE038-0xBE056` 再次执行 `stop mtkbt`。

因此，静态结构不是两个可同时工作的蓝牙栈，而更可能是 GOC 在启动时接管同一
MTK HCI 设备。实际模块类型和运行状态必须在真机确认。

真车 `.00013` 已确认：

- `init.svc.gocsdk=running`，主 PID 为 `306`；
- `init.svc.mtkbt=stopped`；
- `/dev/goc_stpbt` 存在，`/dev/stpbt` 不存在；
- `/proc/306/fd/13` 指向 `/dev/goc_stpbt`；
- `com.android.bluetooth` 进程存在，但 `dumpsys bluetooth_manager` 报告
  `enabled=false`、`state=10`、地址为占位值 `00:00:00:00:00:00`、
  `Bluetooth Service not connected`。

这把“GOC 接管 HCI、AOSP 蓝牙服务无底层连接”从高概率判断提升为真车已确认。

## 4. 协议能力矩阵

| 能力 | 配置/native | Java/AIDL | 原车业务接入 | 结论 |
| --- | --- | --- | --- | --- |
| HFP Client | 有 | 完整 | 有 | 已确认可用 |
| A2DP Sink | 有 | 完整 | 有 | 已确认可用 |
| AVRCP CT | 有 | 完整 | 有 | 已确认可用 |
| PBAP Client | 有 | 完整 | 有 | 已确认可用 |
| SPP | native 有完整状态机 | 空实现 | 无 | 当前不可直接调用 |
| iAP/iAP2 | 只有通用 SDK 常量 | 无实现 | 无 | 不可据此认定支持 |
| GATT Server/BLE | native/config 有痕迹 | GATT 方法返回失败 | 无 | 当前上层不可用 |
| MAP/HID/OPP | config/API 有声明 | 多数为空实现 | 无 | 仅接口残留 |
| PAN | native/config 有命令 | XCBT 未接入 | 无 | 待真机验证 |
| Android RFCOMM | AOSP APK/HAL 存在 | 标准 API 存在 | 原车 UI 不使用 | 候选替代路径 |

补充证据：

- `CommandBluetoothImp.getBtRemoteUuids()` 固定返回 `39`，即
  HFP+A2DP+AVRCP+PBAP，不做真实 SDP 查询：
  `analysis/gocbtapi/sources/com/goodocom/gocsdkserver/CommandBluetoothImp.java:65-93,519-522`。
- `BtImpl.getSpp()`、`getGattServer()`、`getHid()`、`getMap()` 均返回 `null`：
  `analysis/ecarx-adapter/sources/com/ecarx/xui/adaptapi/bt/BtImpl.java:90-113`。
- `BtManagerService` 对相同能力再次返回 `null`：
  `analysis/btphoneNF/sources/com/neusoft/geely/btphone/nf/BtManagerService.java:121-140`。
- `CommandSppImp` 的注册、连接、断开、发送和状态方法均为空：
  `analysis/gocbtapi/sources/com/goodocom/gocsdkserver/CommandSppImp.java:14-50`。

`PROFILE_IAP=8192` 只存在于通用 NForetek/ECarX 常量集合中。没有调用方、服务
实现或 native iAP 状态机与之对应，因此它是接口遗留证据，不是功能证据。

## 5. GOC SPP native 取证

### 5.1 `goc_spp` 代码存在

`gocsdk` 的字符串和反汇编显示：

- RESERVED LocalSocket 名称：`goc_spp`；
- 最多维护 10 个 socket 客户端槽位；
- 每个客户端先累计读取 12 个 ASCII 字符；
- 这 12 字节被解释为不带冒号的远端蓝牙 MAC；
- 之后 socket 数据与 native SPP 数据双向转发；
- 如果启用，socket 创建模式为 `0666`。

关键 ELF 偏移：

| 行为 | 真车 `.00013` | 离线 `.00157` |
| --- | --- | --- |
| `goc_spp` 字符串 | `0x145110` | `0x145834` |
| SPP scheduler task 注册门控 | `0x1AA74 -> 0xBDB54` | `0x1AC24 -> 0xBE0EC` |
| socket 创建门控 | `0x353FE -> 0xBDB54` | `0x358DE -> 0xBE0EC` |
| 创建 `goc_spp` | `0x35406-0x35410` | `0x358E6-0x358F0` |
| socket reader 门控 | `0x35552 -> 0xBDB54` | `0x35A32 -> 0xBE0EC` |
| 累计读取 12 字节 MAC | `0x3557E-0x355B4` | `0x35A5E-0x35A94` |
| socket listener 门控 | `0x3585A -> 0xBDB54` | `0x35D3A -> 0xBE0EC` |

### 5.2 两版固件都将 `goc_spp` 编译关闭

真车 `.00013` 的门控函数是：

```text
0xBDB54  movs r0, #0    ; 文件字节 00 20
0xBDB56  bx   lr        ; 文件字节 70 47
```

离线 `.00157` 的对应函数是：

```text
0xBE0EC  movs r0, #0
0xBE0EE  bx   lr
```

`.00013` 中同一函数同时控制：

1. `SPP_IFACEQUEUE`、`spp_iface`、`SPP_APP_QUEUE` 等 SPP scheduler task 的注册；
2. `/dev/socket/goc_spp` 的创建；
3. SPP socket reader；
4. SPP socket listener。

该函数没有参数，不读取 `/system/config.ini`、Android property、NVRAM 或其他
文件。两版 `config.ini` 完全相同，也没有 `SPP_ENABLE`、`has_spp` 等开关键。
因此它是编译期 feature accessor，不是可通过配置打开的运行时开关。

结论：`.00013` 与 `.00157` 都不会创建 `/dev/socket/goc_spp`，而且不会注册
SPP scheduler task。`SP/SH/SG/SY` 文本常量仍存在，但没有可工作的 SPP 子系统。
真车 `/proc/net/unix` 没有相应条目，与静态控制流完全一致。

### 5.3 GOC 使用标准 SPP UUID

native SPP 初始化及连接路径硬编码 `0x1101`：

| 用途 | 真车 `.00013` | 离线 `.00157` |
| --- | --- | --- |
| SPP 初始化 | `0x4700E` | `0x474EE` |
| RFCOMM/SDP 连接路径 1 | `0x47844` | `0x47D24` |
| RFCOMM/SDP 连接路径 2 | `0x4799C` | `0x47E7C` |

`0x1101` 是 Bluetooth Serial Port Profile UUID。DiPlay 原无线实现连接的 iPhone
iAP2 UUID 是：

```text
00000000-deca-fade-deca-deafdecacafe
```

已扫描 `gocsdk` 的 ASCII 及该 UUID 的常见二进制字节序，没有命中。公开的 GOC
命令也只有：

```text
SP[addr:12]       连接 SPP
SH[index:1]       断开 SPP
SG[index:1][data] 发送 SPP 数据
```

证据：`firmware/system_extracted/config.ini:83-86,185-188`。

结论：即使将 `goc_spp` 特性开关补为 true，当前路径仍只会搜索标准 SPP，不能
自动等价为 iPhone iAP2 RFCOMM。

### 5.4 Java/Binder SPP 入口为空

`.00013` 的 `Bluetooth-GocBtAPI.apk` 虽然声明了可绑定的 `NfServiceSpp`，其
`onBind()` 只返回 `GocsdkService.spp`：

- `analysis/runtime-SW0GE130703H5070.00013/decompiled/gocbtapi/sources/com/nforetek/bt/service/NfServiceSpp.java:25-29`

实际 `CommandSppImp` 的 ready、注册回调、连接、断开、状态查询全部返回 `false`，
发送方法为空：

- `analysis/runtime-SW0GE130703H5070.00013/decompiled/gocbtapi/sources/com/goodocom/gocsdkserver/CommandSppImp.java:14-50`

业务层 `BtManagerService.getSpp()` 也直接返回 `null`：

- `analysis/runtime-SW0GE130703H5070.00013/decompiled/btphoneNF/sources/com/neusoft/geely/btphone/nf/BtManagerService.java:121-140`

AIDL 中的 `PROFILE_IAP` 和 `onSppAppleIapAuthenticationRequest` 只存在于通用接口
及 demo callback；当前实现没有任何调用源。它们不能绕过 native feature gate。

### 5.5 128 位 SDP 与调试 TCP 入口

底层协议栈包含 `cmSdcUuid128RfcSearchReqHandler`，证明所集成的协议栈本身具备
处理 128 位 SDP 查询的基础代码。但当前产品封装存在以下限制：

- `gocsdk` 没有导出该函数或其他 RFCOMM API；
- Binder、AT 命令与 LocalSocket 都没有接收 128 位 UUID 的接口；
- SPP profile manager 的实际调用仍传入 16 位 `0x1101`；
- `DECA...CAFE` UUID 的 ASCII 和常见二进制字节序均未出现在 `gocsdk`。

`gocsdk` 还包含一个绑定 `0.0.0.0:4349` 的旧式 TCP command shell，接收字符串后
直接调用 `system()`。它仅在模块类型 `0x800A` 的启动分支出现，既不是 RFCOMM API，
也不是可接受的生产接入面，不应作为 DiPlay 的传输协议。

固件中的 `/system/lib/libmtkbtextspp.so` 导出了 `btmtk_spp_enable_req()`、
`btmtk_spp_activate_req()` 和 `btmtk_spp_connect_req()`，但它依赖 MTK `mtkbt`
服务及其 socket。当前控制器由 GOC 独占且 `mtkbt=stopped`，所以这不是 GOC 的
隐藏 SPP 开关。

## 6. Wi-Fi 能力

固件已具备无线 CarPlay 后半段所需的基础设施：

| 能力 | 证据 | 状态 |
| --- | --- | --- |
| 5 GHz | `bird_wifi_band_type=5GWIFI_SUPPORTED` | 已确认 |
| Wi-Fi P2P | `MTK_WIFI_P2P_SUPPORT=yes` | 已确认 |
| P2P 接口 | `wifi.direct.interface=p2p0` | 已确认 |
| SoftAP 接口 | `wifi.tethering.interface=ap0` | 已确认 |
| AP 服务 | `hostapd`、`dnsmasq` 存在 | 已确认 |
| P2P daemon | `p2p_supplicant` init 服务 | 已确认 |
| WPA2/HT/VHT | hostapd 2.3 字符串与 nl80211 能力 | 已确认 |
| 实际 `ap0` 地址/信道 | 仅能运行时获得 | 待验证 |

相关位置：

- `firmware/system_extracted/build.prop:67-90,179-180,204-207,232`
- `firmware/system_extracted/data/misc/ProjectConfig.mk:700-715,760`
- `firmware/boot_unpacked/ramdisk_extracted/init.mt6735.rc:868-950`

Android 5.1 不支持现代 `LocalOnlyHotspot` API。首轮无线测试应使用原车系统热点，
由 DiPlay 只读取 `ap0`、SSID、密码、信道和地址，不先接管热点生命周期。

真车 `.00013` 运行时状态：

- `hostapd` 与 `dnsmasq` 正在运行；
- `ap0` 为 `UP, LOWER_UP`；
- IPv4 为 `192.168.43.1/24`；
- IPv6 为已正确带作用域的 link-local 地址；
- `wlan0` 为 DOWN，系统 Wi-Fi station 状态为 disabled；
- `hostapd.conf` 使用 `interface=ap0`、`driver=nl80211`、`hw_mode=g`、
  `channel=0`、`wpa=2`、`rsn_pairwise=CCMP`；
- 热点 SSID 已采集但不写入本文；抓取时至少已有客户端关联事件。

这证明当前热点可直接作为第一轮 Wi-Fi 接力测试网络。`channel=0` 表示自动选频，
仍需通过驱动或抓包确认实际工作频段，不能仅凭硬件支持断言当前热点运行在 5 GHz。

## 7. 与 DiPlay 历史实现的差异

### 7.1 原完整无线实现

提交 `00c3f7f^` 的实现使用：

```text
Android BluetoothAdapter
  -> 已配对 iPhone
  -> createRfcommSocketToServiceRecord(
       00000000-deca-fade-deca-deafdecacafe
     )
  -> iAP2 Bluetooth bootstrap
  -> 发送 Wi-Fi 配置
  -> AirPlay / Bonjour / type-130 iAP tunnel
```

该流程的协议层完整，但前提是 Android Bluetooth 栈拥有真实控制器，并且 iPhone
存在于 Android 的 bonded devices 中。GE13 原车配对记录属于 GOC 栈，不能直接满足
此前提。

本地参考：

`analysis/protocol-test-no-ndk/shared/src/main/java/com/shilapi/xcertplay/orchestration/CarPlayController.kt:780-921`

### 7.2 E01 无线准备分支

`feat/e01-wireless-prep` 包含：

- `e048a53 Add E01 wireless network foundations`
- `cbe1bdd Add E01 wireless iAP2 bootstrap`
- `bd5297d Add AirPlay iAP tunnel foundation`
- `b8b6f8d Register optional AirPlay iAP relay`

其中 `GocSppTransport` 假定 `/dev/socket/goc_spp` 存在，并向其写入 12 字节 MAC。
该类只在文档和单元测试中出现，没有接入 `CarPlayController`。结合本次 native
反汇编，它目前有两个硬阻塞：

1. 此固件不会创建 `goc_spp`；
2. GOC 固定 SPP UUID 为 `0x1101`，无法指定 iAP2 UUID。

因此不能直接合并该分支并宣称支持 GE13 无线 CarPlay。

## 8. 路线选择

### 8.1 硬约束

后续实现不得修改车机系统，包括：

- 不替换或补丁 `/system/bin/gocsdk`；
- 不停止 `gocsdk` 或启动 `mtkbt`；
- 不改名 `/dev/goc_stpbt`、`/dev/stpbt` 等设备节点；
- 不修改 init、SELinux、系统 APK、framework 或 system/vendor 分区；
- 不破坏原车 HFP/A2DP/PBAP 和现有手机配对。

这排除了“临时将控制器交回 AOSP/MTK”和“修改 GOC native”两条路线。

### 8.2 应用内直接复用当前 GOC：受硬约束阻塞

DiPlay 可以自行实现 RFCOMM 之上的 iAP2 Link、CSM、Identification、MFi、Wi-Fi
交接和 AirPlay，但不能仅靠应用代码补出底层蓝牙能力：

- GOC AIDL 的 SPP 实现为空；
- ECarX 适配层不向应用返回 SPP；
- 真车没有 `goc_spp` socket；
- 现有 GOC SPP 固定使用 `0x1101`，不能指定 iAP2 的 128 位 UUID；
- HCI 控制器已经被 `gocsdk` 独占，普通应用无法并行运行另一套 RFCOMM。

因此，在“不修改系统、只使用车机内置蓝牙”的组合约束下，当前固件无法实现
无线 CarPlay。

### 8.3 内置 GOC 的启用条件

静态控制流表明，普通 SPP 可通过修改 `.00013` 的单个 Thumb 指令启用，但这属于
替换 native 二进制，尚未经真车验证，并且只打开标准 SPP：

| 节点/字段 | 修改前 | 修改后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| `gocsdk` 文件偏移/VMA `0xBDB54` | `00 20` (`movs r0,#0`) | `01 20` (`movs r0,#1`) | 打开 SPP feature accessor | SPP task 注册、`goc_spp` 创建和工作线程同时启用 |
| SPP UUID | `0x1101` | 不能用单个常量替换为 128 位 UUID | iAP2 UUID 不是 Bluetooth Base UUID 的 16 位别名 | 必须改造 SDP/RFCOMM 调用与参数存储 |
| Java `CommandSppImp` | 全部空实现 | 实现或绕过 | Binder 当前不可用 | 若直接使用 `goc_spp`，可不改 Java 系统 APK |

只在内存中模拟第一行修改后，预期文件 SHA-256 为
`b3a41a34af1d127d10753c778899f0396b4d6c704ffb26a3f3042a049e66d9f7`；
本轮没有生成或部署该二进制。

要让内置 GOC 承载无线 CarPlay，最小完整工作不是“打开 SPP”一个动作，而是：

1. 将 `0xBDB54` 对应的编译选项设为 true；
2. 在 SPP connect 路径改用已有的 128 位 SDP/RFCOMM primitive；
3. 传入 `00000000-deca-fade-deca-deafdecacafe`；
4. 复用或新增 `goc_spp` 字节流出口；
5. 重启 `gocsdk` 后验证 HFP/A2DP/PBAP 无回归。

不得按设备名称、Bluetooth Class of Device 或“当前默认手机”自动判断 iPhone。
名称可由用户修改，Class of Device 也只能粗分手机类型。正确的候选选择与探测流程是：

```text
用户在 DiPlay 中显式选择一个 GOC 已配对设备
  -> 保存用户授权的 BD_ADDR
  -> 当前 HFP 地址必须与该 BD_ADDR 一致
  -> 仅对该地址发送一次 DECA...CAFE SDP 查询
      -> 找到 RFCOMM channel：建立 iAP2 连接
      -> 未找到/超时：标记不支持并停止
```

目标 UUID 的正向 SDP 响应才是“该设备当前提供无线 iAP2 服务”的能力证据。Apple
名称、厂商 EIR 和设备类别最多只能作为 UI 提示，不能触发连接。不得遍历配对库，
不得在开机时对默认设备探测，也不得在失败后自动改查其他设备。

二进制运行中临时改写 `0xBDB54` 也不能独立生效，因为命令注册和 socket/thread
初始化均已在进程启动阶段跳过；还必须重新执行初始化路径或重启 `gocsdk`。这与
当前“不改 binary、不停止 gocsdk”的边界冲突。

若后续放宽边界，执行前必须：

- 以原始 SHA-256 锁定 `.00013`，禁止对 `.00157` 套用相同偏移；
- 先在本地副本验证只发生 `0xBDB54: 00 -> 01` 一个字节变化；
- 准备原始 `gocsdk` 和离线恢复介质；
- 禁止先改 `0x1101`，因为 128 位 UUID 不是等长替换；
- 先用支持标准 SPP 的独立测试端验证 socket 和数据面，不直接用 iPhone 判定开关。

普通 SPP 阶段的验收标准：

- `/dev/socket/goc_spp` 出现且权限为 `0666`；
- `SP/SH/SG/SY` 命令有确定响应；
- 12 字节 MAC 握手后能双向传输；
- HFP/A2DP/PBAP、自动重连和配对库无回归；
- iAP2 UUID 尚未接通必须记录为未完成，不能宣称无线 CarPlay 可用。

回滚要求：恢复原 SHA-256 的 `gocsdk`，重启车机，确认 `goc_spp` 消失，且原车
HFP/A2DP/PBAP、自动重连和配对库均恢复基线。

### 8.4 外置独立蓝牙传输（无系统修改的回退路线）

在不改变车机系统的前提下，可将蓝牙 bootstrap 移出车机内置栈：

```text
iPhone
  <-> 外置蓝牙控制器 / companion（iAP2 RFCOMM UUID）
  <-> USB 或局域网原始字节流
  <-> DiPlay Iap2Session.openWireless()
  -> 使用原车 ap0 热点完成 Wi-Fi 接力
  -> AirPlay / type-130 iAP tunnel
```

外置端只负责 Bluetooth BR/EDR、SDP、RFCOMM 和安全配对；iAP2、MFi 与无线
CarPlay 控制继续由 DiPlay 完成。实现时应采用成熟蓝牙协议栈，不自行实现
HCI/L2CAP/SDP/RFCOMM 全栈。

候选载体：

1. 独立 Linux companion + 支持 BR/EDR 的 USB 蓝牙适配器，适合先做 PoC；
2. 可由 Android USB Host 独占的外置蓝牙模块，并在应用侧集成成熟协议栈；
3. GOC 厂商提供无需系统替换的自定义 128 位 RFCOMM API。

优先级为 `1 > 2 > 3`。第三项在当前固件中没有发现现成入口。

## 9. 只读真机探针与结果

ADB 当前没有连接设备，但 SSH 可免密以 root 登录。车机 shell 缺少 `printf`、
`uname`、`sed` 和 `tail`，后续脚本仅使用已验证可用的 `echo`、`getprop`、`ps`、
`ls`、`cat`、`grep`、`dumpsys` 和 `ip`。

```sh
ssh root@192.168.43.1 'getprop ro.build.display.id'
ssh root@192.168.43.1 'getprop init.svc.gocsdk; getprop init.svc.mtkbt'
ssh root@192.168.43.1 'ps | grep -i -E "gocsdk|mtkbt|bluetooth"'
ssh root@192.168.43.1 'ls -l /dev/goc_stpbt /dev/stpbt /dev/goc_serial /dev/socket/goc_spp 2>&1'
ssh root@192.168.43.1 'cat /proc/net/unix | grep -E "goc_(spp|serial|control|data)"'
ssh root@192.168.43.1 'dumpsys bluetooth_manager'
ssh root@192.168.43.1 'ip -o addr show; ip route show'
ssh root@192.168.43.1 'dumpsys wifi | grep -i -E "SoftAp|SSID|BSSID|frequency|channel|ap0|tether"'
```

真车采集结论：

| 字段 | `.00013` 实测 | 判定 |
| --- | --- | --- |
| GOC 服务 | running，3 个相关进程/线程条目 | 正常 |
| MTK 服务 | stopped | 被 GOC 排除 |
| HCI 节点 | 仅 `/dev/goc_stpbt` | GOC 独占 |
| HCI 持有者 | `/proc/306/fd/13` | `gocsdk` |
| GOC API | `/dev/goc_serial -> /dev/pts/0` | 正常 |
| GOC LocalSocket | 全部不存在 | `GocSppTransport` 当前不可用 |
| GOC 配对库 | 共 2 台设备，其中 1 台自报名称含 iPhone | 地址和名称已脱敏 |
| Android BT | OFF、空 MAC、service disconnected | 当前不可用 |
| 热点 | `ap0`、`192.168.43.1/24`、WPA2/CCMP | 可用于后续接力 |
| 实际热点信道 | 配置为 auto (`0`) | 待补充 |
| GOC 匹配日志 | 当前 logcat 缓冲区无匹配记录 | 非失败证据 |

### 9.1 当前活动设备关联

配对库中 `lastaddr` 指向一条自报名称含 iPhone 的记录。为区分“最后使用过”与
“当前在线”，随后通过 `/dev/goc_serial` 发送四条只查询、不改变状态的 GOC 命令：

| 查询 | 响应 | 解释 |
| --- | --- | --- |
| `AT#QA` | `JH<12位MAC>` | 当前设备 MAC 为 `C0:2C:5C:33:2F:xx` |
| `AT#QB` | `SA<设备名>` | 当前设备名与配对库中的 iPhone 相同 |
| `AT#CY` | `MG3` | HFP 状态 3，映射为 `STATE_CONNECTED (140)` |
| `AT#MV` | `MU2` | A2DP 状态 2，映射为 `STATE_CONNECTED (140)` |

状态码依据：

- `firmware/system_extracted/config.ini:143` 明确记录 HFP 状态 `3=已连接`；
- `analysis/gocbtapi/sources/com/goodocom/gocsdkserver/CommandHfpImp.java:136-153`
  将 HFP 状态 3 映射为 140；
- `analysis/gocbtapi/sources/com/goodocom/gocsdkserver/CommandA2dpImp.java:32-45`
  将 A2DP 状态 2 映射为 140；
- `analysis/gocbtapi/sources/com/goodocom/gocsdkserver/GocsdkService.java:303-332`
  负责解析 `JH`、`SA` 和 `MU`。

因此可确认 GOC 正通过同一地址建立 HFP 与 A2DP，且该地址的自报名称含 iPhone。
这不能独立证明设备类型、Apple 身份或无线 CarPlay 能力；产品逻辑必须依赖用户
显式选择及目标 UUID 的 SDP 正向响应。完整 MAC 和设备名仅保留在现场采集输出中，
本文不记录完整个人设备标识。

禁止把热点密码、MFi 私钥、证书原文或 iAP2 payload 写入诊断日志。

## 10. 无系统修改 PoC 人工单

本方案不改变车机系统蓝牙状态，使用外置独立蓝牙传输验证 iAP2 bootstrap。

### 10.1 变更矩阵

| 节点/字段 | 变更前 | 变更后 | 原因 | 影响 |
| --- | --- | --- | --- | --- |
| 原车 `gocsdk` | running | 保持 running | 保留原车蓝牙 | 无影响 |
| `/dev/goc_stpbt` | GOC 独占 | 不变 | 禁止系统修改 | 无影响 |
| Android `mtkbt` | stopped | 保持 stopped | 避免控制器争用 | 无影响 |
| 外置 BT | 无 | 独立 BR/EDR 控制器 | 承载 iAP2 RFCOMM | 新增外设 |
| 外置 SDP UUID | 无 | `DECA...CAFE` | 匹配 iPhone iAP2 | 仅新链路 |
| DiPlay 输入 | USB iAP2 | USB/TCP 字节流适配器 | 复用 iAP2 协议层 | 应用内修改 |
| 原车热点 | 已运行 `ap0` | 保持原配置 | 承载 AirPlay | 不接管热点 |

### 10.2 操作前检查

- 保存第 9 节全部输出；
- 验证原车 HFP、A2DP、媒体按键基线正常；
- 确认外置适配器支持 Bluetooth Classic BR/EDR；
- 确认所用协议栈支持自定义 128 位 SDP/RFCOMM UUID；
- 外置链路使用独立 MAC，不冒充 GOC MAC；
- 本阶段不改变 GOC 配对，不向源码或日志写入热点密码。

### 10.3 实施步骤

1. 在 companion 上启动成熟蓝牙栈；
2. 使用独立蓝牙 MAC 与 iPhone 配对；
3. 查询并连接 `00000000-deca-fade-deca-deafdecacafe`；
4. 将 RFCOMM 原始字节通过 USB bulk、USB serial 或受限 TCP 端口转发给 DiPlay；
5. DiPlay 将该流适配为 `BlockingDuplexByteStream`；
6. 调用 `Iap2Session.openWireless()`；
7. 首轮只验证 iAP2 Link/CSM READY，并在 `0xAA00` 停止；
8. 通过后再发送现有 `ap0` 热点参数，启动 Bonjour 和 AirPlay。

### 10.4 停止条件

出现任一情况立即停止：

- 任何步骤要求停止 `gocsdk`、启动 `mtkbt` 或改动系统文件；
- 外置协议栈不能指定目标 UUID；
- iPhone 无法与外置控制器独立配对；
- 原车音频、CAN 相关服务或系统稳定性受影响；
- RFCOMM 建连后收到的不是有效 iAP2 link 数据。

### 10.5 回滚

1. 关闭 DiPlay 的外置传输会话；
2. 停止 companion 上的 RFCOMM 服务；
3. 在 iPhone 删除外置设备的测试配对；
4. 拔除外置蓝牙适配器；
5. 验证原车 iPhone 的 HFP/A2DP 连接仍为 `MG3/MU2`。

整个回滚不重启车机，也不修改或恢复任何系统文件。

## 11. 分阶段验收

### P0：只读归属确认

- [x] 真车固件版本已确认，并识别出与离线包不一致；
- [x] 真车 `gocsdk` SHA-256 已记录；
- [x] `.00013` 已拉取组件的大小、SHA-256 和跨版本差异已记录；
- [x] `.00013` SPP feature accessor、调用点和原始指令字节已确认；
- [x] `.00013` SPP 初始化与连接路径的 `0x1101` 偏移已确认；
- [x] `.00013` Java/Binder SPP 实现为空已确认；
- [x] iAP2 UUID 的 ASCII 和常见二进制字节序均未命中；
- [x] `gocsdk` PID 稳定；
- [x] 确认仅 `/dev/goc_stpbt` 存在；
- [x] 确认 `mtkbt=stopped`；
- [x] 确认 `goc_spp` 和其他 GOC LocalSocket 均不存在；
- [x] 确认 Android Bluetooth 当前为 OFF 且底层 service 未连接；
- [x] 已脱敏记录一条自报名称含 iPhone 的 GOC 配对记录；
- [x] 通过 `QA/QB/CY/MV` 确认同一地址当前 HFP 与 A2DP 均已连接；
- [x] 明确设备名称和 Class of Device 不作为 iPhone/CarPlay 能力判据；
- [x] `ap0` 地址和热点安全配置已记录；
- [ ] 记录 GOC 本地蓝牙 MAC；
- [ ] 记录热点实际工作信道/频段。
- [ ] 确认模块类型，以及 TCP 4349 listener 是否实际启动。

### P1：Bluetooth iAP2 最小 PoC

- [ ] GOC 服务、HCI 节点和当前原车配对全程保持不变；
- [ ] 仅允许用户显式选择的单一 BD_ADDR 进入能力探测；
- [ ] 当前 HFP 地址与用户选择地址不一致时不发送 SDP；
- [ ] iPhone 可与外置蓝牙控制器独立配对；
- [ ] 外置栈可查询或连接目标 `DECA...CAFE` UUID；
- [ ] SDP 未找到或超时时停止，不自动遍历其他配对设备；
- [ ] RFCOMM 在 15 秒内连接成功；
- [ ] iAP2 Link/CSM 到达 READY；
- [ ] 能观察到 `0xAA00`，但不继续发送凭据；
- [ ] 关闭连接后 companion、DiPlay 线程和 socket 均释放；
- [ ] 原车 HFP/A2DP/PBAP 始终保持正常。

### P2：Wi-Fi 接力

- [ ] 原车热点 `ap0` 可稳定启用；
- [ ] SSID、WPA2 密码、信道和地址与 `0x5703` 一致；
- [ ] iPhone 自动加入热点；
- [ ] `_airplay._tcp` 可见；
- [ ] `_carplay-ctrl._tcp` 可发现；
- [ ] AirPlay 7000 端口仅绑定目标接口；
- [ ] Wi-Fi 接力后 Bluetooth bootstrap 按协议关闭。

### P3：完整无线 CarPlay

- [ ] AirPlay pair-setup/pair-verify 成功；
- [ ] type-130 iAP tunnel 建立；
- [ ] 屏幕、主音频、Siri 音频、麦克风均工作；
- [ ] 方向盘按键与原车音频焦点行为正确；
- [ ] 熄屏、切后台、断 Wi-Fi、断蓝牙和重连均可恢复；
- [ ] 连续运行期间没有 `gocsdk`/`mtkbt` 重启、FD 泄漏或内存持续增长；
- [ ] 退出 DiPlay 或重启车机后原车蓝牙完整恢复。

## 12. 当前判断

若目标是复用内置 GOC，技术路线按优先级排序：

1. **GOC 源码重编或受控 native 补丁**：唯一能复用内置控制器的路线；需同时打开
   SPP feature 并接通 128 位 RFCOMM，不是只改 `0xBDB54`。
2. **外置 Linux companion + BR/EDR 蓝牙适配器**：当前硬约束下最短、可回滚的
   验证路径。
3. **Android USB Host 直控外置蓝牙适配器**：最终可集成，但需要成熟用户态蓝牙栈。
4. **等待 GOC 厂商开放自定义 128 位 RFCOMM 接口**：无需我方修改系统，但不可控。

在当前“不修改系统、不停止 `gocsdk`”边界内，第 1 项不能执行，因此实际可执行的
最短路径仍是第 2 项。

当前边界明确排除：

- 停止 `gocsdk` 并启动 `mtkbt`；
- 改名 `/dev/goc_stpbt`；
- 修改 init、SELinux、系统 APK 或系统分区；
- 补丁 `gocsdk`；
- 在当前 GOC HCI 设备上并行自建蓝牙协议栈。

当前不能进入无线 CarPlay 整合开发，因为尚缺以下真机证据：

- 模块类型是否为 `0x800A`，以及 TCP 4349 listener 是否实际启动；
- 补丁版 GOC 能否完成 128 位 SDP 查询并建立 iAP2 RFCOMM；
- 外置蓝牙载体和成熟协议栈的选择；
- iPhone 是否允许该外置配对连接目标 iAP2 UUID；
- 热点自动选频后的实际信道；
- RFCOMM 上的首个有效 iAP2 link 交换。

在这些证据补齐前，`feat/e01-wireless-prep` 应保持独立，不合并到当前有线稳定分支。

## 13. 本轮复盘

- 仅搜索字符串会误判 `goc_spp` 已启用；必须同时检查创建路径的控制流。
- 离线包与真车版本不同；任何 ELF 偏移、补丁和 SHA-256 都必须按真车二进制重新建立。
- SDK 中的 `PROFILE_IAP`、SPP/GATT AIDL 只证明接口曾被设计，不证明当前产品实现。
- “底层存在 128 位 SDP handler”只证明协议栈具备原语，不代表产品已经暴露调用入口。
- `.00013` 和 `.00157` 的 SPP feature accessor 都是常量函数，`config.ini` 无法打开。
- 打开普通 SPP 后仍是 UUID `0x1101`，不能把“socket 出现”作为 iAP2 成功标准。
- 单元测试只能验证 `GocSppTransport` 自身行为，不能验证固件是否创建 socket 或选择
  正确的远端 UUID。
- GE13 上最关键的第一性问题是“谁拥有 HCI 控制器”，不是先补齐无线 UI 或 Wi-Fi
  编排。
- 后续每轮真机操作都应先保存服务状态、设备节点、MAC、SDP 与日志基线，再改变
  单一变量。
