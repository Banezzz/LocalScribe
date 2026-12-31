# Android 发布候选签名

[Sign Android release candidates](../.github/workflows/sign-android.yml) 仅接受在 `Banezzz/LocalScribe` 上手动选择 `main` 的运行。工作流构建 arm64-v8a 的 Offline、Connected 两个 Release APK，验签后保留供人工核对。它不会创建 GitHub Release、提交应用商店、生成签名密钥或修改仓库内容。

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
2. 首个任务不接触发布密钥。它从该提交构建两个未签名 APK，核对打包的模型清单，并保留一天临时 artifact。
3. 在受保护的签名环境中核对运行对应的提交，再按已配置的审核流程放行。第二个任务使用新的 GitHub 托管 runner，按上游 artifact ID 取得同次运行的两个 APK，核对文件摘要、16 KiB 对齐、原生库及权限。若远端 main 已前进，请在最新 main 上重新运行。
4. 签名步骤将已有 Keystore 临时还原至 runner 私有目录，用 Android Build Tools 35.0.0 的 `apksigner` 分别签名，退出时清除临时文件。随后两个 APK 都须验签通过，且各自唯一的签名证书须匹配预期指纹。
5. 下载 `signed-android-<完整 SHA>-<运行次数>`，七天内有效。核对 `SOURCE_COMMIT` 与记录的提交，再在解压目录执行下列命令。仅使用经过核对的已签名文件进行后续人工发布。

```bash
shasum -a 256 -c SHA256SUMS
```

两款 APK 都应包含 `liblocalscribe.so`、`libsherpa-onnx-c-api.so`、`libonnxruntime.so` 和录音权限。`LocalScribe-offline-arm64.apk` 不申请网络权限，`LocalScribe-connected-arm64.apk` 包含网络权限。

## 本机打包

在仓库根目录使用 JDK 17、Gradle 8.11.1、SDK 35、NDK 27.2.12479018、CMake 3.22.1。以下命令在没有签名配置时生成未签名发布包。

```bash
gradle -p android --no-daemon assembleOfflineRelease
gradle -p android --no-daemon assembleConnectedRelease
```

产物位于 `android/build/outputs/apk/offline/release/` 和 `android/build/outputs/apk/connected/release/`。若在可信本机通过 Gradle 直接签名，使用路径变量 `LS_ANDROID_KEYSTORE` 指向已有 Keystore 文件，并同时提供上述两个密码变量及别名变量。不要把本机路径变量填成 Base64 内容，也不要把密钥文件或密码提交到仓库。
