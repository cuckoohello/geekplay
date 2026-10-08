# E01 CarPlay SurfaceView + 时间戳 pacing A/B 测试

## 1. 目标与边界

验证实验模式是否在几何 E01（Android 5.1）上改善 CarPlay 主画面的帧间隔稳定性。

- A：`流畅视频（实验性）= 关闭`，TextureView，解码后立即提交显示。
- B：`流畅视频（实验性）= 开启`，SurfaceView，按 iPhone 帧时间戳加自适应延迟显示。
- CarLife 不参与本测试。
- 使用同一个 APK，通过开关切换 A/B，避免构建差异。
- 不修改 `KEY_MAX_INPUT_SIZE`、编码格式或网络参数。

## 2. 固定条件

每轮开始前确认以下字段完全一致：

| 字段 | 路径 | 目标值 |
|---|---|---|
| APK | 本文第 3 节 | 同一 SHA-256 |
| 帧率 | 设置 → 画面 → 中控画面 → 帧率 | `60 fps` |
| 高效视频 | 设置 → 画面 → 中控画面 → 高效视频 | `关闭`（H.264） |
| 分辨率 | 设置 → 画面 → 中控画面 → 分辨率 | E01 原生分辨率 |
| 连接方式 | 首页 | 每组只测有线或只测无线 |
| iPhone | 系统设置 | 同一台手机、同一 iOS、关闭低电量模式 |
| E01 | 车辆状态 | 停车测试、空调和后台应用状态一致 |

对应 SharedPreferences：

- 文件：`/data/data/com.shihab.geekplay/shared_prefs/xcertplay_airplay.xml`
- A：`smooth_video=false`
- B：`smooth_video=true`
- 固定项：`display_fps=60`、`hevc_enabled=false`

优先通过 UI 修改，不直接写 SharedPreferences。切换实验模式会重连 CarPlay。

## 3. 安装与基线确认

```bash
export E01_SERIAL='<adb devices -l 中确认属于 E01 的 serial>'
export APK='mobile/build/outputs/apk/debug/geekplay-0.2.88-smooth-video-ab.apk'

adb -s "$E01_SERIAL" get-state
adb -s "$E01_SERIAL" install -r "$APK"
shasum -a 256 "$APK"
```

不得使用当前非 E01 的平板结果作为性能证据。

进入 CarPlay 后检查：

```bash
adb -s "$E01_SERIAL" logcat -d -v threadtime -s xcertplay-usb:I '*:S' |
  grep -E 'starting controller|SurfaceView video surface|video decoder first input|pacing '
```

- A 应记录 `smoothVideo=false`，且不出现 `pacing shown=`。
- B 应记录 `smoothVideo=true`、`SurfaceView video surface created`。
- Android 5.1 首帧应记录 `cached=true` 和真实 `capacity=`。

## 4. 轮次与操作

按 `A1 → B1 → A2 → B2` 顺序，轮次之间等待车机温度和 CPU 空闲状态恢复。

每轮执行完全相同的操作：

1. 连接 CarPlay，静置 120 秒。
2. Apple Music 同一列表连续上下滚动 60 秒。
3. 地图使用同一路线，连续拖动和缩放 60 秒。
4. 静止 10 秒后立刻滚动，重复 20 次。
5. 返回 GeekPlay 再进入 CarPlay，重复 10 次；记录黑屏恢复时间。
6. 连续播放并操作 30 分钟，观察音频、触控和解码恢复。

## 5. 每轮采集

创建本机目录：

```bash
mkdir -p artifacts/e01-smooth-video-ab
```

开始前清日志并持续抓取：

```bash
export RUN='A1'
adb -s "$E01_SERIAL" logcat -c
adb -s "$E01_SERIAL" logcat -v threadtime \
  -s xcertplay-usb:I AndroidRuntime:E '*:S' \
  > "artifacts/e01-smooth-video-ab/${RUN}-logcat.txt"
```

另开终端定位当前视频 layer：

```bash
adb -s "$E01_SERIAL" shell dumpsys SurfaceFlinger --list |
  grep -iE 'geekplay|surfaceview|carplay'
```

把实际 layer 名写入 `VIDEO_LAYER` 后开始 60 秒固定场景。SurfaceFlinger 只保留有限
环形样本，因此必须持续抓取；解析器会按实际呈现时间戳去重：

```bash
export VIDEO_LAYER='<上一步返回的完整 layer 名>'
adb -s "$E01_SERIAL" shell dumpsys SurfaceFlinger --latency-clear "$VIDEO_LAYER"
for SAMPLE in $(seq 1 60); do
  adb -s "$E01_SERIAL" shell dumpsys SurfaceFlinger --latency "$VIDEO_LAYER" \
    >> "artifacts/e01-smooth-video-ab/${RUN}-surface-latency.txt"
  sleep 1
done
adb -s "$E01_SERIAL" shell dumpsys meminfo com.shihab.geekplay \
  > "artifacts/e01-smooth-video-ab/${RUN}-meminfo.txt"
adb -s "$E01_SERIAL" exec-out run-as com.shihab.geekplay \
  cat files/logs/geekplay.log \
  > "artifacts/e01-smooth-video-ab/${RUN}-session.log"
```

解析四轮 SurfaceFlinger 数据：

```bash
python3 scripts/analyze-surfaceflinger-latency.py \
  artifacts/e01-smooth-video-ab/A1-surface-latency.txt \
  artifacts/e01-smooth-video-ab/B1-surface-latency.txt \
  artifacts/e01-smooth-video-ab/A2-surface-latency.txt \
  artifacts/e01-smooth-video-ab/B2-surface-latency.txt \
  > artifacts/e01-smooth-video-ab/summary.csv
```

## 6. 验收标准

必须同时满足：

- B1、B2 的 `one_refresh_percent` 均高于对应 A，目标提升至少 10 个百分点。
- B 的 `three_plus_percent` 和 `estimated_missed_vsyncs` 均不高于 A。
- B 的 `pacing` 日志中 `unmapped=0`；`late / shown` 稳态低于 15%。
- A/B 的实际呈现 FPS 不低于各自接收 FPS 的 95%。
- 10 次后台恢复均在 1 秒内恢复画面，无持续黑屏。
- 30 分钟内无 `video decoder job failed`、连续 `Video recovery`、音频中断或进程崩溃。
- 用 120 fps 或更高帧率相机测量同一点击动作；B 相对 A 增加的触控到画面延迟不超过 120 ms。

任一硬性项失败，保留 A 为默认并关闭实验模式，不扩大灰度。

## 7. 回滚

只回滚 SurfaceView/UI：

```bash
git revert eeb8d97e
```

连同时间戳 pacing 核心一起回滚：

```bash
git revert a76a19d9 eeb8d97e 6c7728ec
```
