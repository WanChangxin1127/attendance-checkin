using SkiaSharp;
using System.Security.Cryptography;
using System.Text.Json;

// 仅使用 NVIDIA StyleGAN 官方合成样本，禁止读入员工档案
var bytes = File.ReadAllBytes(args[1]);
if (Convert.ToHexString(SHA256.HashData(bytes)) != "505FA8B7D269BC8C39355B12404A4CF7E53523EDA2837F8756F6B4A725E6CCBD")
    throw new InvalidDataException("Unexpected fixture");
using var grid = SKBitmap.Decode(bytes);
using var matcher = new Matcher(args[0]);
using var live = new Liveness(args[0]);
byte[] Sample(int x, int y, int columns = 1, bool jpeg = false)
{
    using var sample = new SKBitmap();
    if (!grid.ExtractSubset(sample, SKRectI.Create(x * 256, y * 256, columns * 256, 256)))
        throw new InvalidDataException();
    using var encoded = sample.Encode(jpeg ? SKEncodedImageFormat.Jpeg : SKEncodedImageFormat.Png, 86);
    return encoded.ToArray();
}
var a = Sample(0, 0);
var b = Sample(1, 1);
var views = File.ReadAllBytes(args[3]);
if (Convert.ToHexString(SHA256.HashData(views)) != "B82C5641297668DF725416C115E6092C9E7896DFD0F5329600B231F61C0EEACF")
    throw new InvalidDataException("Unexpected EG3D fixture");
using var eg = SKBitmap.Decode(views);
byte[] View(int x, int y)
{
    using var tile = new SKBitmap();
    if (!eg.ExtractSubset(tile, SKRectI.Create(x, y, 256, 256))) throw new InvalidDataException();
    using var encoded = tile.Encode(SKEncodedImageFormat.Jpeg, 92);
    return encoded.ToArray();
}
var front = View(512, 0);
var other = View(512, 256);
var same = matcher.Score(front, other, live.Passes);
var exact = matcher.Score(front, front, live.Passes);
if (exact != null) throw new InvalidOperationException("Exact replay accepted");
var different = matcher.Score(a, b, (_, _) => true);
var rejected = matcher.Score(a, a, (_, _) => false);
using var blank = new SKBitmap(256, 256);
blank.Erase(SKColors.White);
using var empty = blank.Encode(SKEncodedImageFormat.Png, 100);
var none = matcher.Score(a, empty.ToArray(), (_, _) => true);
var multiple = matcher.Score(a, Sample(0, 0, 2), (_, _) => true);
var corrupt = matcher.Score(a, [1, 2, 3], (_, _) => true);
if (!(same >= 0.85 && different < 0.85 && rejected == null && none == null && multiple == null && corrupt == null))
    throw new InvalidOperationException($"Unexpected results: {same}, {different}, {rejected}, {none}, {multiple}, {corrupt}");
if (Directory.Exists(args[2])) throw new IOException("Use a new synthetic output directory");
Directory.CreateDirectory(Path.Combine(args[2], "1"));
var decisions = new List<bool>();
foreach (var (x, y) in new[] { (0, 0), (1, 1), (0, 2), (1, 0), (3, 1), (4, 2) })
{
    var reference = Sample(x, y);
    var capture = Sample(x, y, jpeg: true);
    var score = matcher.Score(reference, capture, live.Passes);
    if (score is not null) throw new InvalidOperationException("Re-encoded replay accepted");
    decisions.Add(score is not null);
}
File.WriteAllBytes(Path.Combine(args[2], "1", "demo-sample.img"), front);
File.WriteAllBytes(Path.Combine(args[2], "capture.jpg"), other);
File.WriteAllBytes(Path.Combine(args[2], "different.jpg"), Sample(1, 1, jpeg: true));
Console.WriteLine(JsonSerializer.Serialize(new { same, different, rejected, none, multiple, corrupt, exact, replaysAccepted = decisions.Count(x => x), replaysTested = decisions.Count }));
