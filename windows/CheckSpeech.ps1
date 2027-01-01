$ErrorActionPreference = 'Stop'
# Compile the production selection logic without WPF or a native model.
$source = Get-Content -Raw (Join-Path $PSScriptRoot 'Speech.cs')
$checks = @'

public static class CheckSpeech
{
    private static void Expect(bool condition, string label)
    {
        if (!condition) throw new System.Exception(label);
    }

    private static void Reject(System.Action selection)
    {
        try { selection(); }
        catch (InvalidDataException) { return; }
        throw new System.Exception("An unavailable selection was accepted");
    }

    public static void Run()
    {
        var empty = new SpeechModels();
        var onlyX = empty.Import(3, "x160");
        var fast = onlyX.Select(SpeechProfile.Fast, "auto", 0);
        Expect(fast.Model == "x160" && fast.Verifier == "" && fast.FrameSamples == 2400, "X-only install");
        Reject(() => empty.Select(SpeechProfile.Fast, "zh", 1));
        Reject(() => onlyX.Select(SpeechProfile.Balanced, "en", 0));
        Reject(() => onlyX.Select(SpeechProfile.Fast, "ja", 0));
        Reject(() => onlyX.Select(SpeechProfile.Fast, "zh", 3));
        Reject(() => onlyX.Import(-1, "bad"));

        var loaded = onlyX.Import(0, "classic").Import(5, "small");
        Reject(() => loaded.Select(SpeechProfile.Accurate, "auto", 1));
        var replaced = loaded.Import(6, "large").Import(4, "x480");
        var classic = replaced.Select(SpeechProfile.Classic, "ja", 3);
        Expect(classic.Model == "classic" && !classic.UsesX, "Classic preserved");
        var balanced = replaced.Select(SpeechProfile.Balanced, "zh", 2);
        var accurate = replaced.Select(SpeechProfile.Accurate, "en", 1);
        Expect(balanced.Model == "x480" && balanced.Verifier == "small", "Small verifier");
        Expect(accurate.Model == "x480" && accurate.Verifier == "large", "Large verifier");

        foreach (int risk in new[] { 1, 2, 4, 8, 16, 5, 32, 64 })
            Expect(new SpeechResult("final", "first", risk).NeedsReview, "Review bypass");
        var failed = new SpeechResult("fallback", "", 16);
        Expect(failed.PreviewText == "fallback" && failed.VerifiedText == "", "Verifier unavailable");
        var missing = new SpeechResult("qwen", "", 8);
        Expect(missing.PreviewText == "" && missing.VerifiedText == "qwen", "Empty first pass");
        Expect(!new SpeechResult("done", "", 0).NeedsReview, "Safe result");
    }
}
'@
Add-Type -TypeDefinition ($source + $checks)
[LocalScribe.CheckSpeech]::Run()
Write-Output 'Speech profile and review checks passed.'

$drafts = Get-Content -Raw (Join-Path $PSScriptRoot 'DraftShelf.cs')
$draftChecks = @'

public static class CheckDrafts
{
    private static void Expect(bool condition, string label)
    {
        if (!condition) throw new System.Exception(label);
    }
    private static void Reject(string terms, string input)
    {
        try { QuickTerm.Add(terms, input); }
        catch (InvalidDataException) { return; }
        throw new System.Exception("Quick term should have been rejected");
    }
    public static void Run()
    {
        var shelf = new DraftShelf();
        Expect(!shelf.Add(DraftSource.Result, "private", false), "Default retention");
        shelf.Enable(true);
        Expect(!shelf.Add(DraftSource.Interrupted, "discard", true), "Cancelled preview retained");
        Expect(!shelf.Add(DraftSource.Result, "discard", true), "Cancelled result retained");
        Expect(!shelf.Add(DraftSource.Interrupted, "  ", false), "Empty preview retained");
        Expect(shelf.Items.Count == 0, "Unexpected history");
        Expect(shelf.Add(DraftSource.Interrupted, "part", false), "Missing interrupted preview");
        var first = shelf.Items[0];
        Expect(!shelf.CanRestore(first, true), "Unresolved review replaced");
        Expect(shelf.CanRestore(first, false), "Interrupted preview not recoverable");
        for (int i = 0; i < 10; i++) shelf.Add(DraftSource.Manual, i.ToString(), false);
        Expect(shelf.Items.Count == 10 && shelf.Items[0].Text == "9" && !shelf.CanRestore(first, false),
            "Bounded recent history");
        shelf.Enable(false);
        Expect(shelf.Items.Count == 0, "History not cleared");
        shelf.Enable(true);
        shelf.Add(DraftSource.Interrupted, "part", false);
        Expect(!shelf.CanRestore(first, false), "A stale selection survived revocation");
        Expect(QuickTerm.Add("BTC", " GitHub ") == "GitHub" + Environment.NewLine + "BTC", "New glossary entry");
        Reject("BTC", "BTC");
        Reject("", "::reply");
        Reject("", "a=>b");
        Reject("", "two\nlines");
        Reject("", new string('汉', 86));
        Reject(new string('a', 32768), "a");
    }
}
'@
Add-Type -TypeDefinition ($drafts + $draftChecks)
[LocalScribe.CheckDrafts]::Run()
Write-Output 'Draft recovery, cancellation, clearing and glossary limits passed.'
