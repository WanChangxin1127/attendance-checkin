using SkiaSharp;

internal static class PhotoImage
{
    internal static byte[] Decode(string text, int code)
    {
        Need(text.Length <= 2666668, 413, 2005);
        try
        {
            var bytes = Convert.FromBase64String(text);
            Need(bytes.Length <= 2_000_000, 413, 2005);
            Need(bytes.Length > 0, 422, code);
            return bytes;
        }
        catch (FormatException) { throw new Fault(422, code); }
    }

    // 完整解码后按拍摄方向重绘，避免将原始 EXIF、嵌入缩略图或附加内容带入档案
    internal static byte[] Normalize(byte[] bytes, int edge, int code)
    {
        using var data = SKData.CreateCopy(bytes);
        using var codec = SKCodec.Create(data);
        if (codec == null || codec.EncodedFormat is not (SKEncodedImageFormat.Jpeg or SKEncodedImageFormat.Png))
            throw new Fault(422, code);
        var info = codec.Info;
        int w = info.Width, h = info.Height;
        Need(w is > 0 and <= 8192 && h is > 0 and <= 8192 && (long)w * h <= 16000000, 422, code);
        using var bitmap = new SKBitmap(w, h, SKColorType.Rgba8888, SKAlphaType.Premul);
        Need(codec.GetPixels(bitmap.Info, bitmap.GetPixels()) == SKCodecResult.Success, 422, code);
        int origin = (int)codec.EncodedOrigin;
        float scale = Math.Min(1, (float)edge / Math.Max(w, h));
        int width = Math.Max(1, (int)Math.Round((origin >= 5 ? h : w) * scale));
        int height = Math.Max(1, (int)Math.Round((origin >= 5 ? w : h) * scale));
        using var result = new SKBitmap(width, height);
        using var canvas = new SKCanvas(result);
        canvas.Clear(SKColors.White);
        canvas.Translate(width / 2f, height / 2f);
        canvas.Scale(scale, scale);
        canvas.RotateDegrees(origin switch { 3 or 4 => 180, 5 or 6 => 90, 7 or 8 => -90, _ => 0 });
        if (origin is 2 or 4) canvas.Scale(-1, 1);
        if (origin is 5 or 7) canvas.Scale(1, -1);
        using var image = SKImage.FromBitmap(bitmap);
        canvas.DrawImage(image, new SKRect(-w / 2f, -h / 2f, w / 2f, h / 2f), new SKSamplingOptions(SKFilterMode.Linear));
        using var encoded = result.Encode(SKEncodedImageFormat.Jpeg, 95);
        return encoded?.ToArray() ?? throw new Fault(422, code);
    }
}
