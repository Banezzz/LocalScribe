# 选择和下载模型

先看[最低配置和四端选型](../docs/hardware.md)。四个平台共用 [Whisper 和文字权重](catalog.json)、[经典 ONNX 包](onnx.json) 和[流式与校对模型](dual.json)。点击表内名称可从固定版本的 Hugging Face 仓库下载模型。大小按十进制 MB 估算，运行时需要额外内存。量化主要减小权重体积，实际推理速度还受处理器、语言和录音长度影响。

Android 0.10 内置 X-ASR 160 ms 以及[声纹比对与分段权重](voice.json)，双人分离按需导入。安装后即可[录入声纹](../docs/voice.md)。从源码构建时用 `python3 -B models/voice.py --android` 准备内置模型。

## 第一次选哪个

| 场景 | 建议起点 |
| --- | --- |
| 小内存手机或先试一下 | Tiny Q5，可先关闭文字优化 |
| 日常手机听写 | Android 可直接用极速，更多语种选 Base Q5。需要润色可加本地文字模型 |
| Mac 或 Windows，中英混说 | Small Q5，优先使用多语言版 |
| 对识别错误更敏感，设备内存充足 | 比较 Medium Q5 和 Large v3 Turbo Q5，确认速度和准确率后选择 |
| 实时中英预览 | 先试 X-ASR 160 ms。按需加 Qwen3-ASR 校对，见下文 |
| 只用英语 | 文件名含 `.en` 的权重 |
| 标点、改写、翻译、邮件 | Qwen2.5 1.5B Q4 优先。0.5B 适合资源紧张的设备，容易漏细节 |

## Whisper 和文字模型下载

| 下载 | 用途 | 文件大小 | 下载器 ID |
| --- | --- | --- | --- |
| [Whisper Tiny · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-tiny-q5_1.bin) | 多语言 · 最轻量 | 32.2 MB | `tiny-q5_1` |
| [Whisper Base · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base-q5_1.bin) | 多语言 · 手机推荐 | 59.7 MB | `base-q5_1` |
| [Whisper Tiny](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-tiny.bin) | 多语言 | 77.7 MB | `tiny` |
| [Whisper Base](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.bin) | 多语言 | 148.0 MB | `base` |
| [Whisper Small · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small-q5_1.bin) | 多语言 · 桌面推荐 | 190.1 MB | `small-q5_1` |
| [Whisper Small](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small.bin) | 多语言 | 487.6 MB | `small` |
| [Whisper Medium · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-medium-q5_0.bin) | 多语言 | 539.2 MB | `medium-q5_0` |
| [Whisper Large v3 Turbo · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3-turbo-q5_0.bin) | 多语言 · 不推荐译英 | 574.0 MB | `large-v3-turbo-q5_0` |
| [Whisper Large v3 · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3-q5_0.bin) | 多语言 | 1081.1 MB | `large-v3-q5_0` |
| [Whisper Tiny.en · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-tiny.en-q5_1.bin) | 仅英语 | 32.2 MB | `tiny.en-q5_1` |
| [Whisper Base.en · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.en-q5_1.bin) | 仅英语 | 59.7 MB | `base.en-q5_1` |
| [Whisper Small.en · Q5](https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small.en-q5_1.bin) | 仅英语 | 190.1 MB | `small.en-q5_1` |
| [Qwen2.5 0.5B · Q4 KM](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf) | 多语言文字优化 | 491.4 MB | `qwen-0.5b` |
| [Qwen2.5 1.5B · Q4 KM](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf) | 多语言文字优化 | 1117.3 MB | `qwen-1.5b` |

多语言模型可选择自动识别，或从客户端提供的语言里指定一种。英语专用模型不能识别中文。[Whisper 的 Turbo 说明](https://github.com/openai/whisper#command-line-usage)指出该版本没有为翻译训练。使用 Turbo 时请选择普通转录，再用 LLM 翻译。

## 下载与自带模型

在 macOS、iOS 和 Windows 的模型目录中选择下载。Android 内置 X-ASR 160 ms。其他模型可在系统浏览器中下载，再从本地文件导入，详见[手机上手指南](../docs/android.md)。目录安装会校验文件大小和 SHA-256。也可在其他电脑下载后复制给离线设备，使用「导入」选择自己的权重。自行导入时请先核对来源，尤其是目录外的文件。

在项目根目录执行以下命令可以列出所有选项，下载手机用的语音模型和一个指令模型，再离线复核。默认目录是 `server/models`。

```bash
python3 models/download.py
python3 models/download.py base-q5_1 qwen-1.5b
python3 models/download.py --check base-q5_1 qwen-1.5b
```

语音引擎接受 [whisper.cpp 格式](https://huggingface.co/ggerganov/whisper.cpp)的 Whisper 权重。文字引擎接受带 llama.cpp 可识别聊天模板的单文件 GGUF 指令模型，目录包含 [Qwen 0.5B](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF) 和 [Qwen 1.5B](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF)。编辑上下文为 2048 tokens，其中最多 384 tokens 用于输出。长段落需要分次处理。

## SenseVoice 与 Paraformer

这两个权重需要与各自的词表配套。下载器固定上游版本，检查模型和词表的 SHA-256，再将它们封装成单个 `.lsasr` 文件。目录默认指向 `server/models`。

```bash
python3 models/download.py sensevoice-int8 paraformer-int8
python3 models/download.py --check sensevoice-int8 paraformer-int8
```

| 导入文件 | 下载量 | 用途 |
| --- | --- | --- |
| [sensevoice-int8.lsasr](https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17) | 约 240 MB | 中文、英语、粤语、日语、韩语 |
| [paraformer-int8.lsasr](https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09) | 约 82 MB | 普通话轻量听写 |

在主应用选择「导入语音模型」，选择生成好的文件。手机可经本地文件传输导入，Android 应用无需联网。当前只支持上述包，不能把任意 ONNX 文件改后缀使用。首次加载会在私有临时目录暂存公开模型和词表，校验后交给引擎，加载完成清理临时文件，需留出额外空间。两款模型不支持 Whisper 直接译英，请先转录再选 LLM 译英。

## X-ASR 和 Qwen3-ASR

Android 可在手机上校验和组装下列模型，不需电脑。其他端可在电脑上按需准备权重，再把生成的 `.lsasr` 文件传到目标设备。默认输出在 `server/models`。

| 方案 | 首个语音包 | 另需校对包 |
| --- | --- | --- |
| 极速 | `x-asr-160` 或 `x-asr-480` | 无 |
| 均衡 | 同上 | `qwen3-asr-0.6b` |
| 精准 | 同上 | `qwen3-asr-1.7b` |

下面准备均衡模式。只用极速时去掉校对包 ID。想换成精准时，将两条命令里的 `0.6b` 都改为 `1.7b`。

```bash
python3 models/download.py x-asr-160 qwen3-asr-0.6b
python3 models/download.py --check x-asr-160 qwen3-asr-0.6b
```

在主应用模型页导入 `x-asr-160.lsasr` 和 `qwen3-asr-0.6b.lsasr`，选择「均衡」，语言选自动、中文或英语。两种 X-ASR 共用一个位置，重新导入只更换当前预览模型。经典、0.6B、1.7B 各自独立。仅导入 Qwen3-ASR 不能开录。需要翻译可在识别后选择文字预设。

下载器按[固定来源与摘要](dual.json)校验源文件 SHA-256，封装后再检查文件长度和 BLAKE2b-256。离线运行 `--check` 复查成品。不能直接使用解压出来的某一个 ONNX。来源为 sherpa-onnx 的 [X-ASR](https://k2-fsa.github.io/sherpa/onnx/x-asr/index.html)、[Qwen3-ASR 0.6B](https://k2-fsa.github.io/sherpa/onnx/qwen3-asr/index.html) 与 [chinayin 转换的 1.7B 社区 INT8 权重](https://huggingface.co/chinayin/sherpa-onnx-qwen3-asr-1.7B-int8/tree/6e24129ba1b2952c1219314da388725b9a4e11ac)。模型许可随各自来源。源码中不放置模型权重。Android 可在「模型」页选择 X-ASR 160 ms，从安装包离线恢复。

## 加速

Apple 端将 Metal 内核编入程序。在偏好中打开 Metal 以尝试 GPU 推理。设备不可用时使用 CPU。iOS 键盘的后台会话使用 CPU。本项目中的 ONNX 语音模型均使用 CPU。Windows 预览包也使用 CPU，可在安装 Vulkan SDK 的机器上自行构建 GPU 版本。

macOS 的 Core ML 可选配对导入需要同目录的编码器目录。以 Base Q5 为例，下载[上游 Base 编码器](https://huggingface.co/ggerganov/whisper.cpp/blob/main/ggml-base-encoder.mlmodelc.zip)，解压后将目录重命名为 `ggml-base-q5_1-encoder.mlmodelc`，与 `ggml-base-q5_1.bin` 放在同一目录。选择配对导入时选该 bin 文件，普通导入会移除旧配对。Core ML 处理编码器部分，具体由系统分配计算设备；未配对时使用常规推理。首次编译和预热可能较慢。

[中文术语评测与复现](../docs/benchmarks.md)
