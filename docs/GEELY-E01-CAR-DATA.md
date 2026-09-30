# GE13 iAP2 车辆状态

## 边界

本实现只采集当前传统 iAP2 Vehicle Status (`0xA100/0xA101/0xA102`) 实际上报的
GE13 数据，不为尚未实现的 CarPlay Ultra Vehicle State Protocol 预采集字段。

- 目标分支：`feat/e01-wireless-on-7b3667c`
- 精简前基线：`a043f9ed7f44dbdb4e14e8d2c4fa6e6c63f89ce8`
- 固件证据：`SW0GE130809H5180.00157`
- 无 TCC、Viking 或 Monad 配置依赖

## 数据流

```text
GE13 RpcService
  transaction 6: getMessage(1881, request)
    sub=3  [22]    charging state
    sub=7  [10..11] estimated range
    sub=25 [3..4]  battery SOC
             |
             v
E01VehicleStatusProvider
  10 s polling / 90 s freshness / cached snapshot
             |
             v
VehicleStatusProvider -> iAP2 A101
```

`E01RpcClient` 只暴露 `getMessage`。代码中没有 `sendMessage`、控制事务、MCU 写入或
系统配置写入。

## 字段矩阵

| GE13 输入 | 校验 | iAP2 输出 |
|---|---|---|
| `sub=7`, bytes `10..11` | `0..3000 km` | parameter `3`、`11` |
| `sub=25`, bytes `3..4` | `0..1000`, 除以 10 | parameter `24`, 千分之一百分比 |
| `sub=3`, byte `22` | `1=true`; `2/7=false`; 其他未知 | parameter `25` |

仅有效字段进入快照。无任何有效字段时不声明 VehicleStatus；读数超过 90 秒或时钟倒退
时不再上报。

## 精简变更矩阵

| 项目 | 精简前 | 精简后 | 影响 |
|---|---|---|---|
| CAN/RPC 轮询 | 30 个标准 subcode 和外围请求 | `3/7/25` | 降低 Binder 请求量 |
| 数据模型 | 10 组车辆、座舱、媒体数据 | 3 个 iAP2 字段 | 删除未消费状态 |
| Radio | 绑定并读取 `RadioService` | 不绑定 | 无额外服务依赖 |
| 生命周期 | 全局 Monitor + 多 lease | `CarPlayController` 独占 provider | 会话结束即释放 |
| 设置 UI | 独立“车辆”页面 | 无车辆页面 | 不展示未接入能力 |

## 人工验收

1. 启动车机后分别建立有线和无线 CarPlay。
2. 日志确认只出现 `E01 vehicle status range=... soc=... charging=...`。
3. iPhone 发出 `0xA100` 后确认立即收到 `0xA101`。
4. 核对 `0xA101` 仅出现参数 `3/11/24/25` 中当前有值的项。
5. 断开后确认收到或记录 `0xA102`，provider 随控制器关闭。
6. 打开设置，确认左侧只有连接、驾驶与控制、画面、声音、系统五类。

## 回滚

代码变更以独立 commit 提交。使用 `git revert <commit>` 可整体恢复精简前的数据采集和
车辆设置页；无需恢复任何车机配置或固件。
