using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;

namespace LocalScribe;

internal static class HostedWriter
{
    internal static Uri Validate(string address, string model)
    {
        if (!Uri.TryCreate(address, UriKind.Absolute, out var uri)
            || !uri.IsWellFormedOriginalString() || uri.Host.Length == 0
            || uri.UserInfo.Length != 0 || uri.Query.Length != 0 || uri.Fragment.Length != 0
            || !uri.AbsolutePath.EndsWith("/v1/chat/completions", StringComparison.Ordinal))
            throw new InvalidDataException("请输入完整的 /v1/chat/completions 地址，不含账号、查询参数或片段。");

        if (uri.Scheme != Uri.UriSchemeHttps)
        {
            if (uri.Scheme != Uri.UriSchemeHttp || uri.Host is not ("127.0.0.1" or "localhost" or "[::1]"))
                throw new InvalidDataException("自托管服务需要 HTTPS，仅本机回环地址允许 HTTP。");
            if (uri.Host == "localhost") uri = new UriBuilder(uri) { Host = "127.0.0.1" }.Uri;
        }

        if (string.IsNullOrWhiteSpace(model) || model.Any(char.IsControl))
            throw new InvalidDataException("请填写自托管模型名。");
        return uri;
    }

    internal static async Task<string> Run(string address, string model, string bearer,
        string text, string command, CancellationToken token)
    {
        token.ThrowIfCancellationRequested();
        var uri = Validate(address, model);
        try
        {
            using var client = new HttpClient(new HttpClientHandler
            {
                AllowAutoRedirect = false,
                UseCookies = false,
                UseProxy = false
            })
            {
                Timeout = TimeSpan.FromSeconds(30),
                MaxResponseContentBufferSize = 256 * 1024
            };
            var body = JsonSerializer.Serialize(new
            {
                model,
                messages = new[] {
                    new { role = "system", content = command },
                    new { role = "user", content = text }
                },
                temperature = 0,
                stream = false
            });
            using var request = new HttpRequestMessage(HttpMethod.Post, uri)
            {
                Content = new StringContent(body, Encoding.UTF8, "application/json")
            };
            if (bearer.Length != 0)
                request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", bearer);
            token.ThrowIfCancellationRequested();
            using var response = await client.SendAsync(request, HttpCompletionOption.ResponseContentRead, token);
            response.EnsureSuccessStatusCode();
            using var json = JsonDocument.Parse(await response.Content.ReadAsByteArrayAsync(token));
            var choice = json.RootElement.GetProperty("choices")[0];
            if (choice.TryGetProperty("finish_reason", out var reason) && reason.GetString() != "stop")
                throw new InvalidDataException();
            var value = choice.GetProperty("message").GetProperty("content").GetString();
            if (string.IsNullOrWhiteSpace(value)) throw new InvalidDataException();
            token.ThrowIfCancellationRequested();
            return value.Trim();
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { throw; }
        catch (Exception)
        {
            // Do not surface exception text, headers or a server's response body.
            throw new InvalidDataException("自托管请求失败、超时或返回内容不完整。请检查地址、认证和模型。");
        }
    }
}
