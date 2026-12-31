using System.Runtime.InteropServices;
using System.Windows.Automation;

namespace LocalScribe;

internal sealed record Target(nint Window, nint Focus, int[] RuntimeId)
{
    [DllImport("user32.dll")] internal static extern bool RegisterHotKey(nint window, int id, uint modifiers, uint key);
    [DllImport("user32.dll")] internal static extern bool UnregisterHotKey(nint window, int id);
    [DllImport("user32.dll")] internal static extern short GetAsyncKeyState(int key);
    [DllImport("user32.dll")] private static extern nint GetForegroundWindow();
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

    public bool StillActive() => CurrentFocus(Window) == Focus;

    public static Target? Capture()
    {
        try
        {
            var window = GetForegroundWindow();
            var focus = CurrentFocus(window);
            if (window == 0 || focus == 0) return null;
            var item = AutomationElement.FocusedElement;
            if (item == null || item.Current.ProcessId == Environment.ProcessId
                || item.Current.ControlType != ControlType.Edit
                || item.GetCurrentPropertyValue(AutomationElement.IsPasswordProperty, true) is not false
                || item.GetCurrentPropertyValue(ValuePattern.IsReadOnlyProperty, true) is not false
                || !item.Current.HasKeyboardFocus || !item.Current.IsEnabled) return null;
            var id = item.GetRuntimeId();
            if (id == null || id.Length == 0 || CurrentFocus(window) != focus) return null;
            return new Target(window, focus, id);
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
        var active = Capture();
        if (active == null || active.Window != Window || active.Focus != Focus
            || !active.RuntimeId.SequenceEqual(RuntimeId)) return false;
        foreach (var key in new[] { 0x10, 0x11, 0x12, 0x5B, 0x5C })
            if (GetAsyncKeyState(key) < 0) return false;
        return StillActive() && SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<Input>()) == inputs.Length;
    }
}
