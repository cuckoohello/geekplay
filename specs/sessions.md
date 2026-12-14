# 连接与会话

车主可以在首页选择已启用的协议、连接手机、查看进度、取消连接或断开。从发现手机、取得投屏资源到协议会话建立，界面应显示相应进度。用户看到首帧还要求车机完成解码和显示。

## 连接入口

| 协议 | 连接方式标识 | 用户动作与前提 |
| --- | --- | --- |
| CarPlay | `usb` | 接入已解锁的 iPhone，按需授予 USB 访问和有线网络所需的 VPN 授权 |
| CarPlay | `bluetooth-bootstrap` | 与车机蓝牙配对，选择 iPhone 并连接。蓝牙负责引导，后续投屏使用所选无线网络 |
| CarLife | `usb` | 用数据线接入支持 CarLife 的手机，按提示授权并进入 Android Open Accessory（AOA）连接流程 |
| CarLife | `wifi-direct` | 选择候选手机，使用蓝牙引导建立 Wi-Fi 直连 |
| CarLife | `hotspot` | 车机准备好热点并显示连接信息，手机加入该网络并从手机端发起 CarLife |

连接方式和网络选项由协议分别声明。例如，CarPlay 的热点属于同一个蓝牙引导方式，CarLife 的直连和热点则有各自的方式标识。[CarPlay 方式目录](../protocol-carplay/src/main/java/com/geekplay/protocol/carplay/CarPlayConnectionDiscovery.kt) · [CarLife 方式目录](../protocol-carlife/src/main/java/com/geekplay/protocol/carlife/CarLifeConnectionDiscovery.kt)

## 会话约束与验收

车机空闲时可以启动投屏。连接和回收期间，画面、声音和车辆输入由同一个会话占用。首页显示该协议实际到达的阶段。[会话所有者](../projection-application/src/main/java/com/geekplay/application/ProjectionApplication.kt) · [协议注册入口](../app/src/main/java/com/geekplay/HostProtocolCatalog.kt)

| 编号 | 前提与操作 | 可观察结果与验收入口 |
| --- | --- | --- |
| SES-01 | 空闲时切换首页协议，或在设置中禁用当前协议 | 切换选择只更新首页。关闭当前协议后可使用另一已启用协议，两者均关闭时仍可进入设置重新开启。[首页选择测试](../app/src/test/java/com/geekplay/HomeProtocolSelectionTest.kt) |
| SES-02 | 一个会话已取得租约，此时又有启动请求，或上一会话仍在异步关闭 | 第二个请求返回忙，创建的会话总数保持为一。释放完成后才可启动下一会话。前一次启动的关闭回调即使延迟到达，当前会话也继续投屏。[所有权测试](../app/src/test/java/com/geekplay/application/ProjectionApplicationTest.kt) |
| SES-03 | 手机缺少授权、网络尚未就绪，或连接中发生可识别的失败 | 首页区分进行阶段、失败原因和用户可执行的下一步。用户可以退出失败状态再切换协议。等待和失败分别保留其实际状态，投屏成功以会话建立为准。[连接状态测试](../app/src/test/java/com/geekplay/HostConnectionUiStateMapperTest.kt) · [失败恢复测试](../app/src/test/java/com/geekplay/ConnectionRetryRegressionTest.kt) |
| SES-04 | 会话仍在，用户返回车机桌面或重新打开 GeekPlay | 在资源所有权仍有效时，新页面挂接原会话，方控只投递给活动会话。用户明确断开后再返回首页，保持断开。[重新挂接与方控测试](../app/src/test/java/com/geekplay/application/ProjectionApplicationTest.kt) · [自动启动测试](../app/src/test/java/com/geekplay/WirelessProjectionAutoStartCoordinatorTest.kt) |
| SES-05 | 手机首次配对、手动成功投屏、随后重新靠近车机，或被用户「忘记」 | 成功的无线 CarPlay 或经蓝牙引导的 CarLife Wi-Fi 直连可以获得自动连接资格。多台手机均符合条件时等待选择。主动断开后，重复蓝牙事件和返回首页都保持断开。手动连接或手机蓝牙实际断开再连后，才可再次启动。「忘记」移除自动连接资格，保留当前投屏、系统蓝牙配对和 Wi-Fi 配置。[无线自动连接规则](../docs/wireless-auto-connect.md) · [自动启动测试](../app/src/test/java/com/geekplay/WirelessProjectionAutoStartCoordinatorTest.kt) |
| SES-06 | 用户选择连接方式，系统有尚未授予的权限 | 发现和启动分别申请当前动作所需的权限。拒绝某项必需权限时说明受影响的方式和下一步。USB 接入按有线方式申请授权。各 API 的权限组合由 Android 兼容规格维护。[版本与功能边界](android-compatibility.md#版本与功能边界) · [权限矩阵测试](../app/src/test/java/com/geekplay/HostWirelessPermissionsTest.kt) |

实车切换协议时，先从 CarPlay 断开，再启动 CarLife。核对 CarPlay 停止、网络释放、CarLife 获得资源的顺序。若释放失败，界面显示失败原因并中止本次接管。[网络释放测试](../platform-android/src/test/java/com/geekplay/platform/android/network/RetainedHeadUnitNetworkOwnerTest.kt)
