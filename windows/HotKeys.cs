using System.Windows;
using System.Windows.Input;

namespace LocalScribe;

public partial class MainWindow
{
    private static readonly string[] Defaults = ["Ctrl+Shift+F8", "Ctrl+Shift+F9", "Ctrl+Shift+F7"];
    private string[] shortcuts = Defaults;
    private readonly bool[] bound = new bool[3];
    private int holdVirtualKey;

    private static (uint Modifiers, int Key) Parse(string text)
    {
        if (new KeyGestureConverter().ConvertFromInvariantString(text) is not KeyGesture gesture
            || gesture.Modifiers == ModifierKeys.None || gesture.Key is Key.None or Key.F12)
            throw new FormatException();
        int vk = KeyInterop.VirtualKeyFromKey(gesture.Key);
        if (vk is < 1 or > 255) throw new FormatException();
        return ((uint)gesture.Modifiers | 0x4000u, vk); // MOD_NOREPEAT
    }

    private void Unregister()
    {
        for (int i = 0; i < bound.Length; i++)
            if (bound[i])
            {
                Target.UnregisterHotKey(handle, i + 1);
                bound[i] = false;
            }
    }

    private bool Bind(string[] bindings, bool allowPartial)
    {
        try
        {
            if (bindings.Length != 3) return false;
            var parsed = bindings.Select(Parse).ToArray();
            if (parsed.Distinct().Count() != 3) return false;
            Unregister();
            for (int i = 0; i < parsed.Length; i++)
            {
                var (modifiers, key) = parsed[i];
                bound[i] = Target.RegisterHotKey(handle, i + 1, modifiers, (uint)key);
                if (!allowPartial && !bound[i]) return false;
            }
            shortcuts = bindings;
            holdVirtualKey = parsed[1].Key;
            ToggleKeys.Text = bindings[0];
            HoldKeys.Text = bindings[1];
            CancelKeys.Text = bindings[2];
            string Label(int i) => bound[i] ? bindings[i] : $"{bindings[i]}（冲突）";
            KeysLabel.Text = $"切换 {Label(0)}    ·    按住 {Label(1)}    ·    取消 {Label(2)}";
            return true;
        }
        catch (Exception) { return false; }
    }

    private void SetBindings(string[] requested)
    {
        if (Bind(requested, false))
            Message.Text = "已更新全局快捷键。";
        else
        {
            Bind(shortcuts, true);
            Message.Text = "组合冲突或无效，已恢复原设置。请检查标有冲突的快捷键。";
        }
    }

    private void ApplyKeys(object sender, RoutedEventArgs e) =>
        SetBindings([ToggleKeys.Text.Trim(), HoldKeys.Text.Trim(), CancelKeys.Text.Trim()]);

    private void ResetKeys(object sender, RoutedEventArgs e) => SetBindings(Defaults);
}
