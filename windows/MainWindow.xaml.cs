using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Threading;
using Microsoft.Win32;
using NAudio.Wave;

namespace LocalScribe;

public partial class MainWindow : Window
{
    private enum Stage { Ready, Listening, Stopping, Thinking, Installing, Checking }
    private enum Editing { None, Gguf, Hosted }
    private Editing EngineChoice => (Editing)Engine.SelectedIndex;
    private Stage stage;
    private string original = "";
    private int effectivePreset;
    private CancellationTokenSource? activeRequest;
    private readonly DispatcherTimer timer = new() { Interval = TimeSpan.FromMilliseconds(60) };
    private readonly Stopwatch time = new();
    private readonly Stopwatch completion = new();
    private string writer = "";
    private Target? target;
    private nint handle;
    private bool holding, cancelled, closed;
    private RecordingBar? overlay;
    private WaveInEvent? recorder;
    private Recording? recording;

    public MainWindow()
    {
        InitializeComponent();
        DraftList.ItemsSource = shelf.Items;
        DraftList.SelectionChanged += (_, _) => PreviewSelection();
        Keep.Checked += KeepChanged;
        Keep.Unchecked += KeepChanged;
        Editor.SelectionChanged += (_, _) => UpdateActions();
        Editor.TextChanged += DraftChanged;
        UpdateActions();
        UpdateLabel.Text = $"当前版本 {Installed}";
        try
        {
            var entries = ModelCatalog.Read();
            CatalogPicker.ItemsSource = entries;
            starter = entries.FirstOrDefault(x => x.Id == "base-q5_1" && x.Kind == "speech");
            CatalogPicker.SelectedItem = starter ?? entries.First();
        }
        catch
        {
            InstallButton.IsEnabled = false;
            Message.Text = "模型清单无法读取，请直接选择本地模型。";
        }
        StarterButton.IsEnabled = starter != null;
        LoadSettings();
        App.Palette(Appearance.SelectedIndex);
        Appearance.SelectionChanged += (_, _) => App.Palette(Appearance.SelectedIndex);
        PreviewKeyDown += OnLocalKey;
        SpeechPicker.SelectionChanged += (_, e) =>
        {
            if (SpeechPicker.SelectedIndex < 0 && e.RemovedItems.Count != 0)
                SpeechPicker.SelectedItem = e.RemovedItems[0];
            else RefreshSpeech();
        };
        LanguagePicker.SelectionChanged += (_, _) => RefreshSpeech();
        ModePicker.SelectionChanged += (_, _) => RefreshSpeech();
        RefreshSpeech();
        Loaded += (sender, e) =>
        {
            if (AutoCheck.IsChecked == true) CheckUpdates(sender, e);
        };
        Editor.LostKeyboardFocus += (_, _) => LearnCorrection();
        timer.Tick += Tick;
        Engine.SelectionChanged += (_, _) => UpdateEngine();
        Preset.SelectionChanged += (_, _) =>
        {
            if (Preset.SelectedIndex == 6) WriterTab.IsSelected = true;
            UpdateEngine();
        };
        Endpoint.TextChanged += (_, _) => Bearer.Clear();
        SyncAddress.TextChanged += (_, _) => { SyncBearer.Clear(); ForgetRevision(); };
        SyncBearer.PasswordChanged += (_, _) => ForgetRevision();
        Passphrase.PasswordChanged += (_, _) => ForgetRevision();
        UpdateEngine();
        SourceInitialized += (_, _) =>
        {
            handle = new WindowInteropHelper(this).Handle;
            HwndSource.FromHwnd(handle)?.AddHook(HotKey);
            HwndSource.FromHwnd(handle)?.AddHook(ThemeSetting);
            if (!Bind(shortcuts, true)) Bind(Defaults, true);
        };
        Closed += (_, _) =>
        {
            closed = cancelled = true;
            shelf.Enable(false);
            releaseCheck?.Cancel();
            activeRequest?.Cancel();
            Bearer.Clear();
            ClearSync();
            timer.Stop();
            Unregister();
            overlay?.Close();
            overlay = null;
            recording?.Cancel();
            recorder?.Dispose();
            try
            {
                LocalSettings.SavePreferences(new Preferences(
                    (string)((ComboBoxItem)LanguagePicker.SelectedItem).Tag,
                    ModePicker.SelectedIndex, Preset.SelectedIndex + 1,
                    speech.Classic,
                    Native.IsLocal(writer, ".gguf") ? writer : "",
                    EngineChoice == Editing.Gguf, Warm.IsChecked == true, Gpu.IsChecked == true, shortcuts,
                    AutoCheck.IsChecked == true, speech.Preview, speech.PreviewKind, speech.Small, speech.Large, Profile, Appearance.SelectedIndex));
            }
            catch { MessageBox.Show("本次偏好未能保存，请检查本机应用数据目录。", "LocalScribe"); }
        };
    }

    private void LoadSettings()
    {
        try
        {
            if (LocalSettings.GetPreferences() is { } prefs)
            {
                foreach (ComboBoxItem item in LanguagePicker.Items)
                    if (item.Tag as string == prefs.Language) LanguagePicker.SelectedItem = item;
                if (prefs.Mode is >= 0 and <= 3) ModePicker.SelectedIndex = prefs.Mode;
                if (prefs.Preset is >= 1 and <= 7) Preset.SelectedIndex = prefs.Preset - 1;
                if (prefs.Preset == 7) Instruction.Clear();
                RestoreSpeech(prefs);
                if (prefs.Appearance is >= 0 and <= 2) Appearance.SelectedIndex = prefs.Appearance;
                if (Native.IsLocal(prefs.EditorModel, ".gguf"))
                {
                    writer = prefs.EditorModel;
                    WriterLabel.Text = Path.GetFileName(writer);
                    if (prefs.UseLocalEditor) Engine.SelectedIndex = (int)Editing.Gguf;
                }
                Warm.IsChecked = prefs.KeepWarm;
                Gpu.IsChecked = prefs.Gpu;
                shortcuts = prefs.Shortcuts ?? Defaults;
                AutoCheck.IsChecked = prefs.CheckReleases;
            }
        }
        catch { Message.Text = "无法读取偏好，已使用默认选择。"; }
        try
        {
            if (LocalSettings.GetVocabulary() is { } saved)
            {
                Terms.Text = saved.Terms;
                Rules.Text = saved.Rules;
                StyleNotes.Text = saved.Style;
            }
        }
        catch { Message.Text = "无法读取已存词典和规则。"; }
        ApplyWarm();
    }

    private void ChooseApplication(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog { Filter = "应用程序 (*.exe)|*.exe", CheckFileExists = true,
            Title = "选择要匹配的程序", Multiselect = false, AddToRecent = false };
        if (dialog.ShowDialog(this) != true) return;
        var name = Path.GetFileNameWithoutExtension(dialog.SafeFileName);
        if (string.IsNullOrWhiteSpace(name) || name.Contains("=>") || name.Any(char.IsControl)) return;
        var lines = Rules.Text.Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Where(line => !line.Split("=>", StringSplitOptions.TrimEntries)[0]
                .Equals(name, StringComparison.OrdinalIgnoreCase));
        Rules.Text = string.Join(Environment.NewLine, lines.Append($"{name}=>{RulePreset.SelectedIndex + 1}"));
        Message.Text = "已更新规则。开启按应用选择后生效，点击保存可供下次使用。";
    }

    private void AddTerms(object sender, RoutedEventArgs e)
    {
        using var stream = typeof(MainWindow).Assembly.GetManifestResourceStream("LocalScribe.Professional");
        if (stream == null) { Message.Text = "无法载入术语表。"; return; }
        using var reader = new StreamReader(stream);
        var existing = Terms.Text.Split('\n', StringSplitOptions.TrimEntries).ToHashSet();
        var extra = reader.ReadToEnd().Split('\n', StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries)
            .Where(s => !existing.Contains(s)).ToList();
        if (extra.Count == 0) { Message.Text = "术语已在词典中。"; return; }
        var update = string.Join(Environment.NewLine, extra.Prepend(Terms.Text).Where(s => s.Length > 0));
        if (System.Text.Encoding.UTF8.GetByteCount(update) > 32768) { Message.Text = "词典空间不足。"; return; }
        Terms.Text = update;
        Message.Text = $"已加入 {extra.Count} 条，可在偏好中保存到本机。";
    }

    private void SaveVocabulary(object sender, RoutedEventArgs e)
    {
        try
        {
            LocalSettings.SaveVocabulary(new Vocabulary(Terms.Text, Rules.Text, StyleNotes.Text));
            Message.Text = "已在本机保存当前词典、短语、风格和应用规则。";
        }
        catch { Message.Text = "保存失败，请检查本机应用数据目录。"; }
    }

    private void DeleteVocabulary(object sender, RoutedEventArgs e)
    {
        try
        {
            LocalSettings.DeleteVocabulary();
            Message.Text = "已删除本机副本。本次运行中的内容仍可使用，点击「清空本次内容」可清除。";
        }
        catch { Message.Text = "删除失败，请检查本机应用数据目录。"; }
    }

    private void ToggleWarm(object sender, RoutedEventArgs e) => ApplyWarm();

    private void ApplyWarm()
    {
        // Only called at startup or with the preferences tab enabled (idle).
        try { Native.SetWarm(Warm.IsChecked == true); }
        catch
        {
            Warm.IsEnabled = false;
            Message.Text = "无法设置内存偏好，请检查本地引擎版本。";
        }
    }

    private nint HotKey(nint hwnd, int message, nint id, nint lparam, ref bool handled)
    {
        if (message != 0x0312 || !IsEnabled || closed) return 0;
        handled = true;
        if (id == 3) Discard();
        else if (stage == Stage.Ready) Start(true, id == 2);
        else if (id == 1) Stop();
        return 0;
    }

    private void SetStage(Stage next, string title, string note)
    {
        stage = next;
        StateLabel.Text = title;
        Message.Text = note;
        Setup.IsEnabled = Tabs.IsEnabled = ClearButton.IsEnabled = next == Stage.Ready;
        RecordButton.IsEnabled = next is Stage.Ready or Stage.Listening;
        CancelButton.IsEnabled = next != Stage.Ready && !cancelled;
        if (next != Stage.Listening) Meter.Value = 0;
        if (next == Stage.Ready)
        {
            completion.Reset();
            overlay?.Close();
            overlay = null;
            timer.Stop();
            LiveText.Clear();
            LiveText.Visibility = Visibility.Collapsed;
            Tabs.Visibility = Visibility.Visible;
            target = null;
            cancelled = false;
        }
        UpdateActions();
        StatusControls();
    }

    private void ChooseWriter(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog { Filter = "本地文字模型|*.gguf", AddToRecent = false };
        if (dialog.ShowDialog(this) != true) return;
        if (!Native.IsLocal(dialog.FileName, ".gguf"))
        {
            Message.Text = "请使用本机固定磁盘中的普通 GGUF 文件，避开云盘和链接。";
            return;
        }
        writer = dialog.FileName;
        WriterLabel.Text = Path.GetFileName(writer);
        Engine.SelectedIndex = (int)Editing.Gguf;
        UpdateEngine();
    }

    private async void InstallModel(object sender, RoutedEventArgs e)
    {
        if (stage != Stage.Ready || CatalogPicker.SelectedItem is not ModelEntry entry) return;
        using var request = new CancellationTokenSource(TimeSpan.FromMinutes(45));
        activeRequest = request;
        SetStage(Stage.Installing, "检查模型文件", entry.Label);
        Badge.Text = "●  模型校验与下载";
        var progress = new Progress<int>(percent =>
        {
            if (request != activeRequest || cancelled) return;
            StateLabel.Text = $"正在下载   {percent}%";
            Meter.Value = percent / 100.0;
        });
        try
        {
            string path = await Task.Run(() => ModelCatalog.Install(entry, progress, request.Token));
            request.Token.ThrowIfCancellationRequested();
            if (entry.Kind == "speech")
            {
                int kind = await Task.Run(() => Native.PackageKind(path, true), request.Token);
                request.Token.ThrowIfCancellationRequested();
                if (SpeechModels.Slot(kind) != SpeechSlot.Classic)
                    throw new InvalidDataException("下载的模型与清单类型不符。");
                speech = speech.Import(kind, path);
                SpeechPicker.SelectedIndex = (int)SpeechProfile.Classic;
                RefreshSpeech();
            }
            else
            {
                writer = path;
                WriterLabel.Text = entry.Name;
                Engine.SelectedIndex = (int)Editing.Gguf;
            }
            SetStage(Stage.Ready, "已校验并启用", entry.Label);
            if (entry.Kind == "speech") ReadyToDictate();
        }
        catch (OperationCanceledException)
        {
            SetStage(Stage.Ready, cancelled ? "已取消" : "下载超时", "未切换模型。");
        }
        catch (Exception ex)
        {
            SetStage(Stage.Ready, "未启用新模型", ex is InvalidDataException ? ex.Message
                : "请检查网络连接、磁盘空间与本机模型目录，或直接选择本地文件。");
        }
        finally
        {
            activeRequest = null;
            UpdateEngine();
        }
    }

    private void ConfigureHosted(object sender, RoutedEventArgs e) => HostedTab.IsSelected = true;

    private void UpdateEngine()
    {
        Preset.IsEnabled = EngineChoice != Editing.None;
        RetryButton.Content = EngineChoice == Editing.Hosted ? "重试并发送原文" : "用原文重试";
        DescribeRoute();
        EngineHint.Text = EngineChoice switch
        {
            Editing.Hosted => "未命中短语时，自动外发转写文字、指令和风格。音频留在本机。",
            Editing.Gguf when writer.Length == 0 => "请先选择本机 GGUF 模型。",
            Editing.Gguf => $"停止后自动用 {Path.GetFileName(writer)} 整理转录。自定义指令可在「本地写作」编辑。",
            _ => "只使用上方输出模式。选择编辑模型后将先使用所选输出模式转录，再按预设自动编辑。"
        };
    }

    private async void Retry(object sender, RoutedEventArgs e)
    {
        if (!CanEdit || original.Length == 0) return;
        if (EngineChoice == Editing.Hosted)
        {
            if (!ConfirmReplace("未匹配短语时，将把原文、指令和风格发往当前自托管服务。重试成功会替换编辑内容，继续吗？")) return;
        }
        else if (draftChanged && !ConfirmReplace("用原文重试？成功后会替换当前编辑内容。")) return;
        target = null;
        LearnCorrection();
        effectivePreset = Preset.SelectedIndex + 1;
        await ProcessTranscript(original, retry: true);
    }

    private void Restore(object sender, RoutedEventArgs e)
    {
        if (!CanEdit || original.Length == 0) return;
        if (draftChanged && !ConfirmReplace("恢复原文会替换当前编辑内容，继续吗？")) return;
        Display(original, original);
        SetStage(Stage.Ready, "已恢复原文", "原文仅显示在此页。");
    }

    private void Toggle(object sender, RoutedEventArgs e)
    {
        if (stage == Stage.Ready) Start(false, false);
        else Stop();
    }

    private void Start(bool global, bool hold)
    {
        if (stage != Stage.Ready) return;
        if (pendingSpeech != null)
        {
            Tabs.SelectedIndex = 0;
            Message.Text = "上次识别尚未核对。请先选稿，或清空本次内容。";
            if (!global) (UseInitial.IsEnabled ? UseInitial : UseFinal).Focus();
            return;
        }
        SpeechInput input;
        try { input = SelectedInput(); }
        catch (InvalidDataException ex)
        {
            RefreshSpeech();
            Message.Text = ex.Message;
            if (!global)
            {
                if (Welcome.IsVisible && StarterButton.IsEnabled && Profile == SpeechProfile.Classic)
                    StarterButton.Focus();
                else if (speech.Preview.Length != 0 && Profile != SpeechProfile.Classic &&
                    (LanguagePicker.SelectedIndex > 2 || ModePicker.SelectedIndex == 3))
                {
                    Options.IsExpanded = true;
                    (LanguagePicker.SelectedIndex > 2 ? LanguagePicker : ModePicker).Focus();
                }
                else
                {
                    ModelsTab.IsSelected = true;
                    ModelScroll.ScrollToTop();
                }
            }
            return;
        }
        LearnCorrection();
        effectivePreset = Preset.SelectedIndex + 1;
        bool route = global && RulesEnabled.IsChecked == true && EngineChoice != Editing.None;
        bool deliver = global && Direct.IsChecked == true;
        nint foreground = route || deliver ? Target.GetForegroundWindow() : 0;
        if (route) effectivePreset = Target.ChoosePreset(foreground, Rules.Text, effectivePreset);
        holding = hold;
        LatencyLabel.Text = "";
        SetStage(Stage.Listening, "正在录音", "只在本机转录。");
        target = deliver ? Target.Capture(foreground) : null;
        Message.Text = (route ? $"本次预设 {effectivePreset}。" : "")
            + (EngineChoice == Editing.Hosted ? "未命中短语时外发转录文字和指令。" : "")
            + (target == null ? "本次结果只在听写页显示。" : "停止后尝试写入原输入框。请保持焦点。");
        Clock.Text = "00:00";
        try
        {
            var session = new Recording(input, Terms.Text, Gpu.IsChecked == true);
            recording = session;
            DescribeRoute();
            recorder = new WaveInEvent { WaveFormat = new WaveFormat(16000, 16, 1), BufferMilliseconds = 50 };
            recorder.DataAvailable += session.Samples;
            recorder.RecordingStopped += (_, e) => Dispatcher.InvokeAsync(() => Finished(session, e.Exception));
            recorder.StartRecording();
            time.Restart();
            Tabs.Visibility = Visibility.Collapsed;
            LiveText.Visibility = Visibility.Visible;
            timer.Start();
            if (ShowBar.IsChecked == true)
            {
                overlay = new RecordingBar(Stop, Discard);
                overlay.Refresh("00:00", 0, $"录音中 · {profileName}", BarRoute, true);
                overlay.Show();
            }
        }
        catch
        {
            recording?.Cancel();
            recording = null;
            recorder?.Dispose();
            recorder = null;
            SetStage(Stage.Ready, "无法录音", "请检查默认麦克风和 Windows 隐私设置。");
        }
    }

    private string BarRoute => Badge.Text + (target == null ? "  ·  仅留在听写页" : "  ·  焦点保留时尝试写入原输入框");

    private void Tick(object? sender, EventArgs e)
    {
        if (target != null && !target.StillActive())
        {
            target = null;
            Message.Text = "输入焦点已变化，本次只保留草稿，不会自动写入。";
        }
        if (recording != null && !cancelled && recording.Preview != LiveText.Text)
        {
            LiveText.Text = recording.Preview;
            LiveText.ScrollToEnd();
        }
        if (stage != Stage.Listening || recording == null)
        {
            overlay?.Refresh(Clock.Text, 0, cancelled ? "取消中…" : StateLabel.Text, BarRoute, false, cancelled);
            return;
        }
        Meter.Value = Math.Min(1, recording.Level * 3);
        var preview = recording.Preview;
        Clock.Text = time.Elapsed.ToString(@"mm\:ss");
        overlay?.Refresh(Clock.Text, Meter.Value,
            Reveal.IsChecked == true && preview.Length > 0 ? preview : $"录音中 · {profileName}", BarRoute, true);
        if (recording.ShouldStop || time.Elapsed.TotalMinutes >= 30 || (holding && Target.GetAsyncKeyState(holdVirtualKey) >= 0)) Stop();
    }

    private void Stop()
    {
        if (stage != Stage.Listening) return;
        if (!cancelled) completion.Restart();
        SetStage(Stage.Stopping, "正在结束录音", "");
        recorder?.StopRecording();
    }

    private void Cancel(object sender, RoutedEventArgs e) => Discard();

    private void Discard()
    {
        if (stage == Stage.Ready || cancelled) return;
        cancelled = true;
        activeRequest?.Cancel();
        target = null;
        recording?.Cancel();
        Stop();
        CancelButton.IsEnabled = false;
        Message.Text = stage == Stage.Checking ? "已请求取消。当前文件校验结束后丢弃结果。"
            : stage == Stage.Installing ? "正在取消下载或校验…" : "本次结果将丢弃。正在等待本机任务完成。";
    }

    private async void Finished(Recording session, Exception? error)
    {
        if (closed || session != recording || recorder == null) return;
        recorder.Dispose();
        recorder = null;
        bool interrupted = error != null || stage != Stage.Stopping;
        if (interrupted) session.Cancel();
        session.Finish();
        SetStage(Stage.Thinking, session.Verifies ? "正在本机校对" : "正在本机完成转录",
            session.Verifies ? "正在处理最后一段并用 Qwen3-ASR 复核，请稍候。" : "正在处理最后一段…");
        SpeechResult result;
        try
        {
            result = await session.Result;
            await System.Windows.Threading.Dispatcher.Yield(DispatcherPriority.Background);
            if (closed || session != recording) return;
            if (cancelled || interrupted) throw new OperationCanceledException();
        }
        catch (Exception ex)
        {
            if (closed || session != recording) return;
            if (cancelled || interrupted)
                SetStage(Stage.Ready, cancelled ? "已取消" : "录音中断", "录音已丢弃。");
            else Fail(ex);
            if (!cancelled && Remember(DraftSource.Interrupted, session.Preview))
                Message.Text += " 可在「本次记录」找回中断前的文字预览。";
            return;
        }
        finally { if (recording == session) recording = null; }
        if (result.NeedsReview)
        {
            ReportLatency();
            ShowSpeechReview(result);
            return;
        }
        await ProcessTranscript(result.Final, retry: false);
    }

    private async Task<string> Edit(string transcript)
    {
        if (EngineChoice == Editing.None) return transcript;
        if (effectivePreset == 7 && string.IsNullOrWhiteSpace(Instruction.Text))
            throw new InvalidDataException("请在「本地写作」填写自定义指令。");
        string command = Native.Instruction(effectivePreset,
            effectivePreset == 7 ? Instruction.Text.Trim() : transcript);
        command = Native.Styled(command, StyleNotes.Text.Trim());
        string value;
        if (EngineChoice == Editing.Gguf)
        {
            SetStage(Stage.Thinking, "正在本机编辑", "使用本机 GGUF 模型处理本次转录。");
            value = await Task.Run(() => Native.Rewrite(writer, transcript, command));
        }
        else if (EngineChoice == Editing.Hosted)
        {
            SetStage(Stage.Thinking, "正在自托管编辑", "自托管请求发出后，取消无法撤回文字。");
            activeRequest = new CancellationTokenSource();
            value = await HostedWriter.Run(Endpoint.Text.Trim(), HostedModel.Text.Trim(), Bearer.Password,
                transcript, command, activeRequest.Token);
        }
        else throw new InvalidDataException("请选择编辑引擎。");
        return effectivePreset == 6 ? Native.Simplify(value) : value;
    }

    private async Task ProcessTranscript(string transcript, bool retry)
    {
        SetStage(Stage.Thinking, "正在检查短语", "先在本机匹配完整短语。");
        try
        {
            string? expansion = Native.Snippet(Terms.Text, transcript);
            // Handle pending Cancel before any external request and before delivery.
            await System.Windows.Threading.Dispatcher.Yield(DispatcherPriority.Background);
            if (closed) return;
            if (cancelled) { SetStage(Stage.Ready, "已取消", ""); return; }
            string result = expansion ?? await Edit(transcript);
            await System.Windows.Threading.Dispatcher.Yield(DispatcherPriority.Background);
            if (closed) return;
            if (cancelled) { SetStage(Stage.Ready, "已取消", ""); return; }
            string? review = expansion == null ? Native.Review(transcript, result) : null;
            if (!retry) ReportLatency();
            Display(transcript, result);
            if (review != null)
            {
                ShowConcern($"请对照原文检查{review}。本次未自动写入。");
                SetStage(Stage.Ready, "需要核对", "可修改右侧结果，或恢复原文。");
                return;
            }
            Remember(DraftSource.Result, result);
            bool sent = !retry && target?.Insert(result) == true;
            SetStage(Stage.Ready, expansion != null ? "已在本机展开短语" : "处理完成",
                sent ? "已发送输入，请检查目标应用。"
                : retry ? "重试结果只在此显示。"
                : "结果已留在听写页。未启用写入、目标不明、焦点变化或多行文本会阻止写入。");
        }
        catch (Exception ex)
        {
            if (closed) return;
            if (cancelled) { SetStage(Stage.Ready, "已取消", ""); return; }
            Fail(ex);
            if (!retry) Display(transcript, transcript);
            Message.Text += retry ? " 已保留上次草稿。" : " 原文已保留，可调整设置后重试。";
        }
        finally
        {
            activeRequest?.Dispose();
            activeRequest = null;
        }
    }

    private void ReportLatency()
    {
        if (completion.IsRunning)
            LatencyLabel.Text = $"停止后 {completion.Elapsed.TotalSeconds:F2} 秒出稿";
    }

    private void Display(string source, string result)
    {
        ResetSpeechReview();
        original = OriginalText.Text = source;
        RestoreButton.IsEnabled = RetryButton.IsEnabled = source.Length != 0;
        bool compare = source.Length != 0 && source != result;
        OriginalColumn.Width = compare ? new GridLength(1, GridUnitType.Star) : new GridLength(0);
        OriginalView.Visibility = compare ? Visibility.Visible : Visibility.Collapsed;
        Editor.Text = result;
        draftChanged = false;
        ResetBaseline();
        Tabs.SelectedIndex = 0;
    }

    private async void Rewrite(object sender, RoutedEventArgs e)
    {
        if (pendingSpeech != null) return;
        var input = Editor.SelectionLength > 0 ? Editor.SelectedText : Editor.Text;
        var command = Instruction.Text;
        if (string.IsNullOrWhiteSpace(input) || string.IsNullOrWhiteSpace(command) || writer.Length == 0)
        {
            Message.Text = "请先选择写作模型、填写指令，并在听写页提供文字。";
            return;
        }
        SetStage(Stage.Thinking, "正在本机写作", "草稿仅供预览，不会自动写入。");
        try
        {
            command = Native.Styled(command, StyleNotes.Text.Trim());
            var result = await Task.Run(() => Native.Rewrite(writer, input, command));
            if (!cancelled) Draft.Text = result;
            SetStage(Stage.Ready, cancelled ? "已取消" : "草稿已生成", "请检查后使用。");
        }
        catch (Exception ex) { Fail(ex); }
    }

    private void Fail(Exception ex) => SetStage(Stage.Ready, "无法完成",
        ex is InvalidDataException ? ex.Message : "请检查本地引擎 localscribe.dll、运行库及模型文件。");

    private void Clear(object sender, RoutedEventArgs e)
    {
        if (closed || stage != Stage.Ready) return;
        if (!ConfirmReplace("清除本次草稿、记录、未保存的词典、指令和连接信息？已另存的词典不受影响。")) return;
        Keep.IsChecked = false;
        target = null;
        Direct.IsChecked = false;
        Reveal.IsChecked = false;
        ClearSync();
        Display("", "");
        Bearer.Clear();
        Endpoint.Clear();
        HostedModel.Clear();
        Engine.SelectedIndex = (int)Editing.None;
        Learn.IsChecked = false;
        ForgetRule();
        StyleNotes.Clear();
        Terms.Clear();
        RulesEnabled.IsChecked = false;
        Rules.Clear();
        Draft.Clear();
        Instruction.Clear();
        LatencyLabel.Text = "";
        Clock.Text = "00:00";
        SetStage(Stage.Ready, "本次内容已清空", "已另存的词典和规则可在「偏好」中删除。");
        RefreshSpeech();
    }
}
