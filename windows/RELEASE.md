# Windows x64 签名包

[Sign Windows package](../.github/workflows/sign-windows.yml) 供维护者手动生成候选发布包。普通构建无需 Azure 凭据。签名工作流没有自动发布权限，也不把证书私钥写入 GitHub。

## 一次性配置

在 GitHub 仓库中准备专用 environment `windows-release`。将部署来源限定为 `main`，启用发布审批并核对待运行提交。环境分支限制很重要，OIDC 的 environment 主题本身不包含分支名。

在 Microsoft Entra 为发布身份配置 [GitHub OIDC 联合凭据](https://github.com/Azure/login#login-with-openid-connect-oidc-recommended)。发行方为 `https://token.actions.githubusercontent.com`，主题为 `repo:Banezzz/LocalScribe:environment:windows-release`，受众为 `api://AzureADTokenExchange`。将该身份的签名权限限制在指定的公开信任证书配置上，参见 [Artifact Signing](https://github.com/Azure/artifact-signing-action)。工作流不创建 Azure 资源，也不修改任何仓库保护。

在该 environment 中配置下列 GitHub secrets。无需上传 PFX、导出私钥或创建长期客户端密码。

| 名称 | 用途 |
| --- | --- |
| `AZURE_CLIENT_ID` | 联合身份的应用程序 ID |
| `AZURE_TENANT_ID` | Microsoft Entra 租户 ID |
| `AZURE_SUBSCRIPTION_ID` | Azure 订阅 ID |
| `WINDOWS_SIGNING_ENDPOINT` | Artifact Signing 账户所在区域的 HTTPS 服务地址 |
| `WINDOWS_SIGNING_ACCOUNT` | 签名账户名称 |
| `WINDOWS_SIGNING_PROFILE` | 公开信任证书配置名称 |
| `WINDOWS_SIGNING_SUBJECT` | 已独立核对的完整发布者证书 Subject，格式和大小写须与 Windows 的 `SignerCertificate.Subject` 一致 |

## 生成与验收

1. 在最新 `main` 检查源码、构建依赖和版本。Windows 更新检查使用 `LocalScribe.Windows.csproj` 的 `Version`。预览包使用 `0.3.0-preview.1` 这类版本，正式包改为 `0.3.0`。编号按数字比较，同版本正式包高于预览包。
2. 在 GitHub Actions 中选择 **Sign Windows package → Run workflow → main**。工作流按触发时的完整 SHA 检出，在构建前、签名前及上传前核对实时 `main`。分支前进后，请从新的 `main` 重新发起。
3. 流程先执行版本比较检查、原生构建和测试，再发布自包含的 .NET 8 x64 包。仅对 `LocalScribe.Windows.exe`、`LocalScribe.Windows.dll` 和 `localscribe.dll` 使用 SHA-256 Authenticode 签名和 RFC 3161 时间戳。包内的 sherpa-onnx、ONNX Runtime 和 .NET 等第三方文件保留其原始状态。
4. 工作流使用 Windows SDK SignTool 和 `Get-AuthenticodeSignature` 核对信任链、时间戳和发布者。任一步骤失败都会阻止包上传。成功后可在本次运行的 **Artifacts** 下载 `Windows-x64-signed-<SHA>`，保留 7 天。
5. 解开 Actions 外层归档，核对内部 ZIP 的 SHA-256 与构建日志一致。解压内部 ZIP 后检查三个文件的数字签名和时间戳，并在 Windows 上复测麦克风、热键、离线转录和写回。ZIP 仅是分发容器，签名覆盖上述三个程序文件。确认通过后另行发布。
