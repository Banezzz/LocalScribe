using System.IO;

namespace LocalScribe;

internal enum SpeechProfile { Classic, Fast, Balanced, Accurate }

internal enum SpeechSlot { Classic, Preview, Small, Large }

// A take owns an immutable snapshot, independent from the text editing engine.
internal sealed record SpeechInput(SpeechProfile Profile, string Model, string Verifier, string Language, int Mode)
{
    internal bool UsesX => Profile != SpeechProfile.Classic;
    internal bool Verifies => Profile is SpeechProfile.Balanced or SpeechProfile.Accurate;
    internal int FrameSamples => UsesX ? 2400 : 480000; // 150 ms vs 30 s max at 16 kHz.
}

internal sealed record SpeechModels(string Classic = "", string Preview = "", string Small = "", string Large = "",
    int PreviewKind = 0)
{
    internal static SpeechSlot Slot(int kind) => kind switch
    {
        0 or 1 or 2 => SpeechSlot.Classic,
        3 or 4 => SpeechSlot.Preview,
        5 => SpeechSlot.Small,
        6 => SpeechSlot.Large,
        _ => throw new InvalidDataException("不支持此语音模型或模型校验失败。")
    };

    internal SpeechModels Import(int kind, string path) => Slot(kind) switch
    {
        SpeechSlot.Classic => this with { Classic = path },
        SpeechSlot.Preview => this with { Preview = path, PreviewKind = kind },
        SpeechSlot.Small => this with { Small = path },
        SpeechSlot.Large => this with { Large = path },
        _ => throw new InvalidDataException("无法分配模型。")
    };

    internal SpeechInput Select(SpeechProfile profile, string language, int mode)
    {
        if (profile == SpeechProfile.Classic)
        {
            if (string.IsNullOrEmpty(Classic)) throw new InvalidDataException("请先导入经典模型，或选择 X-ASR 档位。");
            return new SpeechInput(profile, Classic, "", language, mode);
        }
        if (language is not ("auto" or "zh" or "en"))
            throw new InvalidDataException("X-ASR 仅支持自动识别、中文或英语，请调整语言。");
        if (mode is < 0 or >= 3)
            throw new InvalidDataException("X-ASR 不支持直接译英。请选择原文输出，再用文字编辑预设翻译。");
        if (string.IsNullOrEmpty(Preview))
            throw new InvalidDataException("请导入 X-ASR 160 ms 或 480 ms 模型。");
        string verifier = profile switch
        {
            SpeechProfile.Fast => "",
            SpeechProfile.Balanced => !string.IsNullOrEmpty(Small) ? Small
                : throw new InvalidDataException("均衡模式还需要 Qwen3-ASR 0.6B。"),
            SpeechProfile.Accurate => !string.IsNullOrEmpty(Large) ? Large
                : throw new InvalidDataException("精准模式还需要 Qwen3-ASR 1.7B。"),
            _ => throw new InvalidDataException("请选择听写档位。")
        };
        return new SpeechInput(profile, Preview, verifier, language, mode);
    }
}

internal sealed record SpeechResult(string Final, string Initial, int Flags)
{
    internal bool NeedsReview => Flags != 0;
    internal string PreviewText => (Flags & 16) != 0 ? Final : Initial;
    internal string VerifiedText => (Flags & 16) != 0 ? "" : Final;
}
