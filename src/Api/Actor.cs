internal sealed record Actor(long Id, long DepartmentId, string Name, string Role, string Username)
{
    internal bool Global => Role is "HR_ADMIN" or "SYS_ADMIN";
    internal bool Approver => Global || Role == "SUPERVISOR";
    internal string Scope => Global ? "1=1" : Approver ? $"e.department_id={DepartmentId}" : $"e.id={Id}";
    internal void Hr() => Need(Global, 403, 5004);
    internal void Admin() => Need(Role == "SYS_ADMIN", 403, 5004);
    internal void Approve(long department, int code = 5003) => Need(Global || Approver && DepartmentId == department, 403, code);
}
