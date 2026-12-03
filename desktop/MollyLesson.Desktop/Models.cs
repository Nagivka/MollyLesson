namespace Nagivka.MollyLesson.Desktop;

internal sealed class Lesson
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N");
    public string Subject { get; set; } = "";
    public int DayOfWeek { get; set; } = 1;
    public string Start { get; set; } = "08:00";
    public string End { get; set; } = "08:45";
    public string Room { get; set; } = "";
    public string Teacher { get; set; } = "";
    public string Homework { get; set; } = "";
    public string Source { get; set; } = "manual";
    public string? Date { get; set; }
}

internal sealed class ScheduleDocument
{
    public List<Lesson> ManualLessons { get; set; } = [];
    public List<Lesson> BilimLessons { get; set; } = [];
}

internal sealed class BilimAccount
{
    public string AccessToken { get; set; } = "";
    public string RefreshToken { get; set; } = "";
    public int SchoolId { get; set; }
    public int EduYear { get; set; }
    public string StudentSchoolUuid { get; set; } = "";
    public string StudentName { get; set; } = "";
    public string SchoolName { get; set; } = "";
    public string GroupName { get; set; } = "";
}

internal sealed class AppSettings
{
    public string Palette { get; set; } = "Lavender";
    public string Theme { get; set; } = "System";
    public bool ShowRoom { get; set; } = true;
    public bool ShowTeacher { get; set; } = true;
    public bool AlwaysOnTop { get; set; } = true;
    public bool Compact { get; set; }
    public bool AutoStart { get; set; }
    public double Opacity { get; set; } = 0.96;
    public string DeviceId { get; set; } = Guid.NewGuid().ToString();
    public double WindowLeft { get; set; } = -1;
    public double WindowTop { get; set; } = -1;
    public DateTime? LastSyncUtc { get; set; }
}

internal sealed record Palette(string Name, string Accent, string AccentSoft, string OnAccent, string LightSurface, string LightContainer, string LightHigh, string LightText, string LightSubtext, string LightOutline, string DarkSurface, string DarkContainer, string DarkHigh, string DarkText, string DarkSubtext, string DarkOutline)
{
    public static readonly IReadOnlyList<Palette> All =
    [
        new("Lavender", "#6750A4", "#EADDFF", "#FFFFFF", "#FFF8F7FA", "#FFF0EDF4", "#FFEAE6EF", "#FF1B1B21", "#FF49464F", "#FF79747E", "#FF141218", "#FF211F26", "#FF2B2930", "#FFE6E0E9", "#FFCAC4D0", "#FF938F99"),
        new("Ocean", "#006A6A", "#BCEEEB", "#FFFFFF", "#FFF6FAF9", "#FFE7F2F1", "#FFDBE9E8", "#FF171D1D", "#FF3F4948", "#FF6F7978", "#FF101D1D", "#FF1B2928", "#FF253433", "#FFDCE5E3", "#FFBFC9C7", "#FF899391"),
        new("Mint", "#386A20", "#C5F0A7", "#FFFFFFFF", "#FFF7FAF2", "#FFEBF2E4", "#FFDFE9D6", "#FF191D16", "#FF42483C", "#FF73796B", "#FF151D12", "#FF222A1E", "#FF2C3527", "#FFE0E8D8", "#FFC3CCBB", "#FF8D9686"),
        new("Peach", "#9A4522", "#FFDCCB", "#FFFFFFFF", "#FFFFF8F5", "#FFF5ECE6", "#FFEDE3DC", "#FF241A16", "#FF51443E", "#FF82736B", "#FF211512", "#FF2F211D", "#FF3A2B27", "#FFECE0DA", "#FFD0C3BD", "#FF9B8D87"),
        new("Night", "#A7C8FF", "#27466E", "#FF06203C", "#FFF6F8FC", "#FFE8EDF6", "#FFDDE4F0", "#FF171B22", "#FF414750", "#FF707782", "#FF101318", "#FF1C2027", "#FF262B34", "#FFE1E6F0", "#FFC3C9D4", "#FF8D94A0")
    ];
}

