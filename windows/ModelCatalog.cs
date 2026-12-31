using System.IO;
using System.Net;
using System.Net.Http;
using System.Security.Cryptography;
using System.Text.Json;

namespace LocalScribe;

internal sealed record ModelEntry(string Id, string Kind, string Name, string Note,
    string Filename, long Bytes, string Sha256, string Url)
{
    public string Label => $"{(Kind == "speech" ? "听写" : "编辑")}   ·   {Name}   ·   {Bytes / 1e6:F1} MB   ·   {Note}";
}

internal static class ModelCatalog
{
    internal static ModelEntry[] Read()
    {
        using var stream = typeof(ModelCatalog).Assembly.GetManifestResourceStream("LocalScribe.Catalog")
            ?? throw new InvalidDataException();
        return JsonSerializer.Deserialize<ModelEntry[]>(stream, new JsonSerializerOptions(JsonSerializerDefaults.Web))
            ?? throw new InvalidDataException();
    }

    private static async Task<HttpResponseMessage> Fetch(HttpClient client, Uri uri, CancellationToken token)
    {
        // Hugging Face may redirect blob requests to its CDN. Keep every hop HTTPS
        // and use a separate unauthenticated client, never the writing service.
        for (int hop = 0; hop < 6; hop++)
        {
            string host = uri.IdnHost;
            if (uri.Scheme != Uri.UriSchemeHttps || !uri.IsDefaultPort || uri.UserInfo.Length != 0
                || !(host == "huggingface.co" || host.EndsWith(".huggingface.co", StringComparison.Ordinal)
                    || host.EndsWith(".hf.co", StringComparison.Ordinal)))
                throw new HttpRequestException();

            var response = await client.GetAsync(uri, HttpCompletionOption.ResponseHeadersRead, token);
            if (response.StatusCode == HttpStatusCode.OK) return response;
            using (response)
            {
                if ((int)response.StatusCode is not (301 or 302 or 303 or 307 or 308)
                    || response.Headers.Location is not Uri location) throw new HttpRequestException();
                uri = new Uri(uri, location);
            }
        }
        throw new HttpRequestException();
    }

    internal static async Task<string> Install(ModelEntry item, IProgress<int> progress, CancellationToken token)
    {
        string extension = item.Kind switch
        {
            "speech" => ".bin",
            "editor" => ".gguf",
            _ => throw new InvalidDataException()
        };
        if (item.Bytes <= 0 || Path.GetFileName(item.Filename) != item.Filename
            || Path.GetExtension(item.Filename) != extension || item.Filename.Contains(':'))
            throw new InvalidDataException();

        var root = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        if (!Path.IsPathFullyQualified(root) || root.StartsWith(@"\\")
            || new DriveInfo(root[..1]).DriveType != DriveType.Fixed)
            throw new IOException();
        var directory = Path.Combine(root, "LocalScribe", "Models");
        for (var dir = new DirectoryInfo(directory); dir != null; dir = dir.Parent)
            if (dir.Exists && dir.Attributes.HasFlag(FileAttributes.ReparsePoint)) throw new IOException();
        Directory.CreateDirectory(directory);
        var path = Path.Combine(directory, item.Filename);
        if (File.Exists(path))
        {
            if (!Native.IsLocal(path, extension)) throw new IOException();
            await using var saved = File.OpenRead(path);
            if (saved.Length == item.Bytes && Matches(item, await SHA256.HashDataAsync(saved, token)))
                return path;
            throw new InvalidDataException("现有同名文件校验失败。请先移走该文件，再重试。");
        }

        using var client = new HttpClient(new HttpClientHandler
        {
            AllowAutoRedirect = false,
            UseCookies = false,
            UseProxy = false,
            UseDefaultCredentials = false
        });
        using var response = await Fetch(client, new Uri(item.Url), token);
        if (response.Content.Headers.ContentLength is long announced && announced != item.Bytes)
            throw new InvalidDataException("服务端返回的文件长度与清单不一致。");

        await using var stream = await response.Content.ReadAsStreamAsync(token);
        using var hash = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        var temporary = Path.Combine(directory, Path.GetRandomFileName() + ".part");
        bool created = false;
        try
        {
            await using (var output = new FileStream(temporary, FileMode.CreateNew,
                FileAccess.Write, FileShare.None, 65536, FileOptions.Asynchronous))
            {
                created = true;
                var buffer = new byte[131072];
                long total = 0;
                int percent = 0;
                while (true)
                {
                    int count = await stream.ReadAsync(buffer.AsMemory(), token);
                    if (count == 0) break;
                    total += count;
                    if (total > item.Bytes) throw new InvalidDataException("下载文件超出清单长度。");
                    hash.AppendData(buffer, 0, count);
                    await output.WriteAsync(buffer.AsMemory(0, count), token);
                    int next = (int)(total * 100 / item.Bytes);
                    if (next != percent) progress.Report(percent = next);
                }
                if (total != item.Bytes || !Matches(item, hash.GetHashAndReset()))
                    throw new InvalidDataException("模型长度或 SHA-256 校验失败，未启用。");
            }
            token.ThrowIfCancellationRequested();
            File.Move(temporary, path, overwrite: false);
            created = false;
            return path;
        }
        finally { if (created) File.Delete(temporary); }
    }

    private static bool Matches(ModelEntry item, byte[] hash) =>
        Convert.ToHexString(hash).Equals(item.Sha256, StringComparison.OrdinalIgnoreCase);
}
