# 抖音远程 AAC 抽轨真机探测（不投产）

2026-11-28，OPPO PLG110（10.41.107.111:41729），分享链 `https://v.douyin.com/PWI-8sSSm1Q/` → `v95-zjbwz-mc-cold.douyinvod.com`。

## 结论

- **不采用** `MediaExtractor` + HTTP Range 远程抽轨作为生产默认路径。
- 生产仍：**整段 MP4 下载 → 本地 `M4aAudioSlicer` 无损封口 → 现有 ASR**；独立音轨候选顺序不变。
- 实现保留在 `RemoteAudioTrackExtractor`、`RemoteRangeMediaDataSource`；复测：`am instrument -e remote_audio_probe true`。

## 实测摘要

| 指标 | 值 |
| --- | --- |
| 声明容器 | 622,080,626 B（约 593 MB） |
| 时长 | 7251 s（约 2 h） |
| `moov` 位置 | 文件头（fast start），`mdat` 音画交错 |
| 短测（唯一成功） | 26.7 s 音频、网络 12,256,562 B、M4A 437,867 B、墙钟约 250 s |
| 网络/容器比 | 1.97%（仅 0.37% 时长）→ 外推全长读取远大于整段下载 |
| 复测 | CDN 签名过期，`no aac track` |

## 选型依据

交错 MP4 下选音轨仍需顺序扫过大段 `mdat`；远程 Range 无法达到「明显少于整段下载」。B 站字幕、笔记命名等契约未改。
