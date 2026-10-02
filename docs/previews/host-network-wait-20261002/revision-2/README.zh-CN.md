# Host 原生场景预览 · 第 2 版

2026-10-02。**设计预览，尚未修改生产连接逻辑。**

本版调整信息与操作的位置：

| 点位 | 上一版 | 本版 | 原因 / 影响 |
| --- | --- | --- | --- |
| 推荐处理 | 与返回等操作一起放在右栏 | 移到中栏阶段进度下方，沿用“吉利车机一键修复”的位置与样式 | 问题和下一步处于同一区域，主操作更容易识别 |
| 立即重试 | 右栏按钮 | 与推荐处理同在中栏；有设置入口时是次按钮，没有时是主按钮 | 所有处理动作集中，右栏无重复入口 |
| 左栏底部 | 有线 / 无线 CarPlay 是否开启 | 删除两行，只保留居中品牌 | 开关状态不能解释当前问题；本次实际连接方式右栏已有 |
| 右栏 | 本次连接概况和多种操作 | 本次连接方式、恢复说明、返回及等待态取消 | 保留全屏出口及取消语义 |

三栏比例、标题、说明、阶段样式继续沿用现有 Android View。
主按钮复用原生 `gocFirmwareButton` 的 360dp × 56dp 位置和样式；双按钮时使用同一位置的居中横排，
重试按钮宽 200dp，间隔 16dp。左栏 `GEELY` 来自当前 GKUI 品牌规则。

![本轮调整前后对照](overview-5-revision.png)

## 各场景

共 16 种提案场景，加 1 张当前生产布局对照；所有原图均为 **1920×720**。
点击下表可查看原图。右栏的“返回”指返回 GeekPlay，“取消”是低强调的取消连接。

| 场景 / 原图 | 中栏处理操作 | 右栏通用操作 |
| --- | --- | --- |
| [00 当前生产布局对照](images/00-current-layout.png) | 无 | 返回、设置（仅作为原版对照） |
| [01 正常准备网络](images/01-network-preparing.png) | 无 | 返回 |
| [02 请开启车机 Wi-Fi](images/02-wifi-required.png) | 主：打开 Wi-Fi 设置；次：立即重试 | 返回、取消 |
| [03 请检查车机热点](images/03-hotspot-required.png) | 主：打开热点设置；次：立即重试 | 返回、取消 |
| [04 Wi-Fi 设置无法打开](images/04-wifi-no-shortcut.png) | 立即重试；说明通过车机设置或快捷开关操作 | 返回、取消 |
| [05 热点设置无法打开](images/05-hotspot-no-shortcut.png) | 立即重试；说明手动开启热点 | 返回、取消 |
| [06 只能打开车机设置主页](images/06-oem-settings-home.png) | 主：打开车机设置；次：立即重试 | 返回、取消 |
| [07 返回后网络就绪](images/07-return-and-reconnect.png) | 无，重新从发现设备开始 | 返回 |
| [08 暂时连接故障](images/08-transient-failure.png) | 立即重试 | 返回 |
| [09 旧连接尚未结束](images/09-cleanup-pending.png) | 无，等待清理完成 | 返回、取消 |
| [10 缺少连接权限](images/10-permission-required.png) | 允许权限 | 返回、取消 |
| [11 权限已永久拒绝](images/11-permission-settings.png) | 打开应用权限 | 返回、取消 |
| [12 固定热点配置缺失](images/12-config-incomplete.png) | 无线设置 | 返回、取消 |
| [13 已确认模式不支持](images/13-mode-unsupported.png) | 无线设置 | 返回、取消 |
| [14 有线连接等待 iPhone](images/14-wired-waiting.png) | 无 | 返回 |
| [15 安全认证](images/15-authenticating.png) | 无 | 返回 |
| [16 等待第一帧](images/16-starting-video.png) | 无 | 返回 |

![网络准备与等待](overview-1-network.png)

![手动操作与返回恢复](overview-2-recovery.png)

![权限与配置](overview-3-prerequisites.png)

![连接阶段与暂时故障](overview-4-progress.png)

设置返回但条件未变化时，继续显示对应等待页；清理未完成时先显示 09，再开始新一轮连接。
视频开始后，连接面板隐藏，显示 iPhone 实际输出。本轮没有真实视频源，未绘制替代的 CarPlay 页面。
权限示例采用 Android 9 所需的位置权限，其他平台应按真实要求显示文案。

## 复现与验收

代码基准：分支 `feat/e01-wireless-on-7b3667c`，HEAD `f021b4c6357b1f10d55e6ac5ffc4e311d96d6b0d`；
使用包括已有未提交改动的本地工作区。没有切换分支或同步远端。
渲染环境：Robolectric 4.17 Native Graphics、Android API 28、中文、mdpi。
静态渲染不等同于真车截图，OEM 字体与实际密度仍需实机核对。

从仓库根目录运行：

```sh
./gradlew -I docs/previews/host-network-wait-20261002/render.gradle \
  :common:testDebugUnitTest \
  --tests com.shilapi.xcertplay.HostScenarioRenderTest \
  --no-configuration-cache --console=plain

python3 docs/previews/host-network-wait-20261002/assemble.py
```

渲染入口不运行 Host 的 `onCreate()`、Bootstrap 或 Controller，也不读取 MFi 私密资产。
源码只由显式的 init script 加载；原生 View 在内存中改排版，图片写入本目录。
上一版的图片保留在父目录中。Python 步骤使用 Pillow 和 macOS 系统字体生成截图外的总览标签。

原生渲染任务通过，17 张原图的全部 230 个可见文本块无截断、越界或重叠。
已通过原图及完整总览检查所有场景，并验证：推荐操作和重试位于中栏；右栏只有返回和取消；
左栏只有品牌；没有重复按钮；连接中与清理等待无重试；所有等待页无失败红色和自动重试误导。
检查记录见 [文本坐标](geometry.json) 与 [来源及图片 SHA-256](source-manifest.json)。
按钮跳转、自动恢复、取消和后台生命周期仍需未来实现后验证。

回滚：本轮只有设计及渲染资产变化；保留的 [第 1 版原图](../README.zh-CN.md) 可用于前后核对。
生产代码及原有工作区改动保持不变。

[整体设计与变更矩阵](../../../HOST-NETWORK-WAIT-DESIGN-20261002.zh-CN.md)

复盘：推荐处理要与问题说明在同一区域；配置开关状态不应占用连接页的常驻信息位。
