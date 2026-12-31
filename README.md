# LocalScribe

按一下录音，再按一下停止。LocalScribe 在设备上识别语音，按你选的预设整理文字，再写回原来的输入框。你可以只用语音模型，也可以再配一个本地或自托管的指令模型。

**0.1 预览版** · [模型下载](models/README.md) · [各端构建](BUILD.md) · [自部署](server/README.md) · [隐私边界](PRIVACY.md) · [MITNC-1.0](LICENSE)

![macOS 听写工作区](docs/studio.png)

## 开始听写

1. 在主应用的模型目录中下载多语言 **Whisper Base Q5**，约 60 MB。也可以从本机导入可信的 whisper.cpp `.bin`。首次使用只需要语音模型。
2. 选择自动识别或指定语言，授权麦克风。点一下开始录音，再点停止。一次最多 120 秒，转录在停止后进行。
3. 如需自动优化，选择带聊天模板的 GGUF 指令模型，建议先试 **Qwen2.5 1.5B Q4**。也可以明确选择[自托管服务](server/README.md)。按下停止后会先转录，再自动运行选定预设。
4. 先用一段不敏感的中文试录，检查日期、数字、否定词和专有名词，再决定是否打开桌面自动写回。小模型有时会改错或漏掉信息。

| 平台 | 如何输入 | 当前边界 |
| --- | --- | --- |
| macOS 14+ | 菜单栏或 ⌃⌥Space 切换，⌃⌥D 按住说话，⌃⌥Esc 取消 | 写回默认关闭。开启后需授权辅助功能。⌃⌥E 只在本机 LLM 模式下按口述指令编辑可写选区 |
| Windows x64 | Ctrl+Shift+F8 切换，F9 配合同样的修饰键按住说话，F7 配合同样的修饰键取消 | 显式开启后只向可确认的原编辑控件输入单行文字。多行和无法确认的目标留在窗口里 |
| iOS 17+ | 添加 LocalScribe 键盘，在主 App 开启限时会话，回到输入框点开始、停止 | 键盘语音需要完全访问和主 App 麦克风会话。会话为 3 分钟，届时会取消在途任务。密码框和禁用第三方键盘的 App 不可用 |
| Android 8+ arm64 | 启用 LocalScribe 输入法，切换到语音键盘，点开始、停止 | Offline 版无联网权限。Connect 版可选择自托管。两版都可从浏览器下载并导入模型 |

## 表达方式

- 不用 LLM 时可选原文、轻度清理、分句列表或 Whisper 译英。个人词典每行一个词，也可用 `Git Hub=>GitHub` 指定替换。原文模式跳过词典。
- 七套 LLM 预设包括自然整理、精简表达、工作邮件、行动清单、译成英语、译成简体中文和自定义指令。
- 主应用可编辑草稿。Apple 端还可在草稿非空时点「口述编辑」，例如说“把这段话改成给同事的简短邮件”。
- 目录收录 12 个语音权重和 2 个文字权重。[所有文件的下载链接、适配范围和校验方法](models/README.md)。

## 实现与限制

四端分别使用 SwiftUI、WPF 和 Android 原生界面，共用 [C 接口](core/localscribe.h)、[whisper.cpp](https://github.com/ggml-org/whisper.cpp) 与 [llama.cpp](https://github.com/ggml-org/llama.cpp)。只有推理权重可在听写之间复用。每次听写使用新的解码状态。服务端提供兼容 OpenAI 的文字改写接口和可在禁网容器中执行的 WAV 命令。

这个版本没有跨设备同步、自动读取附近对话、后台学习个人风格、联网问答或自动网页操作。语音识别、编辑和系统写回各有误差。四端构建成功也不能代替真机录音、权限和焦点测试，详见[验收步骤](BUILD.md#真机验收)。

## 许可

LocalScribe 自有代码和文档采用 [MIT + NO CLAUDE License (MITNC-1.0)](LICENSE)，标识为 `LicenseRef-MITNC-1.0`。这是有使用限制的源码公开许可。请先阅读[冻结版本](https://github.com/the-shop/mitnc/blob/main/versions/MITNC-1.0/LICENSE)和本仓库的适用条款。上游组件保留[原许可](licenses/)，简体中文预设使用 [OpenCC](https://github.com/BYVoid/OpenCC) 的 TSCharacters 和 TSPhrases 转换数据，取第一候选并按最长匹配处理，保留 [Apache-2.0 许可](licenses/OpenCC.txt)。Windows 音频库保留 [NAudio 许可](windows/NAudio.LICENSE.txt)。模型单独分发，使用和再分发请遵循各模型作者的条款。
