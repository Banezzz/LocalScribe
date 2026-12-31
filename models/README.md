# 选择和下载模型

四个平台共用同一份[下载清单](catalog.json)。点击表内名称可从固定版本的 Hugging Face 仓库下载模型。大小按十进制 MB 估算，运行时需要额外内存。量化主要减小权重体积，实际推理速度还受处理器、语言和录音长度影响。

## 第一次选哪个

| 场景 | 建议起点 |
| --- | --- |
| 小内存手机或先试一下 | Tiny Q5，可先关闭文字优化 |
| 日常手机听写 | Base Q5，想要中文整理可加自托管文字服务 |
| Mac 或 Windows，中英混说 | Small Q5，优先使用多语言版 |
| 对识别错误更敏感，设备内存充足 | 比较 Medium Q5 和 Large v3 Turbo Q5，确认速度和准确率后选择 |
| 只用英语 | 文件名含 `.en` 的权重 |
| 标点、改写、翻译、邮件 | Qwen2.5 1.5B Q4 优先。0.5B 适合资源紧张的设备，容易漏细节 |

## 全部下载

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

在 macOS、iOS 和 Windows 的模型目录中选择下载。Android 打开系统浏览器，由你选择下载好的文件并导入。目录安装会校验文件大小和 SHA-256。也可在其他电脑下载后复制给离线设备，使用「导入」选择自己的权重。自行导入时请先核对来源，尤其是目录外的文件。

在项目根目录执行以下命令可以列出所有选项，下载手机用的语音模型和一个指令模型，再离线复核。默认目录是 `server/models`。

```bash
python3 models/download.py
python3 models/download.py base-q5_1 qwen-1.5b
python3 models/download.py --check base-q5_1 qwen-1.5b
```

语音引擎接受 [whisper.cpp 格式](https://huggingface.co/ggerganov/whisper.cpp)的 Whisper 权重。文字引擎接受带 llama.cpp 可识别聊天模板的单文件 GGUF 指令模型，目录包含 [Qwen 0.5B](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF) 和 [Qwen 1.5B](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF)。编辑上下文为 2048 tokens，其中最多 384 tokens 用于输出。长段落需要分次处理。

## 其他本地引擎

Apple 平台另有 [WhisperKit](https://github.com/argmaxinc/WhisperKit)。[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 支持多平台和 [SenseVoice](https://k2-fsa.github.io/sherpa/onnx/sense-voice/index.html)。[Vosk](https://alphacephei.com/vosk/models) 有面向低资源设备的语言包。这些链接供开发者评估，目前客户端只加载上文列出的两类格式，无法直接导入 Core ML、ONNX 或 Vosk 文件。
