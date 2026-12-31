using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Windows;

namespace LocalScribe;

public partial class MainWindow
{
    private EntityTagHeaderValue? revision;
    private const int CipherLimit = 96 * 1024;

    private void ClearIncoming()
    {
        Incoming.Visibility = Visibility.Collapsed;
        IncomingTerms.Clear();
        IncomingStyle.Clear();
        PushButton.IsEnabled = true;
    }

    private void ForgetRevision()
    {
        revision = null;
        ClearIncoming();
    }

    private void ClearSync()
    {
        SyncAddress.Clear();
        Passphrase.Clear();
        SyncBearer.Clear();
        ForgetRevision();
    }

    private void ResetSync(object sender, RoutedEventArgs e) => ClearSync();
    private void RejectSync(object sender, RoutedEventArgs e) => ForgetRevision();

    private void AcceptSync(object sender, RoutedEventArgs e)
    {
        if (revision == null || Incoming.Visibility != Visibility.Visible) return;
        Terms.Text = IncomingTerms.Text;
        StyleNotes.Text = IncomingStyle.Text;
        ForgetRule();
        ClearIncoming();
        Message.Text = "已应用词典与风格。需要保留到下次启动时，请在偏好中保存。";
    }

    private async void Pull(object sender, RoutedEventArgs e) => await Transfer(false);
    private async void Push(object sender, RoutedEventArgs e) => await Transfer(true);

    private static Uri SyncUri(string address)
    {
        if (!Uri.TryCreate(address, UriKind.Absolute, out var uri)
            || !uri.IsWellFormedOriginalString() || uri.Host.Length == 0
            || uri.UserInfo.Length != 0 || uri.Query.Length != 0 || uri.Fragment.Length != 0
            || !uri.AbsolutePath.EndsWith("/v1/sync", StringComparison.Ordinal))
            throw new InvalidDataException("请输入完整的 /v1/sync 地址。");
        if (uri.Scheme == "https") return uri;
        if (uri.Scheme != "http" || uri.Host is not ("127.0.0.1" or "localhost" or "[::1]"))
            throw new InvalidDataException("同步仅允许 HTTPS 或本机回环 HTTP。");
        return uri.Host == "localhost" ? new UriBuilder(uri) { Host = "127.0.0.1" }.Uri : uri;
    }

    private static bool ValidCipher(string data) =>
        data.Length is > 0 and <= CipherLimit && data.All(c => c >= '!' && c <= '~');

    private async Task Transfer(bool upload)
    {
        if (stage != Stage.Ready || Incoming.Visibility == Visibility.Visible) return;
        using var cts = new CancellationTokenSource();
        var token = cts.Token;
        activeRequest = cts;
        SetStage(Stage.Thinking, upload ? "加密上传" : "下载并解密", "取消不会撤回已发送的内容。");
        Badge.Text = "自托管 · 加密同步";
        try
        {
            var uri = SyncUri(SyncAddress.Text.Trim());
            string bearer = SyncBearer.Password.Trim(), password = Passphrase.Password;
            if (bearer.Length == 0 || password.EnumerateRunes().Count() < 12 ||
                password.Contains('\0') || string.IsNullOrWhiteSpace(password) || bearer == password.Trim())
                throw new InvalidDataException("请输入同步密钥和独立的同步口令（至少 12 个字符）。");

            using var client = new HttpClient(new HttpClientHandler
            {
                AllowAutoRedirect = false, UseCookies = false, UseProxy = false
            }) { Timeout = TimeSpan.FromSeconds(30), MaxResponseContentBufferSize = CipherLimit };
            using var request = new HttpRequestMessage(upload ? HttpMethod.Put : HttpMethod.Get, uri);
            request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", bearer);
            request.Headers.CacheControl = new CacheControlHeaderValue { NoCache = true, NoStore = true };
            if (upload)
            {
                string terms = Terms.Text, style = StyleNotes.Text;
                var cipher = await Task.Run(() => Native.Seal(password, terms, style), token);
                if (!ValidCipher(cipher)) throw new InvalidDataException("密文过大或无效。");
                request.Content = new StringContent(cipher, Encoding.ASCII, "text/plain");
                if (revision == null) request.Headers.IfNoneMatch.Add(EntityTagHeaderValue.Any);
                else request.Headers.IfMatch.Add(revision);
            }

            token.ThrowIfCancellationRequested();
            using var response = await client.SendAsync(request, HttpCompletionOption.ResponseContentRead, token);
            token.ThrowIfCancellationRequested();
            if (response.StatusCode == HttpStatusCode.PreconditionFailed)
                throw new InvalidDataException("远端已有新版本。请先拉取并核对，未覆盖远端。");
            if (response.StatusCode != HttpStatusCode.OK && !(upload && response.StatusCode == HttpStatusCode.Created))
                throw new InvalidDataException($"同步失败（HTTP {(int)response.StatusCode}）。");
            var tag = response.Headers.ETag;
            if (tag == null || tag.IsWeak || !tag.Tag.StartsWith('"') || !tag.Tag.EndsWith('"'))
                throw new InvalidDataException("响应缺少有效的 ETag，请重新拉取。");

            if (!upload)
            {
                var cipher = Encoding.UTF8.GetString(await response.Content.ReadAsByteArrayAsync(token));
                if (!ValidCipher(cipher)) throw new InvalidDataException("同步密文无效。");
                var unlocked = await Task.Run(() => Native.Unseal(password, cipher), token);
                token.ThrowIfCancellationRequested();
                IncomingTerms.Text = unlocked.Terms;
                IncomingStyle.Text = unlocked.Style;
                Incoming.Visibility = Visibility.Visible;
                PushButton.IsEnabled = false;
                Incoming.BringIntoView();
            }
            revision = tag;
            SetStage(Stage.Ready, upload ? "已加密上传" : "等待核对", upload
                ? "上传完成。" : "请检查同步页下方的内容，接受后才会应用。");
        }
        catch (Exception ex)
        {
            SetStage(Stage.Ready, cancelled ? "已取消" : "同步未确认",
                ex is InvalidDataException ? ex.Message : "请先拉取核对服务端状态，再继续操作。");
        }
        finally { activeRequest = null; }
    }
}
