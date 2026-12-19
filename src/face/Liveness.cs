using Microsoft.ML.OnnxRuntime;
using SkiaSharp;
using FaceRecognitionDotNet;

internal sealed class Liveness : IDisposable
{
    private readonly InferenceSession session;

    internal Liveness(string models)
    {
        using var options = new Microsoft.ML.OnnxRuntime.SessionOptions { IntraOpNumThreads = 1, InterOpNumThreads = 1 };
        session = new InferenceSession(Path.Combine(models, "anti-spoof-mn3.onnx"), options);
    }

    internal bool Passes(SKBitmap bitmap, Location face)
    {
        using var crop = new SKBitmap(128, 128, SKColorType.Rgba8888, SKAlphaType.Premul);
        using var canvas = new SKCanvas(crop);
        var bounds = new SKRect(Math.Max(0, face.Left), Math.Max(0, face.Top),
            Math.Min(bitmap.Width, face.Right + 1), Math.Min(bitmap.Height, face.Bottom + 1));
        using var image = SKImage.FromBitmap(bitmap);
        canvas.DrawImage(image, bounds, new SKRect(0, 0, 128, 128), new SKSamplingOptions(SKFilterMode.Linear));
        // 按原版 ONNX 模型的 RGB 顺序、均值和标准差构造 NCHW 张量
        ReadOnlySpan<float> mean = [151.2405f, 119.5950f, 107.8395f];
        ReadOnlySpan<float> scale = [63.0105f, 56.4570f, 55.0035f];
        var pixels = crop.GetPixelSpan();
        const int plane = 128 * 128;
        var input = new float[plane * 3];
        try
        {
            for (var c = 0; c < 3; c++)
                for (var i = 0; i < plane; i++)
                    input[c * plane + i] = (pixels[4 * i + c] - mean[c]) / scale[c];
            using var tensor = OrtValue.CreateTensorValueFromMemory(input, [1, 3, 128, 128]);
            using var options = new RunOptions();
            using var outputs = session.Run(options, new Dictionary<string, OrtValue> { ["actual_input_1"] = tensor }, ["output1"]);
            var probabilities = outputs[0].GetTensorDataAsSpan<float>();
            return probabilities.Length == 2 && probabilities[0] is > 0.5f and <= 1f
                && probabilities[1] is >= 0f and < 0.5f;
        }
        finally { Array.Clear(input); }
    }

    /// <summary>
    /// 释放防伪模型会话
    /// </summary>
    public void Dispose() => session.Dispose();
}
