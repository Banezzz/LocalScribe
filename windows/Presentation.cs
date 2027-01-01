using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;

namespace LocalScribe;

public partial class MainWindow
{
    private string profileName => Profile switch
    {
        SpeechProfile.Fast => "极速",
        SpeechProfile.Balanced => "均衡",
        SpeechProfile.Accurate => "精准",
        _ => "经典"
    };

    private nint ThemeSetting(nint hwnd, int message, nint id, nint data, ref bool handled)
    {
        if (message == 0x001A && !closed) App.Palette(Appearance.SelectedIndex); // WM_SETTINGCHANGE
        return 0;
    }

    private void DescribeRoute()
    {
        static string Choice(ComboBox picker) => (picker.SelectedItem as ComboBoxItem)?.Content?.ToString() ?? "";
        bool hosted = EngineChoice == Editing.Hosted;
        LocationBadge.SetResourceReference(Border.BackgroundProperty, hosted ? "Risk" : "Paper");
        Badge.SetResourceReference(TextBlock.ForegroundProperty, hosted ? "Warning" : "Local");
        Badge.Text = hosted ? "本机听写 → 自托管编辑" :
            EngineChoice == Editing.Gguf ? "本机听写 + GGUF" : "仅本机听写";
        string preset = recording != null && effectivePreset >= 1 && effectivePreset <= Preset.Items.Count
            ? ((ComboBoxItem)Preset.Items[effectivePreset - 1]).Content.ToString() ?? "" : Choice(Preset);
        Route.Text = $"{profileName}   ·   {Choice(LanguagePicker)}   ·   {Choice(ModePicker)}"
            + (EngineChoice == Editing.None ? "" : $"   ·   {preset}");
    }

    private void StatusControls()
    {
        bool listening = stage == Stage.Listening;
        bool ready = stage == Stage.Ready;
        bool review = ready && pendingSpeech != null;
        bool needsSetup = ready && !review && !speechReady;
        RecordButton.SetResourceReference(BackgroundProperty, listening ? "Recording" : review ? "Risk" : "Primary");
        RecordButton.SetResourceReference(ForegroundProperty, review ? "Warning" : "OnPrimary");
        RecordButton.Content = listening ? "■  停止录音" : !ready ? "处理中…"
            : review ? "查看校对" : needsSetup ? "设置听写" : "开始录音";
        StateLabel.SetResourceReference(TextBlock.ForegroundProperty, listening ? "Live" :
            review || (ready && ReviewNotice.Visibility == Visibility.Visible) ? "Warning" : "Ink");
        // Preserve the record button's hit target when Cancel becomes available.
        CancelButton.Visibility = ready ? Visibility.Hidden : Visibility.Visible;
        Setup.Visibility = listening || LiveText.Visibility == Visibility.Visible ? Visibility.Collapsed : Visibility.Visible;
        Meter.IsIndeterminate = stage is Stage.Thinking or Stage.Checking or Stage.Stopping;
        Meter.SetResourceReference(ForegroundProperty, listening ? "Live" : "Accent");
        DescribeRoute();
    }

    private void OnLocalKey(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.Escape && stage != Stage.Ready && !cancelled)
        {
            e.Handled = true;
            Discard();
        }
        else if (e.Key == Key.F6 && RecordButton.IsEnabled && Keyboard.Modifiers == ModifierKeys.None)
        {
            e.Handled = true;
            RecordButton.Focus();
        }
    }

    private void ShowConcern(string text)
    {
        Options.IsExpanded = false;
        ReviewText.Text = text;
        ReviewNotice.Visibility = Visibility.Visible;
    }
}
