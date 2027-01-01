using Microsoft.Win32;
using System.IO;
using System.Windows;
using System.Windows.Controls;

namespace LocalScribe;

public partial class MainWindow
{
    private SpeechModels speech = new();
    private ModelEntry? starter;
    private bool speechReady;

    private void InstallStarter(object sender, RoutedEventArgs e)
    {
        if (starter == null || stage != Stage.Ready) return;
        CatalogPicker.SelectedItem = starter;
        InstallModel(sender, e);
    }

    private void ReadyToDictate()
    {
        RefreshSpeech();
        if (pendingSpeech != null) return;
        Tabs.SelectedIndex = 0;
        try { _ = SelectedInput(); }
        catch (InvalidDataException ex) { Message.Text = ex.Message; return; }
        Message.Text = "模型已就绪。点击开始录音，再点一次停止。";
        if (IsActive) RecordButton.Focus();
    }

    private void OpenHardware(object sender, RoutedEventArgs e)
    {
        const string url = "https://github.com/Banezzz/LocalScribe/blob/main/docs/hardware.md";
        try { System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(url) { UseShellExecute = true }); }
        catch { Message.Text = "无法启动浏览器，请在项目的 docs/hardware.md 查看硬件建议。"; }
    }
    private SpeechProfile Profile => (SpeechProfile)SpeechPicker.SelectedIndex;

    private void RestoreSpeech(Preferences prefs)
    {
        static string Local(string path) => Native.IsSpeech(path) ? path : "";
        speech = new SpeechModels(Local(prefs.SpeechModel), Local(prefs.XModel), Local(prefs.SmallVerifier),
            Local(prefs.LargeVerifier), prefs.XKind);
        if (Enum.IsDefined(prefs.Profile)) SpeechPicker.SelectedIndex = (int)prefs.Profile;
    }

    private SpeechInput SelectedInput()
    {
        var language = (string)((ComboBoxItem)LanguagePicker.SelectedItem).Tag;
        var input = speech.Select(Profile, language, ModePicker.SelectedIndex);
        if (!Native.IsSpeech(input.Model))
            throw new InvalidDataException(input.UsesX ? "X-ASR 文件不可用，请重新导入。" : "经典模型不可用，请重新导入。");
        if (input.Verifies && !Native.IsSpeech(input.Verifier))
            throw new InvalidDataException("校对文件不可用，请重新导入，或主动选择极速模式。");
        return input;
    }

    private void RefreshSpeech()
    {
        static string Label(string path) => string.IsNullOrEmpty(path) ? "未导入" : Path.GetFileName(path);
        string xName = speech.PreviewKind switch { 3 => "X 160 ms", 4 => "X 480 ms", _ => "X-ASR" };
        SlotsLabel.Text = $"经典　{Label(speech.Classic)}\n{xName}　{Label(speech.Preview)}\n" +
            $"Qwen3-ASR 0.6B　{Label(speech.Small)}\nQwen3-ASR 1.7B　{Label(speech.Large)}";
        bool hasClassic = Native.IsSpeech(speech.Classic);
        bool hasPreview = Native.IsSpeech(speech.Preview);
        bool hasSmall = Native.IsSpeech(speech.Small);
        bool hasLarge = Native.IsSpeech(speech.Large);
        string[] labels = ["经典", "极速", "均衡", "精准"];
        bool[] available = [hasClassic, hasPreview, hasPreview && hasSmall, hasPreview && hasLarge];
        for (int i = 0; i < labels.Length; i++)
        {
            var item = (ListBoxItem)SpeechPicker.Items[i];
            item.Content = available[i] ? labels[i] : $"{labels[i]} +";
            item.ToolTip = available[i] ? "模型已安装" : "尚缺模型，选择后可查看所需文件";
        }
        bool firstRun = !hasClassic && !hasPreview
            && pendingSpeech == null && original.Length == 0 && Editor.Text.Length == 0;
        Welcome.Visibility = firstRun ? Visibility.Visible : Visibility.Collapsed;
        DraftPane.Visibility = firstRun ? Visibility.Collapsed : Visibility.Visible;
        speechReady = false;
        try
        {
            var input = SelectedInput();
            ModelLabel.Text = Profile switch
            {
                SpeechProfile.Fast => $"{xName} · 建议可用 0.8 GB",
                SpeechProfile.Balanced => $"{xName} + Qwen3-ASR 0.6B · 建议可用 3 GB",
                SpeechProfile.Accurate => $"{xName} + Qwen3-ASR 1.7B · 建议可用 4.5 GB",
                _ => Label(input.Model)
            };
            speechReady = true;
            if (stage == Stage.Ready && pendingSpeech == null) StateLabel.Text = "准备就绪";
        }
        catch (InvalidDataException ex)
        {
            ModelLabel.Text = !hasPreview && Profile == SpeechProfile.Balanced && !hasSmall
                ? "需要 X-ASR 和 Qwen3-ASR 0.6B"
                : !hasPreview && Profile == SpeechProfile.Accurate && !hasLarge
                    ? "需要 X-ASR 和 Qwen3-ASR 1.7B" : ex.Message;
            if (stage == Stage.Ready && pendingSpeech == null)
            {
                StateLabel.Text = firstRun ? "首次使用 · 设置语音模型" : "请检查听写设置";
            }
        }
        ModelLabel.SetResourceReference(TextBlock.ForegroundProperty, speechReady ? "Muted" : "Warning");
        ModelLabel.ToolTip = ModelLabel.Text;
        ModelTip.Text = Profile switch
        {
            SpeechProfile.Fast => "极速 · 适合中英即时输入。导入 X-ASR，建议可用内存 0.8 GB。",
            SpeechProfile.Balanced => "均衡 · 中英文实时预览和二次识别。需 X-ASR 与 Qwen3-ASR 0.6B，建议可用 3 GB。",
            SpeechProfile.Accurate => "精准 · 适合术语与复杂口述。需 X-ASR 与 Qwen3-ASR 1.7B，建议可用 4.5 GB。",
            _ => "经典 · 多语言可用 Whisper，按需选择大小。中文轻量听写也可导入 Paraformer。"
        };
        if (stage == Stage.Ready) StatusControls();
    }

    private async void ImportSpeech(object sender, RoutedEventArgs e)
    {
        if (stage != Stage.Ready) return;
        var dialog = new OpenFileDialog
        {
            Filter = "本机语音模型|*.bin;*.lsasr",
            Multiselect = true, CheckFileExists = true, AddToRecent = false
        };
        if (dialog.ShowDialog(this) != true || stage != Stage.Ready) return;

        string[] paths = dialog.FileNames;
        using var request = new CancellationTokenSource();
        activeRequest = request;
        SetStage(Stage.Checking, "校验本机语音模型", "只读取本机文件，请稍候。");
        try
        {
            var next = speech;
            var changed = new HashSet<SpeechSlot>();
            foreach (var path in paths)
            {
                Message.Text = $"校验 {changed.Count + 1} / {paths.Length} · {Path.GetFileName(path)}";
                int kind = await Task.Run(() => Native.PackageKind(path, true), request.Token);
                request.Token.ThrowIfCancellationRequested();
                if (!changed.Add(SpeechModels.Slot(kind)))
                    throw new InvalidDataException("同一种模型一次只能选一个。X-ASR 160 ms 和 480 ms 请选择其一。");
                next = next.Import(kind, path);
            }

            // Commit a batch only once all requested packages have passed verification.
            speech = next;
            if (Profile == SpeechProfile.Classic && speech.Classic.Length == 0 && changed.Contains(SpeechSlot.Preview))
                SpeechPicker.SelectedIndex = (int)SpeechProfile.Fast;
            SetStage(Stage.Ready, "已导入", $"已校验 {paths.Length} 个文件。");
            ReadyToDictate();
        }
        catch (Exception ex)
        {
            SetStage(Stage.Ready, cancelled ? "已取消" : "导入失败", cancelled ? "原模型配置不变。"
                : ex is InvalidDataException ? ex.Message : "请检查文件和本机引擎版本。原模型配置不变。");
        }
        finally { activeRequest = null; }
    }
}
