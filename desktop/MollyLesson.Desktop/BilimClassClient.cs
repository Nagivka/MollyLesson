using System.Globalization;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace Nagivka.MollyLesson.Desktop;

internal sealed class BilimClassException(string message, bool needsLogin = false, bool needsHumanVerification = false) : Exception(message)
{
    public bool NeedsLogin { get; } = needsLogin;
    public bool NeedsHumanVerification { get; } = needsHumanVerification;
}

internal sealed class BilimClassClient : IDisposable
{
    private const string BaseUrl = "https://api.bilimclass.kz";
    private static readonly Regex TimeRange = new(@"((?:[01]?\d|2[0-3]):[0-5]\d)\s*[-–—]\s*((?:[01]?\d|2[0-3]):[0-5]\d)", RegexOptions.Compiled | RegexOptions.CultureInvariant);
    private static readonly string[] HumanCheckPhrases =
    [
        "captcha", "recaptcha", "smartcaptcha", "не удалось подтвердить", "не робот",
        "проверку на робота", "verify you are human", "verify that you are human",
        "checking your browser", "cf-challenge", "cf-turnstile", "challenge-platform"
    ];

    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(25) };

    public async Task<BilimAccount> LoginAsync(string login, string password, int eduYear, string deviceId, CancellationToken cancellationToken = default)
    {
        using var request = new HttpRequestMessage(HttpMethod.Post, $"{BaseUrl}/api/v2/os/login");
        request.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        request.Headers.TryAddWithoutValidation("x-localization", "ru");
        request.Headers.TryAddWithoutValidation("x-mathrix", deviceId);
        request.Content = new StringContent(JsonSerializer.Serialize(new { login = login.Trim(), password, eduYear }), Encoding.UTF8, "application/json");

        var root = await SendJsonAsync(request, cancellationToken);
        var accessToken = GetString(root, "access_token");
        if (HasFalseSuccess(root) || accessToken.Length == 0)
            throw new BilimClassException(ExtractMessage(root) ?? "BilimClass не принял данные для входа.");

        if (!TryGet(root, "user_info", out var profile) || !TryGet(profile, "studentInfo", out var student))
            throw new BilimClassException("BilimClass вернул неполный профиль ученика.");

        var schoolId = GetInt(profile, "school_id");
        var eduYearFromProfile = eduYear;
        var schoolName = "";
        if (TryGet(profile, "school", out var school))
        {
            schoolName = GetString(school, "name");
            if (TryGet(school, "eduYears", out var years) && years.ValueKind == JsonValueKind.Array)
            {
                foreach (var year in years.EnumerateArray())
                {
                    if (!GetBool(year, "isCurrent")) continue;
                    if (schoolId <= 0) schoolId = GetInt(year, "schoolId");
                    var profileYear = GetInt(year, "eduYear");
                    if (profileYear > 0) eduYearFromProfile = profileYear;
                    break;
                }
            }
        }

        var studentUuid = GetString(student, "studentSchoolUuid");
        if (studentUuid.Length == 0)
            throw new BilimClassException("В этом аккаунте не найден профиль ученика. Нужен ученический аккаунт BilimClass.");
        if (schoolId <= 0)
            throw new BilimClassException("Не удалось определить школу для этого аккаунта.");

        var studentName = GetString(student, "fullname");
        if (studentName.Length == 0)
            studentName = string.Join(' ', new[] { GetString(profile, "firstname"), GetString(profile, "surname") }.Where(part => part.Length > 0));
        var groupName = TryGet(profile, "group", out var group) ? GetString(group, "name") : "";

        return new BilimAccount
        {
            AccessToken = accessToken,
            RefreshToken = GetString(root, "refresh_token"),
            SchoolId = schoolId,
            EduYear = eduYearFromProfile,
            StudentSchoolUuid = studentUuid,
            StudentName = studentName,
            SchoolName = schoolName,
            GroupName = groupName
        };
    }

    public async Task<IReadOnlyList<Lesson>> FetchWeekAsync(BilimAccount account, DateTime date, CancellationToken cancellationToken = default)
    {
        var dateText = date.ToString("dd.MM.yyyy", CultureInfo.InvariantCulture);
        var url = $"{BaseUrl}/api/v4/os/clientoffice/schedule?schoolId={account.SchoolId}&eduYear={account.EduYear}&studentSchoolUuid={Uri.EscapeDataString(account.StudentSchoolUuid)}&date={Uri.EscapeDataString(dateText)}";
        using var request = new HttpRequestMessage(HttpMethod.Get, url);
        request.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
        request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", account.AccessToken);
        request.Headers.TryAddWithoutValidation("x-localization", "ru");
        request.Headers.TryAddWithoutValidation("x-school-id", account.SchoolId.ToString(CultureInfo.InvariantCulture));

        var root = await SendJsonAsync(request, cancellationToken);
        if (!TryGet(root, "data", out var data) || !TryGet(data, "days", out var days) || days.ValueKind != JsonValueKind.Array)
            throw new BilimClassException("BilimClass вернул расписание в незнакомом формате.");

        var monday = date.Date.AddDays(-(((int)date.DayOfWeek + 6) % 7));
        var result = new List<Lesson>();
        var dayIndex = 0;
        foreach (var day in days.EnumerateArray())
        {
            var localDate = ParseApiDate(GetString(day, "dateFormat")) ?? monday.AddDays(dayIndex);
            if (TryGet(day, "schedule", out var entries) && entries.ValueKind == JsonValueKind.Array)
            {
                var lessonIndex = 0;
                foreach (var entry in entries.EnumerateArray())
                {
                    var rawTimes = GetString(entry, "timeslot");
                    var match = TimeRange.Match(rawTimes);
                    var remoteId = GetString(entry, "uuid");
                    if (remoteId.Length == 0) remoteId = $"{dayIndex}-{lessonIndex}";
                    result.Add(new Lesson
                    {
                        Id = $"bc-{localDate:yyyy-MM-dd}-{remoteId}",
                        Subject = GetString(entry, "label") is { Length: > 0 } subject ? subject : "Урок",
                        DayOfWeek = ((int)localDate.DayOfWeek + 6) % 7 + 1,
                        Start = match.Success ? NormalizeTime(match.Groups[1].Value) : "",
                        End = match.Success ? NormalizeTime(match.Groups[2].Value) : "",
                        Room = GetString(entry, "cabinet"),
                        Teacher = GetString(entry, "teacherFio"),
                        Homework = GetString(entry, "homeworkBody"),
                        Source = "bilimclass",
                        Date = localDate.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture)
                    });
                    lessonIndex++;
                }
            }
            dayIndex++;
        }
        return result;
    }

    private async Task<JsonElement> SendJsonAsync(HttpRequestMessage request, CancellationToken cancellationToken)
    {
        try
        {
            using var response = await _http.SendAsync(request, HttpCompletionOption.ResponseContentRead, cancellationToken);
            var body = await response.Content.ReadAsStringAsync(cancellationToken);
            if (IsHumanVerification(body))
                throw new BilimClassException("BilimClass включил проверку «не робот». Приложение не обходит CAPTCHA. Проверьте вход на официальном сайте или в приложении BilimClass, затем попробуйте синхронизацию ещё раз.", needsHumanVerification: true);

            JsonDocument? document = null;
            try { document = JsonDocument.Parse(body); }
            catch (JsonException) { }
            using (document)
            {
                var root = document?.RootElement.Clone() ?? default;
                if (!response.IsSuccessStatusCode)
                {
                    var message = document is null ? null : ExtractMessage(root);
                    if (response.StatusCode == HttpStatusCode.Unauthorized)
                        throw new BilimClassException("Сессия BilimClass истекла. Войдите снова.", needsLogin: true);
                    if ((int)response.StatusCode == 403)
                        throw new BilimClassException(message ?? "BilimClass отклонил запрос. Проверьте вход на официальном сайте.");
                    if ((int)response.StatusCode == 429)
                    {
                        var retryAfter = response.Headers.RetryAfter?.Delta?.TotalSeconds;
                        var wait = retryAfter is > 0 ? $" Повторите через {Math.Ceiling(retryAfter.Value)} сек." : " Подождите и попробуйте позже.";
                        throw new BilimClassException("BilimClass временно ограничил частоту запросов." + wait);
                    }
                    throw new BilimClassException(message ?? $"BilimClass ответил с ошибкой ({(int)response.StatusCode}).");
                }
                if (document is null) throw new BilimClassException("BilimClass вернул некорректный ответ.");
                return root;
            }
        }
        catch (BilimClassException) { throw; }
        catch (OperationCanceledException) when (!cancellationToken.IsCancellationRequested)
        {
            throw new BilimClassException("BilimClass не ответил вовремя. Проверьте интернет и попробуйте позже.");
        }
        catch (HttpRequestException)
        {
            throw new BilimClassException("Нет связи с BilimClass. Проверьте интернет и попробуйте ещё раз.");
        }
    }

    private static bool HasFalseSuccess(JsonElement root) => TryGet(root, "success", out var success) && success.ValueKind == JsonValueKind.False;

    private static bool IsHumanVerification(string body)
    {
        var lowered = body.ToLowerInvariant();
        return HumanCheckPhrases.Any(lowered.Contains);
    }

    private static DateTime? ParseApiDate(string value) => DateTime.TryParseExact(value, "dd.MM.yyyy", CultureInfo.InvariantCulture, DateTimeStyles.None, out var date) ? date.Date : null;

    private static string NormalizeTime(string value) => TimeOnly.TryParse(value, CultureInfo.InvariantCulture, DateTimeStyles.None, out var time) ? time.ToString("HH:mm", CultureInfo.InvariantCulture) : value;

    private static string? ExtractMessage(JsonElement root)
    {
        var message = GetString(root, "message");
        if (message.Length == 0) message = GetString(root, "error");
        if (message.Length == 0 && TryGet(root, "data", out var data)) message = GetString(data, "message");
        return message.Length > 0 ? message[..Math.Min(message.Length, 180)] : null;
    }

    private static bool TryGet(JsonElement element, string key, out JsonElement value)
    {
        if (element.ValueKind == JsonValueKind.Object) return element.TryGetProperty(key, out value);
        value = default;
        return false;
    }

    private static string GetString(JsonElement element, string key) => TryGet(element, key, out var value) && value.ValueKind == JsonValueKind.String ? value.GetString()?.Trim() ?? "" : "";

    private static int GetInt(JsonElement element, string key) => TryGet(element, key, out var value) && value.ValueKind == JsonValueKind.Number && value.TryGetInt32(out var number) ? number : 0;

    private static bool GetBool(JsonElement element, string key) => TryGet(element, key, out var value) && value.ValueKind == JsonValueKind.True;

    public void Dispose() => _http.Dispose();
}

