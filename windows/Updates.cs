using System.Diagnostics;
using System.Net.Http;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Windows;

namespace LocalScribe;

public partial class MainWindow
{
    private const string ReleasePage = "https://github.com/Banezzz/LocalScribe/releases";
    private CancellationTokenSource? releaseCheck;

    private void AutoChanged(object sender, RoutedEventArgs e)
    {
        if (AutoCheck.IsChecked != true) releaseCheck?.Cancel();
        else CheckUpdates(sender, e);
    }

    private async void CheckUpdates(object sender, RoutedEventArgs e)
    {
        if (releaseCheck != null || closed) return;
        using var cts = new CancellationTokenSource();
        releaseCheck = cts;
        UpdateLabel.Text = "正在查询 GitHub…";
        try
        {
            using var client = new HttpClient(new HttpClientHandler
            {
                AllowAutoRedirect = false, UseCookies = false, UseProxy = false
            }) { Timeout = TimeSpan.FromSeconds(15), MaxResponseContentBufferSize = 2 * 1024 * 1024 };
            client.DefaultRequestHeaders.UserAgent.ParseAdd("LocalScribe/0.3.0");
            var bytes = await client.GetByteArrayAsync(
                "https://api.github.com/repos/Banezzz/LocalScribe/releases?per_page=30", cts.Token);
            using var data = JsonDocument.Parse(bytes);
            var newest = new Version(0, 3, 0);
            string label = "最近 30 条发布中未发现新版本。";
            foreach (var item in data.RootElement.EnumerateArray())
            {
                if (item.GetProperty("draft").GetBoolean()) continue;
                string tag = item.GetProperty("tag_name").GetString() ?? "";
                var match = Regex.Match(tag, @"^v?(\d+\.\d+\.\d+)(?:-[A-Za-z0-9.-]+)?$");
                if (!match.Success || !Version.TryParse(match.Groups[1].Value, out var version)
                    || version <= newest) continue;
                newest = version;
                label = "可用更新 " + tag + (item.GetProperty("prerelease").GetBoolean() ? "（预览版）" : "");
            }
            UpdateLabel.Text = label;
        }
        catch { UpdateLabel.Text = cts.IsCancellationRequested ? "已停止检查。" : "暂时无法访问 GitHub。"; }
        finally { releaseCheck = null; }
    }

    private void ReleaseNotes(object sender, RoutedEventArgs e)
    {
        try { Process.Start(new ProcessStartInfo(ReleasePage) { UseShellExecute = true }); }
        catch { UpdateLabel.Text = "无法启动浏览器，请访问 GitHub 的 Banezzz/LocalScribe 发布页。"; }
    }
}
