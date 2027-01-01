# 各 ASR 模型最低配置与选型

适用桌面 0.4 和移动端 0.9 预览版。覆盖 [12 个 Whisper 权重](../models/catalog.json)、[2 个经典 ONNX 包](../models/onnx.json) 和 [4 个流式与校对包](../models/dual.json)。[Android APK](android.md) 内置 X-ASR 160 ms，其他语音模型可按需[下载和离线导入](../models/README.md)。

- **第一次用**，Android 可直接使用内置极速模式，其他手机可从 Whisper Base Q5 开始。只说普通话也可试 Paraformer Small。若不需要语音之外的润色，选择「仅转录」。
- **只打字**，手机键盘按需映射[只读词库](typing.md)。Android 首次查词时需要本机空间展开词库。打字无需 ASR 或 LLM。
- **想边说边看中英文字**，选极速，未内置时先下载 X-ASR 160 ms。再根据可用内存添加 0.6B 或 1.7B 校对。两种校对包不用同时安装。
- **日语、韩语或粤语**，先试 SenseVoice。更多语种优先用多语言 Whisper。文件名含 `.en` 的权重只适合英语。

[Android 只听我](voice.md)内置约 45.6 MB 的两份筛选权重，另外可选约 90.9 MB 的双人分离权重。启用时需在下表之外再预留 0.32 GB 可用内存，开双人分离时改为 1.05 GB。表内基础峰值均未启用此功能。

## 先看设备

| 平台 | 发行目标与依赖 | 起步建议 |
| --- | --- | --- |
| macOS | 14+，预览包为 Apple Silicon arm64，麦克风权限。跨应用写回另需辅助功能 | 8 GB 先试经典或极速，16 GB 以上适合同时打开其他应用和双模型 |
| Windows | x64，预览包自带 .NET 8，需匹配的 Visual C++ 运行库 | 建议 Windows 11、支持 AVX2/FMA/BMI2 的现代处理器和 8 GB 内存。双模型优先 16 GB。未验证最老系统或 CPU |
| iOS | 17+，arm64，真机需自行签名。键盘听写需同一 App Group、完全访问和主 App 麦克风会话 | 从经典小模型或极速试起。内存以主 App 当前预算为准，先测试主 App 再试键盘 |
| Android | 8.0+（API 26），64 位 arm64-v8a 系统，听写需麦克风权限 | 4 GB 手机先试经典小模型。低内存设备禁用双模型校对。小模型可从本地导入 |
| Linux / Docker | x86_64 或 arm64，单次离线 WAV 命令 | 在进程预算之外给容器的临时文件系统留内存，见[自部署](../server/README.md) |

全部语音方案可以用 CPU，无独显或专用 NPU 要求。X-ASR 和 Qwen3-ASR 在本项目用 ONNX Runtime CPU，分别配置 2 和 3 个推理线程，可重叠运行。建议从近几代四核及以上设备试用。线程配置不构成硬性核心数要求。Apple 的 Metal 和可选 Core ML 编码器适用于对应的 Whisper 路径。Windows 预览包使用 CPU。

## 理解表里的数字

- **最低门槛**指系统架构、版本和客户端实际会检查的条件。经典模式及桌面端没有统一的 RAM 拒绝阈值。尚未在不同内存档位的四端真机测出各模型的物理下限。
- **峰值**为单台 Mac 的进程峰值 RSS。**建议可用**是在这一结果之上为界面、缓冲和运行时预留余量的试用起点。**整机建议**是选设备时的粗略参考，先手机后电脑，单位 GB。系统、其他应用和后台限制会占用内存。
- 体积及 RAM 采用十进制 MB、GB。下载量和文件大小会因压缩不同。表内均未叠加可选文字 LLM、图形界面、其他应用、GPU 或容器 tmpfs。

## 极速、均衡与精准

X-ASR 每次使用 160 ms 或 480 ms 二选一。均衡和精准对同一段录音再识别，表内已计入 X-ASR。两种 X 的下载量都约 133.9 MB，导入包均为 169.3 MB。0.6B 额外下载 878.7 MB、导入 987.0 MB。1.7B 额外下载和导入均约 2404.3 MB。

| 方案与下载器 ID | 总下载 MB | 导入文件合计 MB | 峰值 MB | 建议可用 GB | 整机建议 GB |
| --- | ---: | ---: | ---: | ---: | --- |
| 极速 `x-asr-160` | 133.9 | 169.3 | 514 | 0.8 | 4–6 / 8 |
| 极速 `x-asr-480` | 133.9 | 169.3 | 488 | 0.8 | 4–6 / 8 |
| 均衡 `x-asr-160` + `qwen3-asr-0.6b` | 1012.6 | 1156.4 | 2385 | 3.0 | 8 / 16 |
| 均衡 `x-asr-480` + `qwen3-asr-0.6b` | 1012.6 | 1156.4 | 2269 | 3.0 | 8 / 16 |
| 精准 `x-asr-160` + `qwen3-asr-1.7b` | 2538.2 | 2573.7 | 3400 | 4.5 | 12 / 16 |
| 精准 `x-asr-480` + `qwen3-asr-1.7b` | 2538.2 | 2573.7 | 3304 | 4.5 | 12 / 16 |

**手机端实际会检查什么**

- [iOS 实现](../apple/App/SpeechProfile.swift)读取 [os_proc_available_memory](https://developer.apple.com/documentation/os/os_proc_available_memory)。进程当前可用内存低于极速 0.8 GB、均衡 3.0 GB、精准 4.5 GB 时会提示换档。即使整机标称内存高，系统分给 App 的额度仍可能不足。
- [Android 实现](../android/src/main/java/org/localscribe/Recognition.java)要求 [MemoryInfo.availMem](https://developer.android.com/reference/android/app/ActivityManager.MemoryInfo) 至少为系统保留阈值加上「对应档位预算」和「所选包总大小加 384 MiB」两者中的较大值。系统处于低内存状态会阻止启动，低 RAM 设备还会禁用均衡和精准。缓存分区还需有包总大小加 128 MiB 的空间。
- 通过预检后仍可能遇到系统回收、发热降频或实时识别跟不上。先关闭本地文字优化和模型常驻，再从精准切到均衡、极速或经典小模型。不会自动把录音改发云端。

## 经典模式

| 模型 | 下载器 ID | 下载及单包 MB | 峰值 MB | 建议可用 GB | 整机建议 GB |
| --- | --- | ---: | ---: | ---: | --- |
| Whisper Tiny Q5 | `tiny-q5_1` | 32.2 | 182 | 0.5 | 4 / 8 |
| Whisper Base Q5 | `base-q5_1` | 59.7 | 215 | 0.5 | 4 / 8 |
| Whisper Tiny | `tiny` | 77.7 | 221 | 0.5 | 4 / 8 |
| Whisper Base | `base` | 148.0 | 297 | 0.7 | 4 / 8 |
| Whisper Small Q5 | `small-q5_1` | 190.1 | 427 | 1.0 | 4–6 / 8 |
| Whisper Small | `small` | 487.6 | 753 | 1.5 | 6 / 8 |
| Whisper Medium Q5 | `medium-q5_0` | 539.2 | 941 | 1.8 | 8 / 16 |
| Whisper Large v3 Turbo Q5 | `large-v3-turbo-q5_0` | 574.0 | 849 | 1.8 | 8 / 16 |
| Whisper Large v3 Q5 | `large-v3-q5_0` | 1081.1 | 1649 | 3.0 | ≥8 / 16 |
| Whisper Tiny.en Q5 | `tiny.en-q5_1` | 32.2 | 172 | 0.5 | 4 / 8 |
| Whisper Base.en Q5 | `base.en-q5_1` | 59.7 | 230 | 0.5 | 4 / 8 |
| Whisper Small.en Q5 | `small.en-q5_1` | 190.1 | 458 | 1.0 | 4–6 / 8 |
| SenseVoice INT8 | `sensevoice-int8` | 239.5 | 633 | 1.2 | 6 / 8 |
| Paraformer Small INT8 | `paraformer-int8` | 81.9 | 257 | 0.6 | 4 / 8 |

在这次约 10 秒的同一段混合语音回放中，Medium Q5、Large v3 Turbo Q5、Large v3 Q5 在 CPU 上从最后音频帧计划到达至返回结果分别等待约 16、30、33 秒。经典模式会反复识别当前段，积压也计入等待时间。即使内存足够，实时听写也建议先试小模型或极速。[更多耗时与中文术语对比](benchmarks.md)。

## 存储空间和文字优化

| 情形 | 建议预留的可用存储 |
| --- | --- |
| Whisper 单文件 | 从本机文件导入并保留原件时，按模型大小的两倍再加应用空间预算。Core ML 配对目录另计 |
| SenseVoice 或 Paraformer | 导入原件、应用副本、临时展开各一份。建议分别预留 1 GB 或 0.5 GB |
| 极速 / 均衡 / 精准 | 初次下载、打包和导入建议分别预留 1 / 4 / 9 GB，包含保留导入源文件和运行期间展开模型的余量。多个档位同时安装时再加上未使用包的大小 |

命令行打包单个 X-ASR、0.6B 或 1.7B 时，下载目录还要同时容纳未封装的组件和成品，分别约需 0.34、1.98、4.81 GB，已有包另计。移动端和 Mac 导入时会另存应用副本，Windows 直接引用所选路径。新式 `.lsasr` 在权重使用期间保留临时展开的模型文件，关闭常驻后释放权重可减少占用。

Qwen2.5 0.5B 和 1.5B 是可选的**文字优化模型**。它们的 GGUF 文件约为 491 MB 和 1117 MB。建议在上述语音预算外再为文字模型、上下文缓存及推理预留约 1 GB 或 2 GB 可用内存，实际以设备为准。若只需听写可完全不下载。

## 实测条件与复现

[原始测量记录](asr-macos-cpu.json)来自 Apple M5 Pro、18 核 CPU、64 GiB 内存、macOS 27.2。每种配置启动一个独立 Python 进程，调用 LocalScribe 本机 C 接口，禁用 GPU，没有配对 Core ML，未启用文字改写。峰值按 macOS 的 `ru_maxrss` 字节数换算，包含解释器、库、推理和音频缓冲。每项测量 1 或 2 轮，进程内取最高峰值。短样本无法代表 30 分钟长录音。

使用[下载器清单](../models/dual.json)中 X-ASR 160 ms 上游压缩包内的 `test_wavs/0.wav`（10.053 秒中英混合），英语专用模型使用 whisper.cpp 自带的 `samples/jfk.wav`（11 秒）。下载器只保留模型，复测请另备上述公开样本或自备无敏感内容的单声道 16 kHz、16 位 PCM WAV。

按[构建步骤](../BUILD.md#核心与服务)完成 Mac 单配置构建后，从仓库根目录运行。Linux 将后缀改为 `.so`。下例使用当前目录中的 `0.wav`，仅输出统计值。

```bash
weights=server/models
python3 models/download.py base-q5_1 x-asr-160 qwen3-asr-0.6b
measure=(python3 tests/measure_asr.py build/liblocalscribe.dylib)
"${measure[@]}" "$weights/ggml-base-q5_1.bin" 0.wav --rounds 1
live=("${measure[@]}" "$weights/x-asr-160.lsasr" 0.wav --live)
"${live[@]}"
"${live[@]}" --verifier "$weights/qwen3-asr-0.6b.lsasr"
```

[测量脚本](../tests/measure_asr.py)按音频实际时长回放。经典模式每 2 秒送入一块，流式模式每 160 ms 送入一块。`first_ms` 从开始打开模型算到第一条预览，`stop_ms` 从音频计划结束算到最终结果，均未加入人工核对和跨应用写回。160 ms 和 480 ms 表示模型处理块的规格，首字通常需要累积更多音频。
