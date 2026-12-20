using System.Text.Json.Serialization;

// 只允许提交两项密码，目标账号由有效会话确定
[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
internal sealed class PasswordChange
{
    /// <summary>
    /// 本人当前密码
    /// </summary>
    public required string CurrentPassword { get; init; }

    /// <summary>
    /// 本次设置的新密码
    /// </summary>
    public required string NewPassword { get; init; }
}
