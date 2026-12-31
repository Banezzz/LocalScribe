using System.Windows;

namespace LocalScribe;

public partial class MainWindow
{
    private string baseline = "", learned = "";

    private void ResetBaseline() =>
        baseline = Learn.IsChecked == true && original.Length > 0 ? Editor.Text : "";

    private void ToggleLearning(object sender, RoutedEventArgs e) => ResetBaseline();

    private void LearnCorrection()
    {
        if (closed || stage != Stage.Ready || Learn.IsChecked != true || baseline.Length == 0
            || baseline == Editor.Text) return;
        try
        {
            string? rule = Native.Correction(baseline, Editor.Text);
            if (rule == null || rule.Any(char.IsControl) ||
                Terms.Text.Split('\n', StringSplitOptions.TrimEntries).Contains(rule)) return;
            Terms.Text = Terms.Text.TrimEnd('\r', '\n') + (Terms.Text.Length == 0 ? "" : "\r\n") + rule;
            learned = rule;
            LearnedRule.Text = $"已学习  {rule}";
            LearnedBar.Visibility = Visibility.Visible;
            UndoLearning.IsEnabled = true;
        }
        catch { Message.Text = "未能学习本次修改，原有词典保持不变。"; }
        finally { ResetBaseline(); }
    }

    private void ForgetRule()
    {
        learned = LearnedRule.Text = "";
        LearnedBar.Visibility = Visibility.Collapsed;
        UndoLearning.IsEnabled = false;
    }

    private void UndoCorrection(object sender, RoutedEventArgs e)
    {
        var lines = Terms.Text.Split('\n').Select(x => x.TrimEnd('\r')).ToList();
        int index = lines.LastIndexOf(learned);
        if (learned.Length > 0 && index >= 0)
        {
            lines.RemoveAt(index);
            Terms.Text = string.Join(Environment.NewLine, lines);
        }
        ForgetRule();
        Message.Text = "已撤销本次学习。如已手动另存或同步，请再次保存或同步。";
    }
}
