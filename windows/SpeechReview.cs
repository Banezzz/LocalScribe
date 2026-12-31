using System.Windows;

namespace LocalScribe;

public partial class MainWindow
{
    private SpeechResult? pendingSpeech;

    private void ShowSpeechReview(SpeechResult result)
    {
        target = null;
        pendingSpeech = result;
        original = "";
        baseline = "";
        SpeechOptions.Visibility = Visibility.Visible;
        DraftActions.Visibility = Visibility.Collapsed;
        ManualDraft.IsEnabled = false;
        Editor.IsReadOnly = true;
        OriginalView.Visibility = Visibility.Visible;
        OriginalColumn.Width = new GridLength(1, GridUnitType.Star);
        OriginalCaption.Text = "X-ASR 原稿";
        ResultCaption.Text = "Qwen3-ASR 校对稿";
        OriginalText.Text = result.PreviewText;
        Editor.Text = result.VerifiedText;
        UseInitial.IsEnabled = !string.IsNullOrWhiteSpace(result.PreviewText);
        UseFinal.IsEnabled = !string.IsNullOrWhiteSpace(result.VerifiedText);
        if (!UseInitial.IsEnabled) OriginalCaption.Text += "（无结果）";
        if (!UseFinal.IsEnabled) ResultCaption.Text += "（无结果）";
        Tabs.SelectedIndex = 0;
        ShowConcern($"请检查{Native.DescribeChanges(result.Flags)}。未发给编辑模型或写入其他应用。");
        SetStage(Stage.Ready, "等待选稿", "核对后选择原稿或校对稿。");
    }

    private void SelectSpeech(object sender, RoutedEventArgs e)
    {
        if (stage != Stage.Ready || pendingSpeech == null) return;
        var selected = sender == UseInitial ? pendingSpeech.PreviewText : pendingSpeech.VerifiedText;
        if (string.IsNullOrWhiteSpace(selected)) return;
        Display(selected, selected);
        SetStage(Stage.Ready, "已选用此稿", "所选内容仅留在听写页。可自行修改，需要编辑模型时请点重试。");
    }

    private void ResetSpeechReview()
    {
        pendingSpeech = null;
        ReviewNotice.Visibility = Visibility.Collapsed;
        SpeechOptions.Visibility = Visibility.Collapsed;
        DraftActions.Visibility = Visibility.Visible;
        ManualDraft.IsEnabled = true;
        Editor.IsReadOnly = false;
        OriginalCaption.Text = "转录原文";
        ResultCaption.Text = "可编辑结果";
    }
}
