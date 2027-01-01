# Apple 发布说明

版本号和 build 号分别在 `apple/Mac/Info.plist`、`apple/project.yml` 中维护。预览包把 `LSReleaseVersion` 设成实际标签去掉 v 后的值，例如 `0.3.0-preview.2`。正式包改成 `0.3.0`。同一版本的正式版排在所有预览版之后。

## macOS 签名与公证

仓库管理员应先为 GitHub Environment `apple-release` 设置仅允许 main 部署、受信审批人和以下专用 secrets。不要把它们存入源码、构建目录或普通 PR 环境。

| 名称 | 用途 |
| --- | --- |
| APPLE_CERTIFICATE_P12_BASE64 | 包含私钥的 Developer ID Application 证书包，Base64 编码 |
| APPLE_CERTIFICATE_PASSWORD | 证书包口令 |
| APPLE_TEAM_ID | 证书所属团队 ID |
| APPLE_NOTARY_KEY_BASE64 | App Store Connect 团队 API 私钥文件的 Base64 编码 |
| APPLE_NOTARY_KEY_ID | API Key ID |
| APPLE_NOTARY_ISSUER_ID | 团队 Issuer ID |

检查 main 最新提交和构建依赖后，在 Actions 中选择 **Sign and notarize LocalScribe for macOS**，手动从 main 运行。签名前会复核提交。证书导入临时钥匙串。流程依次签名三个动态库和主 App，启用 Hardened Runtime 和音频输入权限，将软件包提交 Apple 公证，再装订并验证票据。签名材料只在临时目录使用，最终仅保留验证后的 ZIP 工件 7 天。缺少凭据、公证失败或签名校验失败时不产生发布包。

下载工件并解压外层包装，核对日志中的 SHA-256。请在另一台 Mac 验证首次打开、麦克风和辅助功能授权、离线听写。此流程不会发布 GitHub Release。

## iOS 真机与 TestFlight

使用完整 Xcode、XcodeGen 和 CMake。先在 Apple Developer 为同一团队注册主应用 ID、追加 `.keyboard` 的扩展 ID，以及 `group.` 加主应用 ID 的 App Group。两个目标均需启用该组。为开发和分发准备两套匹配的签名描述文件，在 Xcode 登录团队，确保本机持有相应证书。

在仓库根执行以下命令生成工程。

```bash
bash apple/build-ios.sh iphoneos
open apple/LocalScribe.xcodeproj
```

为两个 target 选择同一团队，配置项目级 LS_BUNDLE 与 LS_GROUP。重新生成项目会覆盖本地工程设置。连接真机后运行 LocalScribe，授权麦克风，安装键盘并允许完全访问。验证限时会话、两次点按、切换输入框后丢弃和锁屏关闭。

正式归档前在 App Store Connect 创建对应应用记录，确认版本号、隐私声明和加密出口申报。先在终端环境设置 APPLE_TEAM_ID、LS_BUNDLE 和未使用的正整数 LS_BUILD_NUMBER，再执行以下命令。

```bash
bash apple/release/archive-ios.sh
```

脚本生成不透明图标，重新构建、检查签名与两个 App Group，再按 App Store Connect 分发方式导出到 `build/ios-构建号/export/`。不会自动上传。若缺少签名材料，先在 Xcode 完成配置。使用 Transporter 手动选择导出的 IPA，验证并上传，经处理后在 TestFlight 分配测试组。归档、描述文件和导出日志勿提交到仓库。

## 四端预览中的 iOS 构建

真机 IPA 包含 `Payload/LocalScribe.app` 及其键盘扩展，使用 iphoneos SDK 针对 arm64 构建，未携带个人证书或描述文件，不能直接装到 iPhone。自行签名时请按上面的 Xcode 步骤为两个目标配置团队、Bundle ID 与共享 App Group。它们需要属于同一套配置，单独签主程序无法完成键盘听写。

在装有 Xcode 及 iOS 17+ Simulator 的 Apple Silicon Mac 上，先在 Simulator 中启动一台 iPhone。以下命令从下载目录安装模拟器版并打开。

```bash
cd ~/Downloads
sim=LocalScribe-iOS-Simulator-arm64.zip
trial=$(mktemp -d)
ditto -x -k "$sim" "$trial" &&
xcrun simctl install booted "$trial/LocalScribe.app" &&
xcrun simctl launch booted org.localscribe.mobile
```

要复现两个包，分别从干净检出运行 `bash apple/release/preview-ios.sh iphoneos` 或 `bash apple/release/preview-ios.sh iphonesimulator`。模拟器版用于试用界面和键盘，真实麦克风与后台切换仍须在 iPhone 上测试。
