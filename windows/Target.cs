using Microsoft.Win32.SafeHandles;
using System.IO;
using System.Text;
using System.Runtime.InteropServices;
using System.Windows.Automation;

namespace LocalScribe;

internal sealed record Target(nint Window, nint Focus, uint Pid, long Born, int[] RuntimeId)
{
    [DllImport("user32.dll")] internal static extern bool RegisterHotKey(nint window, int id, uint modifiers, uint key);
    [DllImport("user32.dll")] internal static extern bool UnregisterHotKey(nint window, int id);
    [DllImport("user32.dll")] internal static extern short GetAsyncKeyState(int key);
    [DllImport("user32.dll")] internal static extern nint GetForegroundWindow();
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(nint window, out uint pid);
    [DllImport("kernel32.dll")] private static extern SafeProcessHandle OpenProcess(uint rights, bool inherit, uint pid);
    [DllImport("kernel32.dll")] private static extern bool GetProcessTimes(SafeProcessHandle process,
        out long created, out long exited, out long kernel, out long user);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    private static extern bool QueryFullProcessImageName(SafeProcessHandle process, uint flags, StringBuilder path, ref int size);
    [DllImport("user32.dll")] private static extern bool GetGUIThreadInfo(uint threadId, ref ThreadInfo info);
    [DllImport("user32.dll")] private static extern uint SendInput(uint count, [In] Input[] inputs, int size);

    // GUITHREADINFO and INPUT with the KEYBDINPUT union member on Windows x64.
    [StructLayout(LayoutKind.Explicit, Size = 72)]
    private struct ThreadInfo
    {
        [FieldOffset(0)] public int Size;
        [FieldOffset(4)] public uint Flags;
        [FieldOffset(8)] public nint Active;
        [FieldOffset(16)] public nint Focus;
    }

    [StructLayout(LayoutKind.Explicit, Size = 40)]
    private struct Input
    {
        [FieldOffset(0)] public uint Type;
        [FieldOffset(10)] public ushort Scan;
        [FieldOffset(12)] public uint Flags;
    }

    private static nint CurrentFocus(nint window)
    {
        var info = new ThreadInfo { Size = Marshal.SizeOf<ThreadInfo>() };
        return GetGUIThreadInfo(0, ref info) && info.Active == window && (info.Flags & 0x1E) == 0
            && GetForegroundWindow() == window ? info.Focus : 0;
    }

    private static uint Owner(nint window) =>
        GetWindowThreadProcessId(window, out uint pid) == 0 ? 0 : pid;

    private static long Created(uint pid)
    {
        using var process = OpenProcess(0x1000, false, pid); // PROCESS_QUERY_LIMITED_INFORMATION
        return !process.IsInvalid && GetProcessTimes(process, out long time, out _, out _, out _)
            ? time : 0;
    }

    // Only called on explicit opt-in. The executable path never leaves this method.
    internal static int ChoosePreset(nint window, string rules, int fallback)
    {
        uint pid = Owner(window);
        if (pid == 0 || pid == Environment.ProcessId || string.IsNullOrWhiteSpace(rules)) return fallback;
        using var process = OpenProcess(0x1000, false, pid);
        int size = 32768;
        var path = new StringBuilder(size);
        if (process.IsInvalid || !QueryFullProcessImageName(process, 0, path, ref size)
            || window != GetForegroundWindow() || Owner(window) != pid) return fallback;
        var name = Path.GetFileNameWithoutExtension(path.ToString());
        foreach (string line in rules.Split('\n'))
        {
            var pair = line.Split("=>", StringSplitOptions.TrimEntries);
            if (pair.Length == 2 && name.Equals(pair[0], StringComparison.OrdinalIgnoreCase)
                && int.TryParse(pair[1], out int preset) && preset is >= 1 and <= 7) return preset;
        }
        return fallback;
    }

    public bool StillActive() => CurrentFocus(Window) == Focus && Owner(Window) == Pid;

    public static Target? Capture(nint window)
    {
        try
        {
            var focus = CurrentFocus(window);
            uint pid = Owner(window);
            if (window == 0 || focus == 0 || pid == 0 || pid == Environment.ProcessId) return null;
            long created = Created(pid);
            if (created == 0) return null;
            var item = AutomationElement.FocusedElement;
            if (item == null || item.Current.ProcessId != pid
                || item.Current.ControlType != ControlType.Edit
                || item.GetCurrentPropertyValue(AutomationElement.IsPasswordProperty, true) is not false
                || item.GetCurrentPropertyValue(ValuePattern.IsReadOnlyProperty, true) is not false
                || !item.Current.HasKeyboardFocus || !item.Current.IsEnabled) return null;
            var id = item.GetRuntimeId();
            if (id == null || id.Length == 0 || CurrentFocus(window) != focus) return null;
            return new Target(window, focus, pid, created, id);
        }
        catch { return null; }
    }

    public bool Insert(string text)
    {
        // Never synthesize Enter, Tab or other commands, including in multi-line lists.
        if (text.Length is 0 or > 8192 || text.Any(char.IsControl) || !StillActive()) return false;
        var inputs = new Input[text.Length * 2];
        for (int i = 0; i < text.Length; i++)
        {
            inputs[i * 2] = new Input { Type = 1, Scan = text[i], Flags = 4 };
            inputs[i * 2 + 1] = new Input { Type = 1, Scan = text[i], Flags = 6 };
        }
        var active = Capture(Window);
        if (active == null || active.Window != Window || active.Focus != Focus || active.Pid != Pid || active.Born != Born
            || !active.RuntimeId.SequenceEqual(RuntimeId)) return false;
        foreach (var key in new[] { 0x10, 0x11, 0x12, 0x5B, 0x5C })
            if (GetAsyncKeyState(key) < 0) return false;
        return StillActive() && SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<Input>()) == inputs.Length;
    }
}
