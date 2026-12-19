using FaceRecognitionDotNet;
using SkiaSharp;
using System.Security.Cryptography;

internal sealed class Matcher(string models) : IDisposable
{
    private readonly FaceRecognition engine = FaceRecognition.Create(models);
    private readonly object gate = new();

    // 原生推理对象按实例串行使用，繁忙时不排队滞留采集数据
    internal double? Score(byte[] reference, byte[] capture, Func<SKBitmap, Location, bool> live)
    {
        if (!Monitor.TryEnter(gate)) throw new InvalidOperationException("Face matcher busy");
        try
        {
            using var preview = new SKBitmap(32, 32, SKColorType.Rgba8888, SKAlphaType.Premul);
            using var current = Encode(capture, live, preview);
            if (current is null) return null;
            using var known = Encode(reference, null, preview);
            if (known is null) return null;
            var distance = FaceRecognition.FaceDistance(known, current);
            if (!double.IsFinite(distance) || distance < 0) return null;
            // 原有考勤组阈值 0.85 对应默认距离上限 0.60
            return Math.Max(0, 1 - distance / 4);
        }
        finally { Monitor.Exit(gate); }
    }

    private FaceEncoding? Encode(byte[] bytes, Func<SKBitmap, Location, bool>? live, SKBitmap preview)
    {
        using var data = SKData.CreateCopy(bytes);
        using var codec = SKCodec.Create(data);
        if (codec is null || codec.EncodedFormat is not (SKEncodedImageFormat.Jpeg or SKEncodedImageFormat.Png))
            return null;
        var info = codec.Info;
        if (info.Width is < 64 or > 8192 || info.Height is < 64 or > 8192 ||
            Math.Max(info.Width, info.Height) > 3 * Math.Min(info.Width, info.Height) ||
            (long)info.Width * info.Height > 16000000) return null;
        var scale = Math.Min(1, 640d / Math.Max(info.Width, info.Height));
        var size = codec.GetScaledDimensions((float)scale);
        using var bitmap = new SKBitmap(size.Width, size.Height, SKColorType.Rgba8888, SKAlphaType.Premul);
        if (codec.GetPixels(bitmap.Info, bitmap.GetPixels()) != SKCodecResult.Success) return null;
        int width = (int)(info.Width * scale), height = (int)(info.Height * scale);
        using var small = bitmap.Resize(new SKImageInfo(width, height, SKColorType.Rgba8888, SKAlphaType.Premul),
            new SKSamplingOptions(SKFilterMode.Linear));
        if (small is null) return null;
        // 拦截直接回传档案图以及同图转码。此检查不能证明摄像头实时采集
        var sampling = new SKSamplingOptions(SKFilterMode.Linear);
        if (live is not null)
        {
            if (!small.ScalePixels(preview, sampling)) return null;
        }
        else
        {
            using var thumbnail = small.Resize(preview.Info, sampling);
            if (thumbnail is null) return null;
            var a = thumbnail.GetPixelSpan();
            var b = preview.GetPixelSpan();
            var total = 0;
            for (int i = 0; i < a.Length; i += 4)
                for (int c = 0; c < 3; c++) total += Math.Abs(a[i + c] - b[i + c]);
            if (total <= 8 * 32 * 32 * 3) return null;
        }
        var rgb = new byte[width * height * 3];
        try
        {
            var rgba = small.GetPixelSpan();
            for (int i = 0, j = 0; i < rgb.Length; i += 3, j += 4)
                rgba.Slice(j, 3).CopyTo(rgb.AsSpan(i, 3));
            using var image = FaceRecognition.LoadImage(rgb, height, width, width * 3, Mode.Rgb);
            var faces = engine.FaceLocations(image, 0, Model.Hog).ToArray();
            if (faces.Length != 1 || (live is not null && !live(small, faces[0]))) return null;
            return engine.FaceEncodings(image, faces, 1, PredictorModel.Small).SingleOrDefault();
        }
        finally { CryptographicOperations.ZeroMemory(rgb); }
    }

    /// <summary>
    /// 释放本机模型与原生资源
    /// </summary>
    public void Dispose() => engine.Dispose();
}
