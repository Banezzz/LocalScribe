# 中文与中英混合听写实测

这次用 [10 条固定句子](../tests/mandarin.json) 和 macOS 的 Tingting 合成语音，测试金融、编程、中英文混说和会议数字，共 27 个目标词语。两次使用同一份音频、本机 Apple Silicon CPU、中文模式和轻度清理。前一列数值为关闭词典，箭头后为加入[开发与金融词表](../models/professional.txt)。不经过 LLM。

| 权重 | 目标词命中 | 字符错误率 | 单条转录耗时中位数 |
| --- | --- | --- | --- |
| `ggml-base-q5_1.bin` | 14/27 → 25/27 | 22.99% → 8.62% | 192.2 ms → 247.9 ms |
| `ggml-small-q5_1.bin` | 16/27 → 25/27 | 14.94% → 5.75% | 694.7 ms → 775.4 ms |
| `sensevoice-int8.lsasr` | 19/27 → 19/27 | 12.07% → 12.07% | 268.8 ms → 272.1 ms |
| `paraformer-int8.lsasr` | 21/27 → 21/27 | 11.49% → 11.49% | 57.1 ms → 57.1 ms |

这套词表与测试内容有重合，结果只说明指定词汇能否在这些合成句子中得到改善。它不能代表真实用户、方言、嘈杂环境或手机速度。字符错误率用字符级编辑距离总和除以参考字符总数。评分前统一简体、大小写并去掉空格标点，保留数字的原有写法。目标词按是否出现在本句结果中计数。

Whisper 会把部分词条作为解码提示，另两个引擎只使用明确的文字替换规则。这次两款 ONNX 模型的准确率没有随词典变化。如需改进具体写法，可在本机增加纠错规则。结果可能受说话方式、句长、模型预热和设备负载影响。

## 流式听写与二次识别

0.4 版的 X-ASR 边收音边解码。均衡和精准模式还用本地 Qwen3-ASR 分段重听，单段最长 16 秒。下表来自同样的 10 条合成句，已打开词典，采用中文和轻度清理。按最终候选文字计分，未采纳人工修正。等待核对表示该次运行中阻止自动写回的句数。不同后端或重复推理可能产生不同的断句与核对次数。

| 方案 | 目标词命中 | 字符错误率 | 等待核对 |
| --- | ---: | ---: | ---: |
| X-ASR 160 ms | 20/27 | 14.94% | 0/10 |
| X-ASR 480 ms | 17/27 | 16.09% | 0/10 |
| X-ASR 160 ms + Qwen3-ASR 0.6B | 23/27 | 8.05% | 4/10 |
| X-ASR 160 ms + Qwen3-ASR 1.7B | 25/27 | 5.75% | 2/10 |

这批句子里精准模式和带词典的 Whisper Small Q5 命中数、错误率相同。单模型没有双识别差异检查，核对次数为零不代表没有识别错误。Qwen 校对只提示本段初稿中匹配的最多三个术语，降低无关词被补入的概率。

另用 10.053 秒中英混合公开样本按原速回放，观察第一段可见文字及最终结果。本机 CPU 上记录了以下时延，数据量小，不能推算 P95。需要核对时表中耗时截至候选返回。完整记录、设备、内存和计时定义见[配置指南](hardware.md)。

| 模型 | 首次预览 ms | 预览更新次数 | 音频结束到候选返回 ms |
| --- | ---: | ---: | ---: |
| Whisper Base Q5 | 2500 | 5 | 1248 |
| X-ASR 160 ms | 1629 / 1777 | 20 / 20 | 58 / 205 |
| X-ASR 480 ms | 1771 / 1715 | 14 / 14 | 59 / 21 |
| X-ASR 160 ms + 0.6B | 1612 / 1776 | 20 / 20 | 630 / 613 |
| X-ASR 160 ms + 1.7B | 1624 / 1629 | 20 / 20 | 1667 / 831 |

斜线分隔同一进程内按顺序进行的两轮。Whisper Base Q5 测了一轮。X-ASR 的 160 ms 和 480 ms 描述语音块的长度，界面不会保证每隔这么久出现一个新词。

## 0.10 词典复测

在同一台 Apple Silicon Mac 上，先用 0.10 的新界面配旧版术语逻辑运行，再仅替换共享术语匹配实现。复用同一批 10 句本地合成录音、专业词表和模型。X-ASR 160 ms 单独运行时，两次字符错误率均为 14.94%，20/27 个目标词命中。加 Qwen3-ASR 0.6B 和词表后，字符错误率从 8.05% 变为 7.47%，均命中 23/27 个目标词，4/10 条需要核对。单次差异不能推断真机收益。

校对提示从完整的本机词典中匹配，最多提示三个术语。遇到唯一且拼写接近的英文专名时，最多提供一个近似提示，不直接改写识别结果。正常清理时可按词典恢复独立英文专名的大小写和分开读出的缩写，原文模式不做此处理。

## 复现

在已构建 Mac 应用的源码根目录执行。以下命令使用本机系统语音合成到新的临时目录。其他平台可直接提供 00.wav 至 09.wav，格式为单声道 16 kHz 16 位 PCM。

```bash
weights=server/models
models=(base-q5_1 small-q5_1 sensevoice-int8 paraformer-int8)
python3 models/download.py "${models[@]}"
audio=$(mktemp -d)
python3 tests/mandarin.py "$audio" --synthesize
bench=(python3 tests/mandarin.py "$audio")
bench+=(--library build/mac/liblocalscribe.dylib --models)
bench+=("$weights/ggml-base-q5_1.bin")
bench+=("$weights/ggml-small-q5_1.bin")
bench+=("$weights/sensevoice-int8.lsasr")
bench+=("$weights/paraformer-int8.lsasr")
"${bench[@]}"
```

复用上述音频和本机库，增加第二遍识别。去掉 `--verifier` 及其参数可测极速。

```bash
python3 models/download.py x-asr-160 qwen3-asr-0.6b
bench=(python3 tests/mandarin.py "$audio")
bench+=(--library build/mac/liblocalscribe.dylib)
bench+=(--models "$weights/x-asr-160.lsasr")
"${bench[@]}" --verifier "$weights/qwen3-asr-0.6b.lsasr"
```

默认仅输出汇总计数和耗时。测试句子中不应加入真实业务内容。另有 [流式测试](../tests/stream.py) 检验提前返回预览、停止完成、跨段重复、静音与 30 分钟上限。
