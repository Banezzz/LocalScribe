# 构建与验证

以下操作从仓库根目录执行。构建脚本会下载固定版本的原生依赖，实际听写可完全断网。除 Android 外请使用 CMake 3.22 或更高版本。Android 0.10 只构建一个离线应用，随包提供中英文听写和声纹筛选。其他平台的构建产物不含语音权重。先查[四端平台要求和每个语音模型的最低配置](docs/hardware.md)。[下载模型](models/README.md)或手动导入自己的权重。

## macOS 14+

安装 Command Line Tools、Swift 和 CMake。脚本构建当前架构，CI 目标为 Apple Silicon。

```bash
bash apple/build-mac.sh
```

应用在 `build/mac/LocalScribe.app`。本地脚本使用 ad hoc 签名，不包含 Developer ID 签名和公证。普通转录只需麦克风。全局写回和选区编辑还需授予 LocalScribe 辅助功能权限。

## Windows x64

使用 Visual Studio 2022 或更高版本的 C++ 桌面工具及 ClangCL 支持、Windows SDK 和 .NET 8 SDK。在 Developer PowerShell 中执行。

```powershell
cmake -S . -B build -A x64 -T ClangCL -DLS_TESTS=ON
cmake --build build --config Release --target contract
ctest --test-dir build -C Release --output-on-failure
$project = "windows/LocalScribe.Windows.csproj"
$argsList = @("-c","Release","-r","win-x64")
$argsList += @("--self-contained","true","-o","build/windows")
dotnet publish $project @argsList
Copy-Item build/Release/localscribe.dll build/windows/
Copy-Item build/Release/sherpa-onnx-c-api.dll build/windows/
Copy-Item build/Release/onnxruntime*.dll build/windows/
Copy-Item LICENSE build/windows/
Copy-Item licenses build/windows/ -Recurse
```

启动 `build/windows/LocalScribe.Windows.exe`。把整个目录一起分发。运行时需要匹配的 Visual C++ 运行库。

## 手机打字词库

两个移动端的正常构建使用仓库自带的 `keyboard/mobile.lex`。更新词表、复现和验证的步骤见[手机输入法](docs/typing.md)。运行 `bash tests/keyboard.sh` 会验证真实词库、缩小的边界样例以及 macOS 上的 Swift 选词逻辑。

## Android

使用 JDK 17、Gradle 8.11.1 和 Android SDK。确保 `ANDROID_HOME` 已配置。

```bash
parts=('platforms;android-35' 'build-tools;35.0.0')
parts+=('ndk;27.2.12479018' 'cmake;3.22.1')
sdkmanager "${parts[@]}"
python3 -B models/voice.py --android
python3 -B models/voice.py --android --check
gradle -p android --no-daemon assembleDebug
```

调试包位于 `android/build/outputs/apk/debug/`。打字无需麦克风。第一次听写前在主应用等待模型校验并授权。模型准备脚本将经核验的构建输入放在 `android/.gradle/offline-models/`，只有 X-ASR 160 ms、声纹比对、说话人分段三份权重会进入 APK。

### Android 优化预览包

准备好上述 SDK 后，以下命令构建一个不可调试的 arm64 预览包，使用测试签名和优化的原生推理代码。保留 X-ASR 原始压缩包作真实导入测试输入。

```bash
python3 -B models/voice.py --android
src="$PWD/android/.gradle/offline-models"
export LS_X160_ARCHIVE="$src/x160.tar.bz2"
export LS_X160_OUTPUT="$src/verified-x160.lsasr"
build=(gradle -p android --no-daemon)
"${build[@]}" assemblePreview testPreviewUnitTest
python3 -B tests/android_packages.py --x160 "$LS_X160_OUTPUT"
```

产物在 `android/build/outputs/apk/preview/`。CI 核验 APK 数量、体积、签名、应用 ID、无联网权限、原生库的 16 KiB 页兼容性、词库与模型校验值，并比较 Android 真实导入与预组装权重。使用见 [Android 指南](docs/android.md)，发行签名走[独立流程](android/RELEASE.md)。

## iOS 17+

使用完整 Xcode、CMake 和 XcodeGen。真机版和 Apple Silicon 模拟器版分别执行对应的构建命令。

```bash
bash apple/build-ios.sh iphoneos
```

```bash
bash apple/build-ios.sh iphonesimulator
```

用 Xcode 打开生成的 `apple/LocalScribe.xcodeproj`，选择 LocalScribe scheme。真机需为主 App 和 ScribeKeyboard 选择相同的签名团队，将 `LS_BUNDLE` 改为自己的唯一标识，配置相同的 App Group，名称与 `LS_GROUP` 一致。修改 `apple/project.yml` 后重新生成项目。CI 同时生成未签名真机 IPA 和 Apple Silicon 模拟器 ZIP，分别检查主应用与扩展。[iOS 预览和签名](apple/RELEASE.md)

在系统设置的「通用 → 键盘 → 键盘」里添加 LocalScribe。语音模式开启完全访问后，在主应用的「键盘」页点「开启 3 分钟会话」，切到原应用并选择键盘。键盘可用时点开始，录完点停止。会话关闭后，需要重新在主应用开启。

## 核心与服务

```bash
cmake -S . -B build -DLS_TESTS=ON -DCMAKE_BUILD_TYPE=Release
cmake --build build --target contract --parallel 4
ctest --test-dir build --output-on-failure
python3 -B -m unittest discover -s server -p 'test_*.py'
```

macOS 单配置构建可用以下方式核验真实音频和自托管请求。Linux 将库后缀改为 `.so`。测试使用上游公开英文样本和虚构文本，服务仅绑定随机本机端口。

```bash
python3 models/download.py tiny-q5_1 qwen-1.5b
export LS_LIBRARY="$PWD/build/liblocalscribe.dylib"
export LS_MODEL_DIR="$PWD/server/models"
export LS_GGUF=qwen2.5-1.5b-instruct-q4_k_m.gguf
sample=build/_deps/whisper_source-src/samples/jfk.wav
check=(python3 tests/speech.py "$LS_LIBRARY")
check+=("$LS_MODEL_DIR/ggml-tiny-q5_1.bin" "$sample")
"${check[@]}" "$LS_MODEL_DIR/$LS_GGUF"
python3 -B tests/hosted.py
```

## 流式语音与校对

沿用上文的 `LS_LIBRARY`、`LS_MODEL_DIR` 和 `sample`。测试会创建一个损坏的同尺寸临时文件，检查取消、静音、异常校对拦截和真实推理。另可按[复现说明](docs/hardware.md#实测条件与复现)测峰值和延迟。

```bash
python3 models/download.py x-asr-160 qwen3-asr-0.6b
testcmd=(python3 -B tests/dual.py "$LS_LIBRARY")
testcmd+=("$LS_MODEL_DIR/x-asr-160.lsasr" "$sample")
"${testcmd[@]}" "$LS_MODEL_DIR/qwen3-asr-0.6b.lsasr"
```

## 连续听写耗时

沿用上述本机模型和单配置库。准备一段没有敏感内容的单声道 16 kHz 16 位 PCM WAV。脚本默认运行 6 轮，单独记录第一次和后 5 次中位数，输出耗时和字节数，不打印文本。测量包括语音识别和本地编辑，不包括麦克风交接、界面和系统写回。

```bash
python3 models/download.py base-q5_1
bench=(python3 tests/latency.py "$LS_LIBRARY")
bench+=("$LS_MODEL_DIR/ggml-base-q5_1.bin")
bench+=("$LS_MODEL_DIR/$LS_GGUF" sample.wav)
"${bench[@]}"
"${bench[@]}" --memory-saver
```

## 真机验收

- 下载模型后断开网络。先只转录，再启用本地整理，录入“会议改到下午三点，预算没有变化”。确认不会在断网时切到外部服务，并核对数字、否定词。
- 权限拒绝、无语音、取消录音、推理过程中切换目标时检查是否有意外写入。切换目标后不要向新窗口重试。避免使用真实凭据测试。
- 在普通输入框快速交替输入 `nh`、`nihao`，每组按空格，确认各写入一次「你好」。输入一半换框，不应显示或写入上个框的候选。再检查九键、英文纠错、网址、数字、退格和表情。
- 手机在普通输入框点录音、点停止，确认结果只插入一次。再测试系统中断、锁屏、密码框及键盘切换。iOS 加测待机会话倒计时、超时关闭、无完全访问时普通键入。
- 自托管模式用合成文本检查服务端只接收指令和文字。断开服务或使用无效凭据时检查失败提示和无法自动写回的行为。
- 设置整句快捷短语。单独说触发词时检查服务端没有请求，再把触发词放在完整句子中确认不会误展开。
- 检查改写后的预算、会议时间和否定词。出现差异时应暂停自动写入。手机上先比较原文与建议，再测试切换输入框、取消和等待 30 秒后的丢弃。
- 选两个应用分别指定预设，先检查关闭应用匹配时两者都沿用当前选项，再打开匹配，确认本地模式不会切到自托管。重启后核对已保存规则和本次运行授权的区别。

## 流式模式验收

- 在无模型状态下完成轻量模型安装或离线导入。只装 X-ASR，选择极速。停后试着切到缺校对包的均衡，确认能看到缺失文件提示，已有经典权重不变。
- 导入 Qwen3-ASR 后，录入含时间、缩写和否定词的例句。对比冷启动、连续两次启动、讲话中断和处理时取消。核对时必须能看到初稿，危险差异不能自动写入或发送给自托管服务。
- 在手机上检查不足内存、低存储、待核对期间切换目标、再次开始、超时和取消。在最小窗口、横竖屏和大字号下确认录音、停止、放弃、核对选择可触达。记录型号、系统版本、选择的权重、冷启动和停止耗时。
- 在 Windows 上运行 `pwsh -File windows/CheckSpeech.ps1`，在 Mac 上运行 `bash tests/check-apple.sh`。自动化无法代替真实录音、系统回填与焦点检查。

## 其他验收项

- 录音期间等待两次文本预览，停止后检查仅写入一次。再试取消、切窗、超过分段长度的连续讲话以及预览关闭状态。Mac 可测试暂停再恢复。Apple 和 Android 主应用、Windows 上限 30 分钟，手机键盘 120 秒，iOS 键盘会话总时限 3 分钟。
- 使用两个有冲突的桌面快捷键验证回退，录音条不应抢走原输入焦点。主应用里试着把“Git Hub”改成“GitHub”，检查学习、撤销、禁用后不再学习。
- 更新检测默认关闭。用两台设备做[加密配置同步](docs/sync.md)，验证独立口令和旧 ETag 冲突。分别阅读[发行说明](docs/distribution.md)和[中文评测方法](docs/benchmarks.md)。
- Windows 如需 GPU，在上文 CMake 配置步骤加入 `-DGGML_VULKAN=ON`。需要本机 Vulkan SDK、兼容驱动和运行库。默认 Windows 构建没有捆绑该运行库。Apple 的 Metal 和 Core ML 可分别用 `-DGGML_METAL=OFF` 和 `-DWHISPER_COREML=OFF` 关闭。
