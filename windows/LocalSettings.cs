using System.IO;
using System.Text.Json;

namespace LocalScribe;

// Keep these allowlists independent. No endpoint, credentials, instruction,
// recording, result, external application identity or consent belongs here.
internal sealed record Preferences(string Language, int Mode, int Preset, string SpeechModel,
    string EditorModel, bool UseLocalEditor, bool KeepWarm, bool Gpu = false, string[]? Shortcuts = null, bool CheckReleases = false,
    string XModel = "", int XKind = 0, string SmallVerifier = "", string LargeVerifier = "",
    SpeechProfile Profile = SpeechProfile.Classic, int Appearance = 0);
internal sealed record Vocabulary(string Terms, string Rules, string Style = "");

internal static class LocalSettings
{
    private static string DirectoryPath()
    {
        var root = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        if (!Path.IsPathFullyQualified(root) || root.StartsWith(@"\\")
            || new DriveInfo(root[..1]).DriveType != DriveType.Fixed)
            throw new IOException();
        var directory = Path.Combine(root, "LocalScribe");
        for (var dir = new DirectoryInfo(directory); dir != null; dir = dir.Parent)
            if (dir.Exists && dir.Attributes.HasFlag(FileAttributes.ReparsePoint)) throw new IOException();
        Directory.CreateDirectory(directory);
        return directory;
    }

    internal static string ModelCache()
    {
        string cache = Path.Combine(DirectoryPath(), "Cache");
        var info = Directory.CreateDirectory(cache);
        if (info.Attributes.HasFlag(FileAttributes.ReparsePoint)) throw new IOException();
        return cache;
    }

    private static string Location<T>()
    {
        string file = Path.Combine(DirectoryPath(), typeof(T).Name + ".json");
        if (File.Exists(file) && !Native.IsLocal(file, ".json")) throw new IOException();
        return file;
    }

    private static T? Read<T>() where T : class
    {
        string file = Location<T>();
        if (!File.Exists(file)) return null;
        using var input = File.OpenRead(file);
        return JsonSerializer.Deserialize<T>(input);
    }

    private static void Write<T>(T data)
    {
        string file = Location<T>();
        string tmp = file + "." + Guid.NewGuid().ToString("N") + ".part";
        try
        {
            using (var output = new FileStream(tmp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                JsonSerializer.Serialize(output, data);
            File.Move(tmp, file, overwrite: true);
        }
        finally { File.Delete(tmp); }
    }

    internal static Preferences? GetPreferences() => Read<Preferences>();
    internal static Vocabulary? GetVocabulary() => Read<Vocabulary>();
    internal static void SavePreferences(Preferences data) => Write(data);
    internal static void SaveVocabulary(Vocabulary data) => Write(data);
    internal static void DeleteVocabulary() => File.Delete(Location<Vocabulary>());
}
