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

默认仅输出汇总计数和耗时。测试句子中不应加入真实业务内容。另有 [流式测试](../tests/stream.py) 检验提前返回预览、停止完成、跨段重复、静音与 30 分钟上限。
