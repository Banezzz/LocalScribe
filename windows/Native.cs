using System.Runtime.InteropServices;
using System.IO;

namespace LocalScribe;

internal static class Native
{
    private const string Library = "localscribe.dll";

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_transcribe(
        [MarshalAs(UnmanagedType.LPUTF8Str)] string path, [In] float[] pcm, int count,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string language, int mode,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string dictionary, out nint result);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_instruction(
        int preset, [MarshalAs(UnmanagedType.LPUTF8Str)] string custom, out nint result);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_rewrite(
        [MarshalAs(UnmanagedType.LPUTF8Str)] string path,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string text,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string instruction, out nint result);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_simplify([MarshalAs(UnmanagedType.LPUTF8Str)] string text, out nint result);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern void ls_free(nint result);

    public static bool IsLocal(string path, string extension)
    {
        try
        {
            if (path.Length < 4 || path[1] != ':' || !Path.IsPathFullyQualified(path)
                || !path.EndsWith(extension, StringComparison.OrdinalIgnoreCase)
                || new DriveInfo(path[..1]).DriveType != DriveType.Fixed) return false;
            var current = path[..3];
            foreach (var child in path[3..].Split('\\'))
            {
                current = Path.Combine(current, child);
                var flags = File.GetAttributes(current);
                if ((flags & (FileAttributes.Offline | FileAttributes.ReparsePoint)) != 0) return false;
            }
            return File.Exists(path);
        }
        catch { return false; }
    }

    private static string Check(int status, nint result)
    {
        try
        {
            if (status != 0 || result == 0) throw new InvalidDataException(status switch
            {
                1 => "请检查输入格式和长度。",
                2 => "模型加载失败，请检查模型格式和可用内存。",
                3 => "未检测到有效语音。",
                4 => "当前模型不支持该语言，请换用多语言模型。",
                6 => "当前版本未包含本地写作引擎。",
                _ => "本机推理失败，请检查模型和内存。"
            });
            var value = Marshal.PtrToStringUTF8(result);
            if (string.IsNullOrWhiteSpace(value)) throw new InvalidDataException("未生成有效文字。");
            return value;
        }
        finally { if (result != 0) ls_free(result); }
    }

    public static string Dictate(string model, float[] data, int length, string language, int mode, string terms)
    {
        if (!IsLocal(model, ".bin")) throw new InvalidDataException("请选择本机的 .bin 模型文件。");
        var code = ls_transcribe(model, data, length, language, mode, terms, out var output);
        return Check(code, output);
    }

    public static string Simplify(string text)
    {
        var code = ls_simplify(text, out var output);
        return Check(code, output);
    }

    public static string Instruction(int preset, string custom)
    {
        var code = ls_instruction(preset, preset == 7 ? custom : "", out var output);
        return Check(code, output);
    }

    public static string Rewrite(string model, string text, string instruction)
    {
        if (!IsLocal(model, ".gguf")) throw new InvalidDataException("请选择本机的 .gguf 模型文件。");
        var code = ls_rewrite(model, text, instruction, out var output);
        return Check(code, output);
    }
}
