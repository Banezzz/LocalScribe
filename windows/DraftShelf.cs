using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;

namespace LocalScribe;

internal enum DraftSource { Result, Interrupted, Manual }

internal sealed record SessionDraft(DraftSource Kind, string Text)
{
    public string Label
    {
        get
        {
            string kind = Kind switch
            {
                DraftSource.Manual => "手动暂存",
                DraftSource.Interrupted => "中断预览 · 需核对",
                _ => "听写结果"
            };
            return $"{kind}    {Text.Length} 字符";
        }
    }
}

// Only an explicitly enabled shelf may hold previous text. Never keep a
// capture target, routing options, audio, credentials or a retry command.
internal sealed class DraftShelf
{
    private readonly List<SessionDraft> items = new();
    internal IReadOnlyList<SessionDraft> Items => items;
    internal bool Enabled { get; private set; }

    internal void Enable(bool enabled)
    {
        Enabled = enabled;
        if (!enabled) items.Clear();
    }

    internal bool Add(DraftSource kind, string text, bool cancelled)
    {
        if (!Enabled || cancelled || string.IsNullOrWhiteSpace(text)) return false;
        items.Insert(0, new SessionDraft(kind, text));
        if (items.Count > 10) items.RemoveAt(10);
        return true;
    }

    internal bool CanRestore(SessionDraft selection, bool reviewPending) =>
        Enabled && !reviewPending && items.Exists(item => ReferenceEquals(item, selection));
}

internal static class QuickTerm
{
    // Match Dictionary's UTF-8 limits. A quick selection is one word or
    // phrase, never an executable correction rule or a snippet declaration.
    internal static string Add(string terms, string selection)
    {
        string word = selection.Trim();
        if (word.Length == 0 || selection.Any(char.IsControl) || word.Contains("=>")
            || word.StartsWith("::", StringComparison.Ordinal) || Encoding.UTF8.GetByteCount(word) > 256)
            throw new InvalidDataException("请选中一个词或单行短语，最多 256 个 UTF-8 字节。");
        if (terms.Split('\n', StringSplitOptions.TrimEntries).Contains(word))
            throw new InvalidDataException("这个词已经在词典里。");
        string result = terms.Length == 0 ? word : word + Environment.NewLine + terms;
        if (Encoding.UTF8.GetByteCount(result) > 32768)
            throw new InvalidDataException("词典空间不足，请先整理已有词条。");
        return result;
    }
}
