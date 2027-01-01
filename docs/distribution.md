# 更新与发行

应用内版本检查默认关闭。开启后，Mac、Windows 和 iOS 查询此公开仓库的 GitHub Releases，按数字比较版本及预览序号，提供手动下载入口。此请求不带语音、草稿、词典和自托管凭据。Android 0.8 只提供一个无联网权限的 APK，请在浏览器中查看[发布页](https://github.com/Banezzz/LocalScribe/releases)。

## 桌面正式版的受管更新

[受管更新工具](../tools/managed_update.py) 独立于应用内检查。适合将部署脚本设为桌面启动入口的用户。每次启动检查正式发布包，核对下载长度、GitHub 文件摘要、本机平台签名及事先信任的发行者。新版安装在用户目录 `.localscribe/releases` 的独立版本目录，旧版保留。使用 `--launch` 时只启动通过复核的版本。若网络或升级失败，会尝试重新核对并启动此前已安装的受管正式版。

初次使用前，请从独立可信渠道核实 Apple Team ID 或 Windows 证书完整 Subject，将其配置到启动环境中的 `LS_PUBLISHER`。不要从未核验的下载包里直接提取身份作为信任依据。需要 Python 3.10+。

```bash
test -n "$LS_PUBLISHER" &&
python3 tools/managed_update.py --publisher "$LS_PUBLISHER" --launch
```

Windows 可用以下 PowerShell 命令。

```powershell
if (!$env:LS_PUBLISHER) { throw 'Set LS_PUBLISHER first' }
$cmd = @('tools/managed_update.py','--publisher')
$cmd += @($env:LS_PUBLISHER,'--launch')
python @cmd
```

此通道只认正式标签和指定签名包，预览版、无签名版本、签名不匹配或没有摘要的下载均不会自动安装。目前没有经过发行签名的正式包，因此只能验证选择规则和拒绝路径。手机不绕过系统安装或商店签名流程。

## 维护者

- [macOS Developer ID、公证和 iOS Archive](../apple/RELEASE.md)
- [Windows Artifact Signing](../windows/RELEASE.md)
- [Android 发行签名](../android/RELEASE.md)

三个签名工作流仅允许手动从 main 触发。它们不会自动创建发行版或上架商店。发布前先检查相同提交的 CI 和实机表现，再使用对应的受保护环境。正式发布需将包内版本改为正式版本。Mac 正式资产名为 `LocalScribe-notarized.zip`，Windows 为 `LocalScribe-windows-x64-<完整提交号>.zip`。
