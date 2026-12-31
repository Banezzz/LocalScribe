using System.Runtime.InteropServices;
using System.IO;

namespace LocalScribe;

internal static class Native
{
    private const string Library = "localscribe.dll";

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_package_kind([MarshalAs(UnmanagedType.LPUTF8Str)] string file, int verify);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_stream_open_dual([MarshalAs(UnmanagedType.LPUTF8Str)] string preview,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string verifier, [MarshalAs(UnmanagedType.LPUTF8Str)] string language,
        int mode, [MarshalAs(UnmanagedType.LPUTF8Str)] string dictionary, out nint state);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_stream_review(nint stream, out nint original);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_seal([MarshalAs(UnmanagedType.LPUTF8Str)] string password,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string terms, [MarshalAs(UnmanagedType.LPUTF8Str)] string style, out nint cipher);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_unseal([MarshalAs(UnmanagedType.LPUTF8Str)] string password,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string cipher, out nint terms, out nint style);

    public static string Seal(string password, string terms, string style)
    {
        int status = ls_seal(password, terms, style, out var output);
        return Check(status, output);
    }

    public static (string Terms, string Style) Unseal(string password, string cipher)
    {
        int status = ls_unseal(password, cipher, out var terms, out var style);
        try
        {
            if (status != 0 || terms == 0 || style == 0)
                throw new InvalidDataException("解密失败，请检查同步口令及服务内容。");
            return (Marshal.PtrToStringUTF8(terms)!, Marshal.PtrToStringUTF8(style)!);
        }
        finally
        {
            if (terms != 0) ls_free(terms);
            if (style != 0) ls_free(style);
        }
    }

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_style([MarshalAs(UnmanagedType.LPUTF8Str)] string instruction,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string style, out nint result);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_correction([MarshalAs(UnmanagedType.LPUTF8Str)] string before,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string after, out nint result);

    public static string Styled(string instruction, string style)
    {
        if (style.Length == 0) return instruction;
        if (style.Contains('\0') || System.Text.Encoding.UTF8.GetByteCount(style) > 512)
            throw new InvalidDataException("风格指令最多 512 个 UTF-8 字节。");
        int status = ls_style(instruction, style, out var output);
        return Check(status, output);
    }

    public static string? Correction(string before, string after)
    {
        int status = ls_correction(before, after, out var output);
        return status == 0 && output == 0 ? null : Check(status, output);
    }

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_stream_open([MarshalAs(UnmanagedType.LPUTF8Str)] string model,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string language, int mode,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string dictionary, out nint state);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_stream_feed(nint state, [In] float[]? data, int count, int final, out nint result);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern void ls_stream_close(nint state);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_cache_directory([MarshalAs(UnmanagedType.LPUTF8Str)] string path);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern void ls_set_acceleration(int enabled);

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
    private static extern void ls_set_warm(int enabled);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_snippet([MarshalAs(UnmanagedType.LPUTF8Str)] string dictionary,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string transcript, out nint result);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_review([MarshalAs(UnmanagedType.LPUTF8Str)] string source,
        [MarshalAs(UnmanagedType.LPUTF8Str)] string candidate);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern int ls_simplify([MarshalAs(UnmanagedType.LPUTF8Str)] string text, out nint result);

    [DllImport(Library, CallingConvention = CallingConvention.Cdecl)]
    [DefaultDllImportSearchPaths(DllImportSearchPath.AssemblyDirectory | DllImportSearchPath.System32)]
    private static extern void ls_free(nint result);

    public static void SetWarm(bool enabled) => ls_set_warm(enabled ? 1 : 0);

    public static bool IsLocal(string path, string extension)
    {
        try
        {
            if (path.Length < 4 || path[1] != ':' || path[2] != '\\'
                || path[2..].Contains(':') || path.Contains('/') || !Path.IsPathFullyQualified(path)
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

    public static bool IsSpeech(string path) => IsLocal(path, ".bin") || IsLocal(path, ".lsasr");

    public static int PackageKind(string path, bool verify)
    {
        if (!IsSpeech(path)) throw new InvalidDataException("模型不可用，请重新选择本机 .bin 或 .lsasr 文件。");
        int kind = ls_package_kind(path, verify ? 1 : 0);
        if (kind < 0 || kind > 6) throw new InvalidDataException("模型不受支持或文件校验失败。");
        return kind;
    }

    public static nint Open(SpeechInput input, string terms, bool gpu)
    {
        // Recheck the selected slot headers after restoring paths or replacing a file.
        var primary = SpeechModels.Slot(PackageKind(input.Model, false));
        if (primary != (input.UsesX ? SpeechSlot.Preview : SpeechSlot.Classic))
            throw new InvalidDataException("语音模型类型已变化，请重新导入。");
        if (input.Verifies && SpeechModels.Slot(PackageKind(input.Verifier, false)) !=
            (input.Profile == SpeechProfile.Balanced ? SpeechSlot.Small : SpeechSlot.Large))
            throw new InvalidDataException("校对模型类型已变化，请重新导入。");
        if (ls_cache_directory(LocalSettings.ModelCache()) != 0)
            throw new InvalidDataException("无法打开本机模型缓存目录。");
        ls_set_acceleration(gpu ? 1 : 0);
        nint state;
        int status = input.UsesX
            ? ls_stream_open_dual(input.Model, input.Verifier, input.Language, input.Mode, terms, out state)
            : ls_stream_open(input.Model, input.Language, input.Mode, terms, out state);
        if (status != 0 || state == 0)
        {
            if (state != 0) ls_stream_close(state);
            throw new InvalidDataException(status switch
            {
                4 => "当前语言与模型不匹配。",
                6 => "当前版本未包含此语音引擎。",
                _ => "无法打开语音模型，请检查文件、内存或加速选项。"
            });
        }
        return state;
    }

    public static string? Feed(nint stream, float[] samples, int length, bool final)
    {
        int status = ls_stream_feed(stream, length == 0 ? null : samples, length, final ? 1 : 0, out var output);
        return status == 0 && !final && output == 0 ? null : Check(status, output);
    }

    public static SpeechResult Inspect(nint stream, string final)
    {
        int flags = ls_stream_review(stream, out var initial);
        try
        {
            return new SpeechResult(final, Marshal.PtrToStringUTF8(initial) ?? "", flags);
        }
        finally { if (initial != 0) ls_free(initial); }
    }

    public static void Close(nint stream) => ls_stream_close(stream);

    public static string? Snippet(string dictionary, string transcript)
    {
        if (dictionary.Contains('\0') || transcript.Contains('\0'))
            throw new InvalidDataException("词典或原文中有无效字符，未继续处理。");
        int status = ls_snippet(dictionary, transcript, out var output);
        return status == 0 && output == 0 ? null : Check(status, output);
    }

    public static string? Review(string source, string candidate)
    {
        if (candidate.Contains('\0')) return "无效字符";
        int flags = ls_review(source, candidate);
        return flags == 0 ? null : DescribeChanges(flags);
    }

    public static string DescribeChanges(int flags)
    {
        List<string> reasons = [];
        if ((flags & 1) != 0) reasons.Add("数字、时间或金额");
        if ((flags & 2) != 0) reasons.Add("否定或方向词");
        if ((flags & 4) != 0) reasons.Add("链接或邮箱");
        if ((flags & 8) != 0) reasons.Add("空内容");
        if ((flags & 16) != 0) reasons.Add("校对未完成，已保留 X-ASR 原稿");
        if ((flags & 32) != 0) reasons.Add("英文缩写");
        if ((flags & 64) != 0) reasons.Add("语段长度");
        if ((flags & ~127) != 0) reasons.Add("其他变化");
        return string.Join(" / ", reasons);
    }

    public static string Simplify(string text)
    {
        var code = ls_simplify(text, out var output);
        return Check(code, output);
    }

    public static string Instruction(int preset, string custom)
    {
        var code = ls_instruction(preset, custom, out var output);
        return Check(code, output);
    }

    public static string Rewrite(string model, string text, string instruction)
    {
        if (!IsLocal(model, ".gguf")) throw new InvalidDataException("请选择本机的 .gguf 模型文件。");
        var code = ls_rewrite(model, text, instruction, out var output);
        return Check(code, output);
    }
}
