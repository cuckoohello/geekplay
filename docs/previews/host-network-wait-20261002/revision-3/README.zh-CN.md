# Host 生产场景渲染 · 第 3 版

2026-10-02。该目录使用当前生产 `CarPlayHostActivity` 布局及状态渲染方法生成，
不是手工重排的设计稿。

## 最终位置

- 左栏：只保留居中的 GEELY 品牌。
- 中栏：问题标题、说明、四阶段进度，以及设置、授权或吉利车机一键修复。
- 右栏：本次连接、恢复说明、**立即重试**、返回 GeekPlay和等待态取消。
- 有推荐处理时，立即重试仍在右栏并使用次按钮样式；没有捷径时在右栏升级为主按钮。

## 场景

中文和英文各 15 张，原图均为 1920×720：

1. 正常准备网络。
2. Wi-Fi 关闭，有设置入口。
3. 固定热点不可用，有设置入口。
4. Wi-Fi 设置入口已确认失败。
5. 热点设置入口已确认失败。
6. 缺少连接权限。
7. 权限已永久拒绝。
8. 无线配置缺失。
9. 当前网络模式不支持。
10. 上一轮资源仍在清理。
11. 暂时连接故障。
12. GOC 故障及吉利车机一键修复。
13. 有线等待 iPhone。
14. 安全认证。
15. 等待第一帧 CarPlay。

总览：

- [中文网络等待](zh-CN/overview-1-network.png)
- [中文权限与配置](zh-CN/overview-2-prerequisites.png)
- [中文恢复与连接阶段](zh-CN/overview-3-progress.png)
- [英文网络等待](en/overview-1-network.png)
- [英文权限与配置](en/overview-2-prerequisites.png)
- [英文恢复与连接阶段](en/overview-3-progress.png)

## 验证结果

- 30 张原图、404 个可见文本块通过几何检查。
- 无文本越界、截断、省略或相互重叠。
- 中文和英文的“立即重试 / Retry now”均只出现在右栏。
- 设置、权限和修复操作只出现在中栏。
- 所有场景保留返回 GeekPlay；清理等待不显示重试。
- 左栏没有有线/无线开关摘要。

复现命令：

```sh
./gradlew -I docs/previews/host-network-wait-20261002/render.gradle \
  :common:testDebugUnitTest \
  --tests com.shilapi.xcertplay.HostScenarioRenderTest \
  --no-configuration-cache --console=plain

python3 docs/previews/host-network-wait-20261002/assemble.py
```

具体文本坐标见 `zh-CN/geometry.json` 和 `en/geometry.json`；源码与图片 SHA-256
见 `source-manifest.json`。

该验证不启动 Host `onCreate()`、Controller、系统设置或真实网络，也不读取 MFi 私密资产。
因此它证明生产 View 的布局和静态状态输出，不代替车机上的设置跳转、自动恢复和 CarPlay
链路验证。
