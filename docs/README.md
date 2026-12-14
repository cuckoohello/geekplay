# 工程与使用文档

开发者可在这里查找模块实现、设计决策和接入步骤，车主可查找操作指南与实测记录。确定产品目标、支持范围或验收条件时，从[产品规格](../specs/README.md)进入。

| 要解决的问题 | 阅读入口 |
| --- | --- |
| 用哪些工具构建？会话、平台和媒体资源由谁管理？ | [技术栈](tech-stack.md) · [投屏架构](architecture.md) · [领域术语](../CONTEXT.md) |
| 怎样登记车型固件、设置默认值并接入原车能力？ | [车型接入指南](head-unit-integration.md) · [构建使用的车型目录](../vehicle-profiles/head-unit-profiles.json) |
| CarLife 为何采用整组建连和双指触控？哪些手机与车机组合已有证据？ | [传输与触控决策（ADR-0001）](adr/0001-carlife-transport-and-touch-hardening.md) · [兼容记录](carlife-compatibility.md) |
| 怎样管理无线自动连接设备、导出问题报告或关闭统计？ | [无线自动连接](wireless-auto-connect.md) · [问题报告](diagnostic-reports.md) · [使用统计与隐私](usage-statistics.md) |
| 车主怎样更新？维护者怎样签名、发布和恢复？ | [应用内更新](software-updates.md) · [发布手册](releasing.md) · [发布工具](../tools/release/README.md) |
