# Android 发布候选签名

[Sign Android release candidates](../.github/workflows/sign-android.yml) 仅接受在 `Banezzz/LocalScribe` 上手动选择 `main` 的运行。工作流仅构建一个离线 Release APK，验签后保留供人工核对。应用名为 LocalScribe 输入法，包名为 `org.localscribe.keyboard`，版本为 `0.10.0-preview.1`（versionCode 10），支持 Android 8.0 及以上的 arm64-v8a 设备。它不会创建 GitHub Release、提交应用商店、生成签名密钥或修改仓库内容。

## 一次性配置

在 GitHub 仓库的 Settings → Environments 中配置 `android-release`。将部署分支限制为 `main`，建议指定发布审核人。请用已有的正式应用签名证书，确保签名与已分发版本一致。将下列四个值作为该环境的 Secrets，构建任务无需读取。

| 名称 | 用途 |
| --- | --- |
| `LS_ANDROID_KEYSTORE_BASE64` | 现有 Android Keystore 的标准 Base64 内容，单行 |
| `LS_ANDROID_STORE_PASSWORD` | Keystore 密码 |
| `LS_ANDROID_ALIAS` | 应用签名密钥的别名 |
| `LS_ANDROID_KEY_PASSWORD` | 对应密钥的密码 |

同一环境还需设置 `LS_ANDROID_CERT_SHA256`。使用从可信签名证书独立取得的 SHA-256 指纹，允许大小写、空白和冒号。环境 Variable 优先，也支持同名 Secret。请只配置其中一处。这里需要证书指纹，APK 文件的 SHA-256 另见产物清单。

## 手动运行与核对

1. 在 Actions 中打开 **Sign Android release candidates**，选择 **Run workflow** 和 **main**。记录该运行的完整 commit SHA。
2. 首个任务不接触发布密钥。它从该提交构建一个未签名 APK，运行单元测试，转换真实 X160 并验证结果，核对模型、词库和原生库，然后保留一天临时 artifact。
3. 在受保护的签名环境中核对运行对应的提交，再按已配置的审核流程放行。第二个任务使用新的 GitHub 托管 runner，按上游 artifact ID 取得同次运行的唯一 APK，核对文件摘要、应用标识、16 KiB 对齐、原生库及权限。若远端 main 已前进，请在最新 main 上重新运行。
4. 签名步骤将已有 Keystore 临时还原至 runner 私有目录，用 Android Build Tools 35.0.0 的 `apksigner` 签名，退出时清除临时文件。随后 APK 须验签通过，且唯一的签名证书须匹配预期指纹。
5. 下载 `signed-android-<完整 SHA>-<运行次数>`，七天内有效。核对 `SOURCE_COMMIT` 与记录的提交，再在解压目录执行下列命令。仅使用经过核对的已签名文件进行后续人工发布。

```bash
shasum -a 256 -c SHA256SUMS
```

`LocalScribe-keyboard-arm64.apk` 仅需录音权限，无 `INTERNET` 权限。词库、三个模型和原生库均压缩打包。键盘首次查询时将 `mobile.lex` 展开至私有代码缓存，按包内 `mobile.lex.sha256` 校验后只读映射。原生库安装时解压，检查每个 ELF 的 LOAD 段支持 16 KiB 页。预览和签名产物的体积上限为 210,000,000 字节。

## 模型与离线行为

- 首启时从 APK 流式解压已组装好的 `x-asr-160.lsasr`，核验长度、SHA-256 和模型类型后安装。此模型准备时请预留约 190 MB 可用空间。首启不会覆盖用户已导入的语音模型。可在「模型」中选择 X-ASR 160 ms，点「从安装包恢复」离线替换实时模型。Whisper Base Q5 等其他语音模型与本机 GGUF 仍可在「模型」中选文件导入。
- 内置 speaker 和 segment，录入声纹即可使用「只听我」。新录入默认跳过重叠语音。双人分离可在「偏好」中点「浏览器下载」，由外部浏览器从 Hugging Face 下载约 90.9 MB 的 `model.int8.onnx`，再返回选择本机文件。应用按 [voice.json](../models/voice.json) 校验长度与 SHA-256，成功后原子替换，勾选后启用。旧版已启用分离的用户保留该选择，文件缺失或损坏时停止受保护的听写，可重新导入或手动关闭分离。
- 应用没有内置联网下载、遥测或同步开关。自建服务适配源码保留在 `android/reference/`，不参与 APK 构建。

## 本机打包

在仓库根目录使用 JDK 17、Gradle 8.11.1、SDK 35、NDK 27.2.12479018、CMake 3.22.1。准备脚本在 `android/.gradle/offline-models/` 生成并校验 `x-asr-160.lsasr`、`speaker.onnx` 和 `segment.onnx`。原始 `x160.tar.bz2` 留给 Java 导入回归测试，不打入 APK。可用 `python3 -B models/voice.py --android --check` 离线复核三个成品。以下命令在没有签名配置时生成未签名发布包。

```bash
python3 -B models/voice.py --android
gradle -p android --no-daemon assembleRelease
python3 -B tests/android_packages.py --release
```

产物位于 `android/build/outputs/apk/release/`。若在可信本机通过 Gradle 直接签名，使用路径变量 `LS_ANDROID_KEYSTORE` 指向已有 Keystore 文件，并同时提供上述两个密码变量及别名变量。不要把本机路径变量填成 Base64 内容，也不要把密钥文件或密码提交到仓库。

## 0.10 起的固定预览签名

CI 编译预览包使用隔离的测试签名。公开预览由维护者在受信 Mac 上使用专用的本机钥匙串身份重新签署。公钥证书指纹固定在 [preview-certificate.sha256](preview-certificate.sha256)，和每个 APK 自身的校验值不同。日常签名不会生成或替换身份。私钥不进入源码、GitHub Actions 或发布包。

`tools/preview_sign.swift` 只在本地执行。准备 JDK 17 和 Android Build Tools 35.0.0，设置 JAVA_HOME 和 ANDROID_HOME。对已核实来源及 SHA 的 CI 产物签名。假定当前目录下已有 `build/preview-sign` 和输入文件 `build/LocalScribe-preview.apk`，输出目录已创建且不存在同名 APK。

```bash
pin=$(cat android/preview-certificate.sha256)
src=build/LocalScribe-preview.apk
dst=build/clients/LocalScribe-Android-arm64.apk
build/preview-sign sign "$src" "$dst" "$pin"
```

可用 `swiftc tools/preview_sign.swift -o build/preview-sign` 编译工具。用 `fingerprint` 检查本机证书。签名工具找不到原钥匙串项或指纹不符时会中止。更换设备或丢失钥匙串会影响后续覆盖升级，切勿用另一把密钥静默替换。预览渠道与受保护的正式签名流程分开。
