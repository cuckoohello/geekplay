# 诊断、维护与更新

车主可从失败页或「设置 → 系统 → 车机信息」查看本机条件、当前连接及最近失败，再决定是否导出日志、提交报告或执行维护。日常使用统计、手动问题报告和应用更新有各自的触发条件。

| 编号 | 前提与操作 | 可观察结果与验收入口 |
| --- | --- | --- |
| OPS-01 | 用户导出留存的连接日志 | 导出文件标明协议、连接方式和会话边界，屏蔽地址、设备名、凭据等敏感内容。日志轮转导致开头缺失时给出标记。用户可保存、分享或通过同网下载获取文件。[导出及脱敏测试](../app/src/test/java/com/geekplay/SessionLogExportTest.kt) · [同网下载测试](../app/src/test/java/com/geekplay/HeadUnitDiagnosticDownloadTest.kt) |
| OPS-02 | 构建已配置报告服务，用户填写问题描述，可选填邮箱，确认提交 | 用户可先查看附件。只附最近一段能可靠识别的会话，最多 64 KiB。无法识别时仍可提交描述。成功显示报告编号，失败保留表单供手动重试。[问题报告说明](../docs/diagnostic-reports.md) · [会话截取测试](../app/src/test/java/com/geekplay/DiagnosticReportLogTest.kt) |
| OPS-03 | 构建配置了统计服务且用户开启使用统计，连接成功、失败或被用户取消 | 按协议和有线／无线方式记录一次尝试及其结果，单纯切换页签不计入。用随机安装标识与 UTC+8 的使用日期汇总，离线最多保留最近七个活跃日。用户关闭后清除待上传记录，未配置服务的构建不采集和发送。[统计字段及隐私约定](../docs/usage-statistics.md) · [结果归属测试](../app/src/test/java/com/geekplay/usage/UsageAttemptTrackerTest.kt) |
| OPS-04 | 目标车型有可用的控制器维护能力，用户从符合条件的失败页发起修复，或在设置中选择替换／恢复 | 修复先停止投屏并确认空闲。若无法停止，应停在可见的失败阶段。设置页直接替换可在无手机时执行。恢复原厂要求可用且已验证的备份。维护操作串行执行，失败显示停下的步骤，自动连接不能抢占资源。[修复流程测试](../app/src/test/java/com/geekplay/ProtocolControllerRepairControllerTest.kt) · [维护条件测试](../app/src/test/java/com/geekplay/ProjectionControllerMaintenanceCoordinatorTest.kt) |
| OPS-05 | 应用回到空闲首页、有网络且自动检查已开启，或用户明确检查更新 | 自动检查默认开启，每个本地日最多一次。0.9.15 默认依次检查 Cloudflare R2、Gitee、GitHub，在前一来源获取清单失败时继续。清单的 `versionCode` 高于已安装版本时提示更新。用户可关闭自动检查并保留手动检查入口。[来源顺序与失败测试](../app/src/test/java/com/geekplay/update/AppUpdateManagerTest.kt) · [每日检查测试](../app/src/test/java/com/geekplay/update/AppUpdateControllerTest.kt) |
| OPS-06 | 用户选择下载并安装新版 | 清单要求的系统版本高于当前 Android 时禁止下载。下载后核对大小、SHA-256、包名、版本及签名，校验失败时清理临时文件。安装前复核文件，有投屏或连接待处理时阻止安装。由 Android 展示最终安装确认。[下载验证测试](../app/src/test/java/com/geekplay/update/AppUpdateManagerTest.kt) · [安装时机测试](../app/src/test/java/com/geekplay/update/AppUpdateControllerTest.kt) |

发布版本的标签、显示版本、内部版本号、中英发布说明和清单应相互对应。GitHub、Cloudflare R2、Gitee 分发同一签名 APK 和版本清单。验收时比较各渠道下载文件与清单的 SHA-256，并确认安装包签名可覆盖上一版本。0.x 版本按现有约定在 GitHub 标记为预发布。[发布流程](../docs/releasing.md) · [发布验证器](../tools/release/verify_release.py)
