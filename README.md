# LocalScribe

按一下录音，再按一下停止。LocalScribe 在设备上识别语音，按你选的预设整理文字，再写回原来的输入框。你可以只用语音模型，也可以再配一个本地或自托管的指令模型。

## 四端下载 · 0.10.0 预览版

| 平台 | 客户端 | 使用说明 |
| --- | --- | --- |
| Android 8+ | [arm64 APK](https://github.com/Banezzz/LocalScribe/releases/download/v0.10.0-preview.1/LocalScribe-Android-arm64.apk) | 一份离线安装包，内置中英听写和声纹。升级前先看[词典迁移](docs/android.md) |
| macOS 14+ | [Apple Silicon ZIP](https://github.com/Banezzz/LocalScribe/releases/download/v0.10.0-preview.1/LocalScribe-macOS-arm64.zip) | 本地临时签名，未经公证 |
| Windows | [x64 ZIP](https://github.com/Banezzz/LocalScribe/releases/download/v0.10.0-preview.1/LocalScribe-windows-x64.zip) | 解压整个目录，启动 LocalScribe.Windows.exe。含 .NET 运行时，未做发行签名 |
| iOS 17+ | [真机 arm64 IPA，未签名](https://github.com/Banezzz/LocalScribe/releases/download/v0.10.0-preview.1/LocalScribe-iOS-arm64-unsigned.ipa) · [Apple Silicon 模拟器 ZIP](https://github.com/Banezzz/LocalScribe/releases/download/v0.10.0-preview.1/LocalScribe-iOS-Simulator-arm64.zip) | 均含键盘扩展。真机需为两个目标配置签名和 App Group。模拟器可直接试用，见[安装指南](apple/RELEASE.md) |

[下载校验清单](https://github.com/Banezzz/LocalScribe/releases/download/v0.10.0-preview.1/SHA256SUMS) · [发布记录](https://github.com/Banezzz/LocalScribe/releases) · [键盘手势](docs/typing.md) · [只听我](docs/voice.md) · [设备要求](docs/hardware.md) · [模型下载](models/README.md) · [四端构建](BUILD.md) · [自部署](server/README.md) · [隐私](PRIVACY.md) · [MITNC-1.0](LICENSE)

首次使用 Mac、Windows 或 iOS 时，请从应用选择语音模型或自行导入。Android 的 0.9 测试签名与 0.10 固定预览签名不同，旧版无法直接覆盖。请先手动保存词典、短语和配置。

### 手机输入法

在「键盘」页启用输入法后，可以直接试打。点麦克风开始听写，原位再点一次结束。也可以在普通输入框长按空格说话，松手转录，上滑取消。全拼可直接输入 `bangworeviewyixiazhegepr`，选择「帮我 review 一下这个 PR」。

| 听写 | 键盘 | 模型 | 设置 |
| --- | --- | --- | --- |
| [![开始听写](docs/android-home.png)](docs/android-home.png) | [![启用与试写](docs/android-setup.png)](docs/android-setup.png) | [![本机模型](docs/android-models.png)](docs/android-models.png) | [![设置](docs/android-settings.png)](docs/android-settings.png) |

| 待机 | 输入拼音 | 深色大字号 |
| --- | --- | --- |
| [![工具栏](docs/android-keyboard.png)](docs/android-keyboard.png) | [![拼音选词](docs/typing-pinyin.png)](docs/typing-pinyin.png) | [![深色键盘](docs/typing-dark.png)](docs/typing-dark.png) |

以上为 0.9 的 Android 15 模拟器示意。iOS 主应用也分四页，键盘听写需要在「键盘」页开启限时会话。[使用与设置](docs/typing.md) · [界面设计对照](docs/dictation.md)

### 桌面听写

Mac 支持 ⌘1、⌘2、⌘3 切页，浮窗显示最终写回状态。Windows 支持浅色、深色和跟随系统，选中草稿里的词可加入词典。Mac、iOS 和 Windows 可选择在本次运行中保留最近 10 条草稿，恢复只放回编辑框。下图为早期版本。


| 首次打开 | 实时转录 | 校对差异 |
| --- | --- | --- |
| [![准备模型](docs/studio.png)](docs/studio.png) | [![边说边看本机预览](docs/streaming.png)](docs/streaming.png) | [![选择初稿或校对稿](docs/review.png)](docs/review.png) |

[操作指南与竞品对照](docs/dictation.md) · [深色模式](docs/dark.png) · [中文和中英混合实测](docs/benchmarks.md)　图为 macOS 界面和模拟内容。

Android 与 iOS 的[日常输入法](docs/typing.md)支持全拼、简拼、九键、五笔 86、中文单字手写、英文滑行、英文候选、数字、符号和表情。本机选词默认关闭，可在键盘中开启或清除。输入 `nihao` 或 `nh`，按空格选「你好」。打字无需语音模型或麦克风。想接着说话时，确认选词后点麦克风。iOS 仍需自行构建签名。

Android 支持可选的[本机声纹筛选](docs/voice.md)。录入三段自己的声音后，主应用和语音键盘按段核对说话人。需要处理两人同时说话时，可另行导入约 91 MB 的分离模型，分离后的结果需要核对。默认关闭，模板不参与同步。

## 选一个听写方案

| 方案 | 需要的语音模型 | 建议可用内存 | 适合 |
| --- | --- | ---: | --- |
| 经典 | Whisper Base Q5，另有 13 个选择 | Base Q5 约 0.5 GB | 初次试用、多种语言 |
| 极速 | X-ASR 160 ms 或 480 ms | 0.8 GB | 边说边看中英文字 |
| 均衡 | X-ASR + Qwen3-ASR 0.6B | 3 GB | 需要再听一遍以减少误识别 |
| 精准 | X-ASR + Qwen3-ASR 1.7B | 4.5 GB | 设备内存充裕、专有名词较多 |

这里的可用内存指运行时余量。iOS、Android 会在启用 X-ASR 前检查内存。系统要求、手机额外限制和全部 18 个语音包的实测见[配置指南](docs/hardware.md)。首次安装可从轻量模型开始，也可在电脑上[下载并校验语音包](models/README.md)，再离线导入。

- 极速、均衡和精准先用 X-ASR 实时预览。后两档还会在本机用语音模型分段校对，之后才按需执行文字优化。数字、缩写和否定词等重要差异可能触发人工核对。待核对时暂停自动写回与外发，校对失败可保留初稿。
- 每个客户端都提供这四档。当前预览覆盖 Apple Silicon Mac、Windows x64、Android arm64 和 iOS。iOS 真机需要自行签名，键盘语音仍需先在主 App 打开限时会话。

## 听写与隐私

- 边说边看本地预览，停止后才执行预设和写回。主应用支持 30 分钟有界分段，手机键盘单次仍为 120 秒。经典模式下当前段每隔约两秒重新识别，已确认段不再重算。预览文字可变，不能当作完成稿。
- 除 Whisper 外，可通过[下载器](models/README.md)准备 SenseVoice 和 Paraformer Small 量化包，在四端导入。Mac 可选 Metal，并可配对导入 Core ML 编码器。
- 桌面可自定义全局快捷键和浮窗。手机使用键盘或应用内的录音控件。可在词典中点「添加开发与金融术语」，详见[中文实测](docs/benchmarks.md)。
- 可主动启用手动纠错学习，并撤销新学的替换规则。风格偏好会随生成指令一起使用。用自托管改写时，偏好随请求发送。
- 可选[自建加密同步](docs/sync.md)，手动同步词典、短语和风格。应用内版本检查和[受管更新](docs/distribution.md)各自独立，默认不主动检查。

## 日常听写

- **核对改写**。模型改动金额、时间、否定词、方向词、网址或邮箱时，客户端会尝试标出变化并暂停自动写回。正常结果仍可两次点击完成。检查依据原始转录和改写结果，无法发现录音识别阶段已经听错的内容，也不能验证所有语义。
- **找回原文**。遇到改写失败时，可在桌面草稿取回转录。Windows 支持用原文重试，Apple 主应用可再次应用预设。手机键盘在仍连接同一输入框时，最多提供 30 秒选择原文或建议。切换目标、取消或过期后丢弃，防止发错地方。
- **切换场景**。桌面在偏好中选择一个应用与预设，例如邮件用「工作邮件」、聊天用「精简表达」。开启按应用切换后，快捷键听写会匹配前台应用，沿用已选择的处理引擎。手机通过键盘直接切换可用预设。
- **减少等待**。桌面默认复用本地语音和文字模型的权重，手机默认节省内存。关闭权重复用可减少同时驻留的模型。无论是否打开，每次请求都新建解码状态。
- **减少重复输入**。本机记住常用设置。自托管连接凭据、桌面自动写回和应用匹配授权仅在本次运行中有效。

### 设一个快捷短语

在个人词典中每行写一条。下面第二行的反斜线和 n 表示换行。

```text
Git Hub=>GitHub
::周报模板=>本周进展\n下周计划
::会议确认=>已收到，我会准时参加。
```

单独说“周报模板”会直接得到两行文本。说“帮我修改周报模板”不会触发。整句匹配允许结尾标点差异、英文大小写差异和常见简繁字形差异。相同触发词配置了不同内容时会停止处理。为避免隐私泄露，展开内容只在本机生成，不加入语音提示词。明确选择自托管时，未匹配的听写仍会按普通转录处理。

## 开始听写

1. Android 安装后即可离线使用 X-ASR 160 ms 听写中英文。需要更多语种时，可在「模型」页打开浏览器下载并导入 **Whisper Base Q5**，约 60 MB。其他平台可从主应用的模型目录开始。也可以从本机导入可信的 whisper.cpp `.bin` 或经校验的 `.lsasr`。首次使用只需要语音模型。
2. 选择自动识别或指定语言，授权麦克风。点一下开始录音，再点停止。录音期间可查看临时识别，停止后才会提交结果。
3. 如需自动优化，选择带聊天模板的 GGUF 指令模型，建议先试 **Qwen2.5 1.5B Q4**。macOS、Windows 和 iOS 也可以明确选择[自托管服务](server/README.md)。按下停止后会完成最后一段识别，再运行选定预设。长文本可能超过改写模型的上下文限制，长录音建议选择仅转录，分段改写。
4. 先用一段不敏感的中文试录，检查日期、数字、否定词和专有名词，再决定是否打开桌面自动写回。小模型有时会改错或漏掉信息。

| 平台 | 如何输入 | 当前边界 |
| --- | --- | --- |
| macOS 14+ | 菜单栏或 ⌃⌥Space 切换，⌃⌥D 按住说话，⌃⌥Esc 取消 | 写回默认关闭。开启后需授权辅助功能。⌃⌥E 只在本机 LLM 模式下按口述指令编辑可写选区 |
| Windows x64 | Ctrl+Shift+F8 切换，F9 配合同样的修饰键按住说话，F7 配合同样的修饰键取消 | 显式开启后只向可确认的原编辑控件输入单行文字。多行和无法确认的目标留在窗口里 |
| iOS 17+ | 添加键盘即可打字，跨应用听写先在主 App 开启会话 | 键盘语音需要完全访问和主 App 麦克风会话。会话为 3 分钟，届时会取消在途任务。密码框和禁用第三方键盘的 App 不可用 |
| Android 8+ arm64 | 在主应用「键盘」页启用并选择键盘 | [唯一的 APK](docs/android.md) 内置 X-ASR 和声纹筛选模型，无联网权限。其他模型可离线导入 |

## 表达方式

- 不用 LLM 时可选原文、轻度清理、分句列表或 Whisper 译英。个人词典每行一个词，也可用 `Git Hub=>GitHub` 指定替换。原文模式跳过词典。
- 七套 LLM 预设包括自然整理、精简表达、工作邮件、行动清单、译成英语、译成简体中文和自定义指令。
- 主应用可编辑草稿。Apple 端还可在草稿非空时点「口述编辑」，例如说“把这段话改成给同事的简短邮件”。
- 应用内目录有 12 个 Whisper 权重和 2 个文字权重，命令行下载器还提供 6 个 ONNX 语音包。[所有文件的下载链接、适配范围和校验方法](models/README.md)。

## 实现与限制

四端分别使用 SwiftUI、WPF 和 Android 原生界面，共用 [C 接口](core/localscribe.h)、[whisper.cpp](https://github.com/ggml-org/whisper.cpp) 、[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) 与 [llama.cpp](https://github.com/ggml-org/llama.cpp)。只有推理权重可在听写之间复用。每次听写使用新的解码状态。服务端提供兼容 OpenAI 的文字改写接口和可在禁网容器中执行的 WAV 命令。

这个版本不自动读取附近对话，不同步录音和历史，也不提供联网问答或自动网页操作。语音识别、编辑和系统写回各有误差。四端构建成功也不能代替真机录音、权限和焦点测试，详见[验收步骤](BUILD.md#真机验收)。

## 许可

LocalScribe 自有代码和文档采用 [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE)，标识为 `LicenseRef-MITNC-1.0`。这是有使用限制的源码公开许可。请先阅读[冻结版本](https://github.com/the-shop/mitnc/blob/main/versions/MITNC-1.0/LICENSE)和本仓库的适用条款。sherpa-onnx、ONNX Runtime、Monocypher 等组件保留[原许可](licenses/)，简体中文预设使用 [OpenCC](https://github.com/BYVoid/OpenCC) 的 TSCharacters 和 TSPhrases 转换数据，取第一候选并按最长匹配处理，保留 [Apache-2.0 许可](licenses/OpenCC.txt)。Windows 音频库保留 [NAudio 许可](windows/NAudio.LICENSE.txt)。Android 内置的 [X-ASR](licenses/X-ASR.txt)、[声纹与分段模型](licenses/Voice-models.txt)和可选的 [Whisper](licenses/Whisper-weights.txt) 等权重保留上游许可。手机词库保留[数据来源和各自许可](licenses/Keyboard-words.txt)。其他模型另行下载。
