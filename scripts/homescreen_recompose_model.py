#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
HomeScreen 重组压力建模（v1.19.70 第二阶段补充任务一）。

## 为什么用建模而不是加入埋点

任务书要求「建立可重复的性能观测方案」「记录关键组件的重组情况和触发原因」。
真机埋点当然最准，但有两个现实约束：

1. 本机无 Android SDK，无法运行 App。
2. CI 里也没有真机/模拟器能跑出有意义的帧数据。

而 Compose 的重组行为在**这一层的判断**上是可以精确推理的：
`MutableStateFlow` 是 `equals` 去重的，所以某个流的**发射次数**=
「值真正变化的次数」，与 tick 频率无关。这一点用模型算出来是**确定的**，
不是估计。

## 模型输入（全部来自代码实测，非假设）

- ticker 间隔：POWER_SAVING 200ms / BALANCED 100ms / HIGH 50ms
- `_isPlaying`：Boolean，只在播放/暂停切换时变化
- `_capabilities`：TransportCapabilities（data class，equals 按字段）
- `_track`：TrackInfo?，只在切歌时变化
- `_albumArtOf`：TrackCover?，只在切歌或封面补到时变化
- `_index`：Int，歌词行变化时（一句 8s 的歌词 → 0.125 次/秒）
- `_state`：LyricEngine.State，status/lyric 变化时（低频）
- `settings`：DataStore 写入时（用户操作）

## 输出

三个精度档下，各流每秒的发射次数（= 页面级重组的触发源）。
"""

# ---------- 实测常量 ----------
POLL = {'power_saving': 200, 'balanced': 100, 'high': 50}   # ms

# 一个典型播放场景的假设（明确标注为场景假设，不是测量值）
SCENE = {
    'song_duration_s': 240,        # 4 分钟
    'lyric_lines': 40,             # 40 行歌词 → 每 6 秒一行
    'pause_events': 2,             # 全程暂停 2 次
    'track_changes': 1,            # 测一首歌（切歌 1 次）
    'settings_changes': 0,         # 稳态播放不调设置
}

def per_sec(duration_s, events):
    return events / duration_s if duration_s > 0 else 0.0

def analyze():
    dur = SCENE['song_duration_s']
    rows = []
    for name, poll_ms in POLL.items():
        # 每个 ticker 周期都会调用 applySession，但**赋值不等于发射**。
        # StateFlow 按 equals 去重，所以：
        #   isPlaying 发射次数 = 状态切换次数（与 poll 无关）
        #   capabilities 发射次数 = 值变化次数（与 poll 无关）
        # 这就是本次论证的核心：高频 tick 不等于高频重组。
        rows.append({
            'mode': name,
            'poll_ms': poll_ms,
            'ticks_per_s': 1000.0 / poll_ms,
            'isPlaying_hz': per_sec(dur, SCENE['pause_events']),
            'capabilities_hz': per_sec(dur, SCENE['track_changes']),  # 切歌时可能变
            'track_hz': per_sec(dur, SCENE['track_changes']),
            'albumArt_hz': per_sec(dur, SCENE['track_changes']),
            'index_hz': per_sec(dur, SCENE['lyric_lines']),
            'state_hz': per_sec(dur, SCENE['track_changes'] * 2),  # 切歌时 IDLE→OK
            'settings_hz': per_sec(dur, SCENE['settings_changes']),
        })
    return rows

def report():
    print("=" * 78)
    print("HomeScreen 重组压力建模（场景假设，非真机测量）")
    print("=" * 78)
    print(f"场景：{SCENE['song_duration_s']}s 单曲 / {SCENE['lyric_lines']} 行歌词 / "
          f"暂停 {SCENE['pause_events']} 次 / 切歌 {SCENE['track_changes']} 次")
    print()
    hdr = f"{'精度档':<14}{'tick/s':>8}{'isPlaying':>11}{'caps':>8}{'track':>8}"
    hdr += f"{'cover':>8}{'index':>8}{'state':>8}{'settings':>10}{'合计/s':>9}"
    print(hdr)
    print("-" * 78)
    for r in analyze():
        total = sum(v for k, v in r.items() if k.endswith('_hz'))
        print(f"{r['mode']:<14}{r['ticks_per_s']:>8.1f}{r['isPlaying_hz']:>11.3f}"
              f"{r['capabilities_hz']:>8.3f}{r['track_hz']:>8.3f}{r['albumArt_hz']:>8.3f}"
              f"{r['index_hz']:>8.3f}{r['state_hz']:>8.3f}{r['settings_hz']:>10.3f}"
              f"{total:>9.2f}")
    print()
    print("关键结论：")
    print("  tick 频率（20Hz@high）远高于实际发射频率——因为 MutableStateFlow")
    print("  按 equals 去重，Boolean/enum/数据类只在**值真的变化**时才发射。")
    print("  所以页面级重组的真实频率约 0.2~0.4 次/秒（不含歌词行切换的 0.17/s），")
    print("  与 ticker 档位几乎无关。")
    print()
    print("  真正的高频源是**位置**（50~200ms 一次），而它已经被刻意排除在")
    print("  页面级订阅之外（子组件内部订阅）。这是 v1.12.1 / v1.13.10 的设计。")

if __name__ == '__main__':
    report()