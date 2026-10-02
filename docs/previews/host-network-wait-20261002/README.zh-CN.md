# Host 各场景原生渲染示例

此页保留第 1 版截图供对照。**最新方案见 [第 2 版](revision-2/README.zh-CN.md)**：
处理操作移至中栏，左栏移除有线 / 无线开关摘要。

2026-10-02。**设计预览，尚未实施连接逻辑。**

共 16 种提案场景，另有 1 张当前布局对照。每张原图为 **1920×720**。
图片来自当前 `CarPlayHostActivity.buildContentView()` 的 Android 原生 View 渲染；
预览入口只在内存中替换文案、阶段及右栏操作。
左栏、三栏比例、颜色、字号、间距沿用当前布局。左侧 `GEELY` 是现有 GKUI 品牌规则。
总览的编号和标题位于截图外，不属于应用界面。

[交互设计与整体优化矩阵](../../HOST-NETWORK-WAIT-DESIGN-20261002.zh-CN.md) ·
[源码及图片 SHA-256](source-manifest.json) · [逐文本布局数据](geometry.json)

## 总览

![网络准备与等待](overview-1-network.png)

![手动操作与返回恢复](overview-2-recovery.png)

![权限与配置](overview-3-prerequisites.png)

![连接阶段与暂时故障](overview-4-progress.png)

## 1920×720 原图与操作

表内“返回”均指 **返回 GeekPlay**；“取消”均是低强调的 **取消连接**。
这是预期交互说明，截图中的按钮未执行实际操作。

| 场景 / 点击查看原图 | 右栏操作，从上至下 | 状态说明 |
| --- | --- | --- |
| [00 当前布局对照](images/00-current-layout.png) | 返回、设置 | 当前代码的网络准备页，保留重复入口用于对照 |
| [01 正常准备网络](images/01-network-preparing.png) | 返回 | 正在准备网络，隐藏重试 |
| [02 请开启车机 Wi-Fi](images/02-wifi-required.png) | 打开 Wi-Fi 设置、立即重试、返回、取消 | 无法自动开启时停留等待；不显示失败红色 |
| [03 请检查车机热点](images/03-hotspot-required.png) | 打开热点设置、立即重试、返回、取消 | 固定热点尚不可用，不断言热点开关已关闭 |
| [04 Wi-Fi 设置无法打开](images/04-wifi-no-shortcut.png) | 立即重试、返回、取消 | 持续提示通过车机设置或快捷开关操作 |
| [05 热点设置无法打开](images/05-hotspot-no-shortcut.png) | 立即重试、返回、取消 | 同上，但只提示开启热点 |
| [06 只能打开车机设置主页](images/06-oem-settings-home.png) | 打开车机设置、立即重试、返回、取消 | 按实际可到达的页面命名 |
| [07 返回后网络就绪](images/07-return-and-reconnect.png) | 返回 | 重新从发现设备开始；执行期间隐藏重试 |
| [08 暂时连接故障](images/08-transient-failure.png) | 立即重试、返回 | 保留失败前阶段，提示将自动重试 |
| [09 旧连接尚未结束](images/09-cleanup-pending.png) | 返回、取消 | 保留最后阶段；清理完成前不提供可绕过清理的重试 |
| [10 缺少连接权限](images/10-permission-required.png) | 允许权限、返回、取消 | Android 9 位置权限文案示例；其他版本按实际权限调整 |
| [11 权限已永久拒绝](images/11-permission-settings.png) | 打开应用权限、返回、取消 | 引导至应用权限页 |
| [12 固定热点配置缺失](images/12-config-incomplete.png) | 无线设置、返回、取消 | 还未开始阶段进度，不伪装为自动重试 |
| [13 已确认模式不支持](images/13-mode-unsupported.png) | 无线设置、返回、取消 | 只有确认平台不支持后才能使用此文案 |
| [14 有线连接等待 iPhone](images/14-wired-waiting.png) | 返回 | 本次连接显示有线 CarPlay，不受无线网络等待阻断 |
| [15 安全认证](images/15-authenticating.png) | 返回 | 安全认证阶段进行中 |
| [16 等待第一帧](images/16-starting-video.png) | 返回 | 启动 CarPlay 阶段，等待视频接管 |

从系统设置返回但网络仍未就绪时，继续显示 02/03；已确认捷径失败则保持 04/05。
无需为“返回但未开启”另建一张相同页面。

从车机 Launcher、实体键或快捷开关开启网络后返回，网络就绪时同样进入 07。
如果上一轮仍在清理，先显示 09，再进入 07。

视频开始后，现有连接面板隐藏，显示 iPhone 输出的 CarPlay 画面。
本轮检查了面板隐藏行为；没有真实 iPhone 视频源，因此不虚构“连接成功”的 CarPlay 截图。

## 当前布局与提案差异

![当前布局与提案对照](overview-0-comparison.png)

| 点位 | 当前 | 预览后 | 原因 / 影响 |
| --- | --- | --- | --- |
| 三栏及左栏 | 原生布局 | 保持，左栏逐像素一致 | 保留已有界面结构 |
| 应用返回入口 | 返回 GeekPlay + 设置 | 仅返回 GeekPlay | 合并重复入口，保留全屏出口 |
| 状态标题和说明 | 现有少量状态 | 按网络、权限、配置、清理原因显示 | 明确下一步操作；只在预览视图中注入 |
| 主操作 | 失败时立即重试 | 按原因显示设置捷径、重试或授权 | 设置捷径仅在可用时出现 |
| 等待操作 | 当前没有对应状态 | 保留重试、返回；增加低强调取消 | 需要后续连接请求与生命周期实现支持 |

## 渲染复现与边界

- 分支：`feat/e01-wireless-on-7b3667c`。
- HEAD：`f021b4c6357b1f10d55e6ac5ffc4e311d96d6b0d`。
- 基础：本地工作区，包含任务前已存在的未提交改动；没有同步或切换分支。
- 渲染环境：Robolectric 4.17 Native Graphics，Android API 28，中文，mdpi。
- 原生布局依据：[CarPlayHostActivity.kt](../../../common/src/main/java/com/shilapi/xcertplay/CarPlayHostActivity.kt)，`buildContentView()`、`updateConnectionSteps()`、`updateDebugOverlays()`。
- 这是原生静态渲染，不是真车截图。OEM Android 5.1 的字体栅格化、系统控件外观和实际显示密度仍需实机核对。
- 渲染入口不调用 Host `onCreate()` / Bootstrap / Controller；移除视频及按钮监听器，不使用本地 MFi 资产。
- 独立源码仅在显式使用下方 init script 时进入截图任务，正常构建不包含它。

在仓库根目录运行：

现有渲染入口已更新为第 2 版；以下命令输出到 `revision-2/`，不会覆盖此页保留的初版原图。

```sh
./gradlew -I docs/previews/host-network-wait-20261002/render.gradle \
  :common:testDebugUnitTest \
  --tests com.shilapi.xcertplay.HostScenarioRenderTest \
  --no-configuration-cache --console=plain

python3 docs/previews/host-network-wait-20261002/assemble.py
```

Python 脚本使用 Pillow 与 macOS 系统字体，原生截图不依赖这一步。
第一步更新原图及文本坐标，第二步验证图片并生成总览及来源清单。
如果生产布局或设计文档发生变化，应重新渲染；不要把旧图当作新版本证据。

本轮已检查：

- [x] 17 张原图均为 1920×720，画面不是空图。
- [x] 全部 262 个可见文本块无越界、截断、省略或相互重叠。
- [x] 所有提案场景保留唯一的“返回 GeekPlay”，移除泛称“设置”。
- [x] 等待态不显示失败红色或“将自动重试”。
- [x] 取消操作使用低强调文字，布局内可见。
- [x] 设置返回重连从发现设备开始；正在连接时无立即重试。
- [x] 清理等待无立即重试，保留返回与取消。
- [x] 17 张图左栏逐像素一致。
- [x] 视频活跃时，现有原生连接面板隐藏。
- [x] 通过图像工具查看原图与完整总览，核对各状态标题、阶段及操作组合。

尚未验证：按钮跳转、权限请求、自动恢复、防重、清理、取消、后台生命周期及真车显示。
这些属于未来实施验收，见设计文档第 9 节。

回滚：删除本预览目录即可移除本轮新增内容。未修改生产源码、正常测试源码或 Gradle 构建配置。
任务前已有改动保持原样。

复盘：AGP 9 的额外 Kotlin 渲染源目录应显式加入 `sourceSets.test.kotlin`；
未附着窗口的 View 树需要按祖先可见性遍历，不能用 `isShown` 代替静态布局检查。
