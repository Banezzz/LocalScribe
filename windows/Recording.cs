using System.Collections.Concurrent;
using System.IO;
using NAudio.Wave;

namespace LocalScribe;

// One capture, one native handle, one serial worker. Never wait for decoding
// inside a microphone callback. If we cannot keep up, reject the whole take.
internal sealed class Recording
{
    private const int Rate = 16000, Limit = 30 * 60 * Rate;
    private readonly BlockingCollection<float[]> queue = new(1200);
    private readonly CancellationTokenSource cancellation = new();
    private int captured, failed;
    private volatile float level;
    private volatile string preview = "";
    public string Preview => preview;
    public float Level => level;
    public Task<SpeechResult> Result { get; }
    public bool Verifies { get; }
    public bool ShouldStop => Result.IsCompleted || Volatile.Read(ref failed) != 0
        || Volatile.Read(ref captured) >= Limit;

    internal Recording(SpeechInput input, string terms, bool gpu)
    {
        Verifies = input.Verifies;
        Result = Task.Factory.StartNew(() => Decode(input, terms, gpu),
            CancellationToken.None, TaskCreationOptions.LongRunning, TaskScheduler.Default);
        // Startup errors can orphan the task before RecordingStopped runs.
        _ = Result.ContinueWith(task => { _ = task.Exception; }, TaskContinuationOptions.OnlyOnFaulted);
    }

    public void Samples(object? sender, WaveInEventArgs e)
    {
        if (ShouldStop || cancellation.IsCancellationRequested) return;
        int count = Math.Min(e.BytesRecorded / 2, Limit - captured);
        if (count <= 0) return;
        var block = new float[count];
        float peak = 0;
        for (int i = 0; i < count; i++)
        {
            block[i] = BitConverter.ToInt16(e.Buffer, 2 * i) / 32768f;
            peak = Math.Max(peak, Math.Abs(block[i]));
        }
        level = peak;
        if (!queue.TryAdd(block))
        {
            Array.Clear(block);
            Volatile.Write(ref failed, 1);
            return;
        }
        Interlocked.Add(ref captured, count);
    }

    public void Finish() => queue.CompleteAdding();
    public void Cancel() => cancellation.Cancel();

    private SpeechResult Decode(SpeechInput input, string terms, bool gpu)
    {
        var token = cancellation.Token;
        var buffer = new float[input.FrameSamples];
        int used = 0;
        nint stream = 0;
        try
        {
            token.ThrowIfCancellationRequested();
            stream = Native.Open(input, terms, gpu);
            foreach (var block in queue.GetConsumingEnumerable(token))
            {
                token.ThrowIfCancellationRequested();
                if (Volatile.Read(ref failed) != 0)
                    throw new InvalidDataException("设备处理过慢，录音已停止。请尝试更小的模型。");
                for (int offset = 0; offset < block.Length;)
                {
                    int take = Math.Min(block.Length - offset, buffer.Length - used);
                    Array.Copy(block, offset, buffer, used, take);
                    used += take;
                    offset += take;
                    if (used == buffer.Length || (!input.UsesX && used >= 2 * Rate && queue.Count == 0))
                    {
                        var update = Native.Feed(stream, buffer, used, false);
                        token.ThrowIfCancellationRequested();
                        if (update != null) preview = update;
                        Array.Clear(buffer, 0, used);
                        used = 0;
                    }
                }
                Array.Clear(block);
            }
            token.ThrowIfCancellationRequested();
            if (Volatile.Read(ref failed) != 0) throw new InvalidDataException("录音缓冲区已满。");
            string final = Native.Feed(stream, buffer, used, true)
                ?? throw new InvalidDataException("未收到最终转录。");
            var result = Native.Inspect(stream, final);
            token.ThrowIfCancellationRequested();
            return result;
        }
        finally
        {
            Array.Clear(buffer);
            while (queue.TryTake(out var block)) Array.Clear(block);
            if (stream != 0) Native.Close(stream);
        }
    }
}
