using System.IO;
using System.Windows;
using System.Windows.Controls;

namespace LocalScribe;

public partial class MainWindow
{
    private readonly DraftShelf shelf = new();
    private bool draftChanged;

    private bool CanEdit => !closed && stage == Stage.Ready && pendingSpeech == null;

    private void DraftChanged(object sender, TextChangedEventArgs e)
    {
        draftChanged = true;
        UpdateActions();
    }

    private void UpdateActions()
    {
        bool hasText = CanEdit && Editor.Text.Length != 0;
        SaveDraftButton.IsEnabled = CopyDraftButton.IsEnabled = hasText;
        TermButton.IsEnabled = hasText && Editor.SelectionLength > 0;
        CopyDraftButton.Content = Editor.SelectionLength > 0 ? "复制选中" : "复制";
        RecoveryButton.IsEnabled = CanEdit && DraftList.SelectedItem is SessionDraft item
            && shelf.CanRestore(item, pendingSpeech != null);
    }

    private void CopyDraft(object sender, RoutedEventArgs e)
    {
        if (!CanEdit || Editor.Text.Length == 0) return;
        try
        {
            Clipboard.SetText(Editor.SelectionLength > 0 ? Editor.SelectedText : Editor.Text);
            Message.Text = "已复制到系统剪贴板。";
        }
        catch (System.Runtime.InteropServices.ExternalException)
        {
            Message.Text = "系统剪贴板正忙，请稍后再试。";
        }
    }

    private void AddSelection(object sender, RoutedEventArgs e)
    {
        if (!CanEdit) return;
        try
        {
            Terms.Text = QuickTerm.Add(Terms.Text, Editor.SelectedText);
            Message.Text = "已加入本次词典。需要下次使用时，在偏好中保存。";
        }
        catch (InvalidDataException ex) { Message.Text = ex.Message; }
    }

    private bool Remember(DraftSource kind, string text)
    {
        if (closed || !shelf.Add(kind, text, cancelled)) return false;
        DraftList.Items.Refresh();
        DraftList.SelectedIndex = 0;
        PreviewSelection();
        return true;
    }

    private void KeepChanged(object sender, RoutedEventArgs e)
    {
        shelf.Enable(Keep.IsChecked == true);
        DraftList.Items.Refresh();
        DraftList.SelectedIndex = -1;
        PreviewSelection();
        HistoryNote.Text = shelf.Enabled
            ? "只保留最近 10 条结果、手动暂存及意外中断时的预览。取消录音不会留稿。"
            : "默认不保留历史。启用后仅在内存暂存，关闭或退出即清除。";
    }

    private void PreviewSelection()
    {
        History.Text = (DraftList.SelectedItem as SessionDraft)?.Text ?? "";
        History.ScrollToHome();
        UpdateActions();
    }

    private void SaveDraft(object sender, RoutedEventArgs e)
    {
        if (!CanEdit || Editor.Text.Length == 0) return;
        if (!shelf.Enabled)
        {
            HistoryTab.IsSelected = true;
            Keep.Focus();
            Message.Text = "先开启本次记录，再回到听写页点「暂存」。";
            return;
        }
        if (Remember(DraftSource.Manual, Editor.Text))
            Message.Text = "已暂存在「本次记录」。退出应用即清除。";
    }

    private bool ConfirmReplace(string prompt) =>
        MessageBox.Show(this, prompt, "LocalScribe", MessageBoxButton.OKCancel, MessageBoxImage.Question,
            MessageBoxResult.Cancel) == MessageBoxResult.OK;

    private void Recover(object sender, RoutedEventArgs e)
    {
        if (!CanEdit || DraftList.SelectedItem is not SessionDraft item
            || !shelf.CanRestore(item, pendingSpeech != null)) return;
        if (Editor.Text.Length != 0 && Editor.Text != item.Text
            && !ConfirmReplace("将此稿放回听写页？当前编辑内容会被替换。")) return;
        // A recovered preview is local editable text, not a verified original.
        // Do not invoke the editor, store a retry source or target an application.
        target = null;
        Display("", item.Text);
        RefreshSpeech();
        SetStage(Stage.Ready, item.Kind == DraftSource.Interrupted ? "已找回预览，请核对" : "已恢复草稿",
            "仅放回听写页，未改写或发送。");
        Editor.Focus();
        Editor.Select(Editor.Text.Length, 0);
    }
}
