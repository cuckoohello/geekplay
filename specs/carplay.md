# CarPlay

有线连接通过 USBMUX 上的 iAP2 控制通道，以及 NCM/TUN 上的 AirPlay 网络传输建立会话。无线连接从选定的 iPhone 开始，通过蓝牙引导手机加入车机网络，再建立 AirPlay。两条路径都要区分协议已激活、屏幕流已建立和已经渲染首帧。[有线与无线编排](../protocol-carplay/src/main/java/com/geekplay/orchestration/CarPlayController.kt) · [会话与首帧恢复](../protocol-carplay/src/main/java/com/geekplay/protocol/carplay/CarPlaySession.kt)

| 编号 | 前提与操作 | 可观察结果与验收入口 |
| --- | --- | --- |
| CP-01 | 首页已选择 CarPlay，GeekPlay 在前台且空闲，有线方式已启用，此时插入匹配的 iPhone | 应用启动有线连接并显示授权或连接阶段。正在使用的会话保有资源。此次 USB 接入不会覆盖用户保存的无线方式。[前台接入处理](../app/src/main/java/com/geekplay/ProjectionHostActivity.kt) · [有线启动状态测试](../app/src/test/java/com/geekplay/CarPlayConnectionStartStateTest.kt) |
| CP-02 | 有线连接持续传输，读取超时恰逢数据到达，或手机发生重传 | 上层收到的字节应与发送内容按序一致，每段有效数据只交付一次。出现缺口时等待补齐，空闲超时后仍可继续传输。大包和部分写入也须完整交付。[USB 超时测试](../protocol-carplay/src/test/java/com/geekplay/transport/Iap2UsbSessionReadTest.kt) · [序号与关闭边界](../protocol-carplay/src/test/java/com/geekplay/transport/UsbMuxTcpReceiveQueueTest.kt) · [大包写入测试](../protocol-carplay/src/test/java/com/geekplay/transport/IphoneUsbHostTest.kt) |
| CP-03 | 用户断开或重连，同时还有发往 USB 的数据 | 关闭时停止接收新的写入，在途写入结束后才释放相应接口。多次关闭只释放一次共享资源，一项清理失败时仍尝试回收其余资源。重新连接后，只有持有接口的会话可写入。[桥接关闭测试](../protocol-carplay/src/test/java/com/geekplay/network/Ipv6NcmBridgeTest.kt) · [在途写入测试](../protocol-carplay/src/test/java/com/geekplay/transport/NcmUsbBridgeCloseTest.kt) |
| CP-04 | 有线会话正常，USB 持续连接，车机用 360 影像临时覆盖 GeekPlay 后返回，显示方向与连接配置相同 | 释放离屏 Surface，返回时重新绑定可绘制的 Surface。验收要求同一会话恢复画面、声音和触摸，自动或手动重连均记为会话中断。现场通过情况按下方实车步骤确认。[页面停止处理](../app/src/main/java/com/geekplay/CarPlayProtocolCoordinator.kt) · [画面挂接与会话恢复测试](../protocol-carplay/src/test/java/com/geekplay/protocol/carplay/CarPlaySessionTest.kt) |
| CP-05 | 手机连接无线 CarPlay，车机在相同网络配置下快速重连 | 在默认 120 秒保留窗口内，只有请求相同、未过期且平台确认网络仍有效时才复用。组已消失、请求不匹配或窗口已过期时需重新准备。其他协议接管前须先释放保留的网络，释放失败应中止本次接管。[网络租约](../platform-android/src/main/java/com/geekplay/platform/android/network/RetainedHeadUnitNetworkOwner.kt) · [复用、过期和竞争测试](../platform-android/src/test/java/com/geekplay/platform/android/network/RetainedHeadUnitNetworkOwnerTest.kt) |
| CP-06 | 启动主视频流时已确认 H.265 解码器失败，或仅观察到没有首帧 | 已确认的解码失败允许用 H.264 重试一次，并保留分辨率与帧率。替代会话真正渲染首帧后才持久化编码选择。单独的首帧超时不足以判定 H.265 不可用。[首帧恢复测试](../protocol-carplay/src/test/java/com/geekplay/protocol/carplay/CarPlaySessionTest.kt) · [编码保存测试](../app/src/test/java/com/geekplay/HostSettingsControllerTest.kt) |
| CP-07 | 在不同车机上选择无线连接方式 | 只提供协议、车机系统和当前平台支持的组网方式。手动热点缺少必要配置时提示补全，成功后使用该网络继续连接。系统组网及授权的版本边界见 AND-02 至 AND-08。[Android 功能矩阵](android-compatibility.md#版本与功能边界) · [热点策略测试](../app/src/test/java/com/geekplay/HostNetworkPolicyTest.kt) |

## 实车验收

- **CP-04，360 覆盖。** 停车，用 USB 连接 iPhone，先确认画面可交互并播放音频。保持线缆和方向不变，记下进入、退出 360 的时间。返回后确认画面有新内容、音频可听、点按能改变手机侧界面。对照这段时间的会话日志，检查是否出现会话结束、恢复调度或新的连接启动。单独的 `Surface available` 只能证明有可绘制的表面。**0.9.15 在目标车机上的这项验收待实测。**
- **CP-05，无线重连。** 分别记录冷连接、断开后超过 30 秒但仍在 120 秒窗口内的重连、窗口外重连。对照网络接口、复用或新建的记录及首帧时间。再切至 CarLife，确认它能够取得网络。
- **转屏。** 在支持旋转的车机上改变横竖方向并确认新几何尺寸。允许为重新协商画布发生一次有界重连，观察新首帧、声音和触摸恢复。记录重连次数和转屏到首帧耗时。此场景的触发条件与 CP-04 不同。[显示协调测试](../app/src/test/java/com/geekplay/CarPlayDisplayControllerTest.kt)
