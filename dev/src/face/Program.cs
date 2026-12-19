using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

static string Required(string name) => Environment.GetEnvironmentVariable(name) is { Length: > 0 } value
    ? value : throw new InvalidOperationException($"Missing {name}");

var builder = WebApplication.CreateBuilder(args);
builder.Logging.ClearProviders();
var secret = Required("FACE_SECRET");
if (secret.Length < 32) throw new InvalidOperationException("Service secret too short");
var auth = Encoding.UTF8.GetBytes("Bearer " + secret);
var store = Path.GetFullPath(Required("PHOTO_STORE"));
using var matcher = new Matcher(Required("FACE_MODELS"));
using var liveness = new Liveness(Required("FACE_MODELS"));
builder.WebHost.ConfigureKestrel(server =>
{
    server.Limits.MaxRequestBodySize = 3100000;
    server.Listen(IPAddress.Loopback, int.Parse(Environment.GetEnvironmentVariable("FACE_PORT") ?? "19445"),
        endpoint => endpoint.UseHttps(Required("FACE_PFX"), Required("FACE_PFX_PASSWORD")));
});
var app = builder.Build();
app.MapGet("/health", () => Results.Ok(new { matcher = "FaceRecognitionDotNet" }));
app.MapPost("/face", VerifyAsync);
await app.RunAsync();

async Task<IResult> VerifyAsync(HttpRequest request, CancellationToken cancellationToken)
{
    if (!CryptographicOperations.FixedTimeEquals(auth, Encoding.UTF8.GetBytes(request.Headers.Authorization.ToString())))
        return Results.Unauthorized();
    var reject = Results.Ok(new { livenessPassed = false });
    var unavailable = Results.StatusCode(503);
    byte[]? capture = null, reference = null;
    try
    {
        using var json = await JsonDocument.ParseAsync(request.Body, new JsonDocumentOptions { MaxDepth = 3 }, cancellationToken);
        var body = json.RootElement;
        if (body.ValueKind != JsonValueKind.Object || !body.TryGetProperty("employeeId", out var id)
            || id.ValueKind != JsonValueKind.Number || !id.TryGetInt64(out var employee) || employee <= 0
            || !body.TryGetProperty("photoRef", out var photo) || photo.ValueKind != JsonValueKind.String
            || !Regex.IsMatch(photo.GetString()!, @"\A[A-Za-z0-9_-]{1,100}\z")
            || !body.TryGetProperty("capture", out var input) || input.ValueKind != JsonValueKind.String
            || !input.TryGetBytesFromBase64(out capture) || capture.Length is 0 or > 2250000) return reject;
        var path = Path.Combine(store, employee.ToString(), photo.GetString() + ".img");
        await using var file = File.OpenRead(path);
        if (file.Length is 0 or > 2250000) return reject;
        reference = new byte[file.Length];
        await file.ReadExactlyAsync(reference, cancellationToken);
        cancellationToken.ThrowIfCancellationRequested();
        var score = matcher.Score(reference, capture, liveness.Passes);
        return score is null ? reject : Results.Ok(new { livenessPassed = true, score });
    }
    catch (JsonException) { return reject; }
    catch (Exception ex)
    {
        Console.Error.WriteLine("Face verification unavailable: " + ex.GetType().Name);
        return unavailable;
    }
    finally
    {
        if (capture is not null) CryptographicOperations.ZeroMemory(capture);
        if (reference is not null) CryptographicOperations.ZeroMemory(reference);
    }
}
