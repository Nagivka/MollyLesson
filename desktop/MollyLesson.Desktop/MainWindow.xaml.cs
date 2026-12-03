using Microsoft.Win32;
using System.Collections.ObjectModel;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Net.Http;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;

namespace Nagivka.MollyLesson.Desktop;

public sealed class LessonCardViewModel
{
    public string Id { get; init; } = "";
    public string Subject { get; init; } = "";
    public string Start { get; init; } = "";
    public string End { get; init; } = "";
    public string Details { get; init; } = "";
    public string Homework { get; init; } = "";
    public string Badge { get; init; } = "";
    public Visibility BadgeVisibility { get; init; }
    public Brush CardBrush { get; init; } = Brushes.Transparent;
    public string Summary { get; init; } = "";
}

public sealed class ManualLessonCardViewModel
{
    public string Id { get; init; } = "";
    public string Subject { get; init; } = "";
    public string Summary { get; init; } = "";
}

public partial class MainWindow : Window
{
    private static readonly CultureInfo Russian = CultureInfo.GetCultureInfo("ru-RU");
    private readonly ScheduleStorage _storage = new();
    private readonly BilimClassClient _bilim = new();
    private readonly DispatcherTimer _clockTimer = new() { Interval = TimeSpan.FromSeconds(30) };
    private readonly DispatcherTimer _syncTimer = new() { Interval = TimeSpan.FromMinutes(1) };
    private AppSettings _settings;
    private ScheduleDocument _schedule;
    private BilimAccount? _account;
    private DateTime _selectedDate = DateTime.Today;
    private bool _loadingSettings;
    private bool _isSyncing;

    public ObservableCollection<LessonCardViewModel> LessonCards { get; } = [];
    public ObservableCollection<ManualLessonCardViewModel> ManualLessonCards { get; } = [];

    public MainWindow()
    {
        InitializeComponent();
        DataContext = this;
        _settings = _storage.LoadSettings();
        if (string.IsNullOrWhiteSpace(_settings.DeviceId)) _settings.DeviceId = Guid.NewGuid().ToString();
        _schedule = _storage.LoadSchedule();
        _account = _storage.LoadAccount();
        _clockTimer.Tick += (_, _) => UpdateWidget();
        _syncTimer.Tick += async (_, _) =>
        {
            if (_account is not null && !_isSyncing && (_settings.LastSyncUtc is null || DateTime.UtcNow - _settings.LastSyncUtc.Value > TimeSpan.FromHours(1)))
                await RefreshScheduleAsync(silent: true);
        };
        ApplySettingsToControls();
    }

    private async void Window_Loaded(object sender, RoutedEventArgs e)
    {
        PlaceWindow();
        _clockTimer.Start();
        _syncTimer.Start();
        UpdateAccountControls();
        UpdateWidget();
        if (_account is not null && (_settings.LastSyncUtc is null || DateTime.UtcNow - _settings.LastSyncUtc.Value > TimeSpan.FromMinutes(45)))
            await RefreshScheduleAsync(silent: true);
    }

    private void Window_Closing(object? sender, System.ComponentModel.CancelEventArgs e)
    {
        _clockTimer.Stop();
        _syncTimer.Stop();
        _settings.WindowLeft = Left;
        _settings.WindowTop = Top;
        SaveSettings();
        _bilim.Dispose();
    }

    private void PlaceWindow()
    {
        Width = _settings.Compact ? 340 : 372;
        Height = _settings.Compact ? 590 : 690;
        Topmost = _settings.AlwaysOnTop;
        Opacity = Math.Clamp(_settings.Opacity, 0.78, 1.0);
        var work = SystemParameters.WorkArea;
        if (_settings.WindowLeft < 0 || _settings.WindowTop < 0)
        {
            Left = work.Right - Width - 22;
            Top = work.Top + 30;
        }
        else
        {
            Left = Math.Clamp(_settings.WindowLeft, work.Left, Math.Max(work.Left, work.Right - Width));
            Top = Math.Clamp(_settings.WindowTop, work.Top, Math.Max(work.Top, work.Bottom - Height));
        }
    }

    private void ApplySettingsToControls()
    {
        _loadingSettings = true;
        SelectComboItem(PaletteCombo, _settings.Palette);
        SelectComboItem(ThemeCombo, _settings.Theme);
        ShowRoomCheck.IsChecked = _settings.ShowRoom;
        ShowTeacherCheck.IsChecked = _settings.ShowTeacher;
        AlwaysOnTopCheck.IsChecked = _settings.AlwaysOnTop;
        CompactCheck.IsChecked = _settings.Compact;
        AutoStartCheck.IsChecked = _settings.AutoStart;
        OpacitySlider.Value = Math.Clamp(_settings.Opacity, 0.78, 1.0);
        _loadingSettings = false;
        ApplyAppearance();
    }

    private static void SelectComboItem(ComboBox combo, string tag)
    {
        combo.SelectedItem = combo.Items.OfType<ComboBoxItem>().FirstOrDefault(item => string.Equals(item.Tag?.ToString(), tag, StringComparison.OrdinalIgnoreCase))
            ?? combo.Items.OfType<ComboBoxItem>().FirstOrDefault();
    }

    private void ApplyAppearance()
    {
        var palette = Palette.All.FirstOrDefault(item => item.Name == _settings.Palette) ?? Palette.All[0];
        var dark = _settings.Theme switch
        {
            "Dark" => true,
            "Light" => false,
            _ => IsSystemDark()
        };
        SetBrush("AccentBrush", palette.Accent);
        SetBrush("AccentSoftBrush", palette.AccentSoft);
        SetBrush("OnAccentBrush", palette.OnAccent);
        SetBrush("SurfaceBrush", dark ? palette.DarkSurface : palette.LightSurface);
        SetBrush("SurfaceContainerBrush", dark ? palette.DarkContainer : palette.LightContainer);
        SetBrush("SurfaceContainerHighBrush", dark ? palette.DarkHigh : palette.LightHigh);
        SetBrush("OnSurfaceBrush", dark ? palette.DarkText : palette.LightText);
        SetBrush("OnSurfaceVariantBrush", dark ? palette.DarkSubtext : palette.LightSubtext);
        SetBrush("OutlineBrush", dark ? palette.DarkOutline : palette.LightOutline);
        if (IsLoaded)
        {
            Topmost = _settings.AlwaysOnTop;
            Opacity = Math.Clamp(_settings.Opacity, 0.78, 1.0);
            Width = _settings.Compact ? 340 : 372;
            Height = _settings.Compact ? 590 : 690;
            UpdateWidget();
        }
    }

    private void SetBrush(string key, string value)
    {
        if (ColorConverter.ConvertFromString(value) is Color color)
            Application.Current.Resources[key] = new SolidColorBrush(color);
    }

    private static bool IsSystemDark()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            return key?.GetValue("AppsUseLightTheme") is int value && value == 0;
        }
        catch (System.Security.SecurityException) { return false; }
    }

    private void UpdateAccountControls()
    {
        var connected = _account is not null;
        DisconnectButton.Visibility = connected ? Visibility.Visible : Visibility.Collapsed;
        ConnectButton.Content = connected ? "Переподключить" : "Войти и синхронизировать";
        if (_account is null)
        {
            AccountStatus.Text = "Не подключён. Пароль не сохраняется.";
            AccountCaption.Text = "Расписание уроков";
        }
        else
        {
            var identity = string.Join(" · ", new[] { _account.StudentName, _account.GroupName }.Where(value => !string.IsNullOrWhiteSpace(value)));
            AccountStatus.Text = identity.Length > 0 ? $"Подключён: {identity}" : "BilimClass подключён";
            AccountCaption.Text = _account.GroupName.Length > 0 ? _account.GroupName : "BilimClass подключён";
        }
        RefreshManualLessonCards();
    }

    private void UpdateWidget()
    {
        if (!IsLoaded) return;
        DateTitle.Text = _selectedDate.ToString("dddd, d MMMM", Russian);
        DateSubtitle.Text = _selectedDate.Date == DateTime.Today ? "РАСПИСАНИЕ НА СЕГОДНЯ" : "РАСПИСАНИЕ НА ДЕНЬ";

        var lessons = GetLessonsForDate(_selectedDate)
            .OrderBy(lesson => ParseTime(lesson.Start) ?? new TimeOnly(23, 59))
            .ThenBy(lesson => lesson.Subject, StringComparer.CurrentCultureIgnoreCase)
            .ToList();
        var now = TimeOnly.FromDateTime(DateTime.Now);
        var current = _selectedDate.Date == DateTime.Today
            ? lessons.FirstOrDefault(lesson => ParseTime(lesson.Start) is { } start && ParseTime(lesson.End) is { } end && now >= start && now < end)
            : null;
        var next = _selectedDate.Date == DateTime.Today
            ? lessons.FirstOrDefault(lesson => ParseTime(lesson.Start) is { } start && start > now)
            : lessons.FirstOrDefault();

        LessonCards.Clear();
        foreach (var lesson in lessons)
        {
            var isCurrent = current?.Id == lesson.Id;
            var isNext = !isCurrent && next?.Id == lesson.Id;
            var details = new List<string>();
            if (_settings.ShowRoom && !string.IsNullOrWhiteSpace(lesson.Room)) details.Add($"Каб. {lesson.Room}");
            if (_settings.ShowTeacher && !string.IsNullOrWhiteSpace(lesson.Teacher)) details.Add(lesson.Teacher);
            var homework = string.IsNullOrWhiteSpace(lesson.Homework) ? "" : "ДЗ: " + TrimText(lesson.Homework, 110);
            var brush = (Brush)FindResource(isCurrent ? "AccentSoftBrush" : "SurfaceContainerBrush");
            LessonCards.Add(new LessonCardViewModel
            {
                Id = lesson.Id,
                Subject = lesson.Subject,
                Start = FormatTime(lesson.Start),
                End = FormatTime(lesson.End),
                Details = details.Count == 0 ? (lesson.Source == "bilimclass" ? "BilimClass" : "") : string.Join(" · ", details),
                Homework = homework,
                Badge = isCurrent ? "СЕЙЧАС" : isNext ? "ДАЛЬШЕ" : "",
                BadgeVisibility = isCurrent || isNext ? Visibility.Visible : Visibility.Collapsed,
                CardBrush = brush
            });
        }

        LessonCount.Text = lessons.Count == 1 ? "1 урок" : lessons.Count is >= 2 and <= 4 ? $"{lessons.Count} урока" : $"{lessons.Count} уроков";
        EmptyState.Visibility = lessons.Count == 0 ? Visibility.Visible : Visibility.Collapsed;
        EmptyTitle.Text = _selectedDate.Date == DateTime.Today ? "На сегодня уроков нет" : "На этот день уроков нет";
        EmptyDescription.Text = _account is null
            ? "Подключите BilimClass или добавьте урок вручную."
            : "Добавьте урок вручную или проверьте расписание BilimClass.";

        UpdateSummary(current, next, lessons, now);
        if (_settings.LastSyncUtc is { } sync)
            SyncStatus.Text = $"Последняя синхронизация: {sync.ToLocalTime():HH:mm}";
        else if (_account is not null)
            SyncStatus.Text = "Нажмите «Обновить», чтобы получить расписание.";
        else
            SyncStatus.Text = "Расписание хранится только на этом компьютере.";
    }

    private void UpdateSummary(Lesson? current, Lesson? next, IReadOnlyList<Lesson> lessons, TimeOnly now)
    {
        if (lessons.Count == 0)
        {
            SummaryEyebrow.Text = "ПЛАН НА ДЕНЬ";
            SummarySubject.Text = "Свободный день";
            SummaryDetails.Text = "Добавьте уроки или подключите BilimClass.";
            SummaryCountdown.Text = "";
            return;
        }

        if (_selectedDate.Date != DateTime.Today)
        {
            var first = lessons.First();
            SummaryEyebrow.Text = "ПЕРВЫЙ УРОК";
            SummarySubject.Text = first.Subject;
            SummaryDetails.Text = $"{FormatTime(first.Start)}–{FormatTime(first.End)}";
            SummaryCountdown.Text = "";
            return;
        }

        if (current is not null)
        {
            var end = ParseTime(current.End);
            var minutes = end is { } value ? Math.Max(0, (int)Math.Ceiling((value - now).TotalMinutes)) : 0;
            SummaryEyebrow.Text = "ИДЁТ СЕЙЧАС";
            SummarySubject.Text = current.Subject;
            SummaryDetails.Text = $"{FormatTime(current.Start)}–{FormatTime(current.End)}";
            SummaryCountdown.Text = minutes > 0 ? $"До конца {minutes} мин." : "Скоро конец урока";
            return;
        }

        if (next is not null)
        {
            var start = ParseTime(next.Start);
            var minutes = start is { } value ? Math.Max(0, (int)Math.Ceiling((value - now).TotalMinutes)) : 0;
            SummaryEyebrow.Text = "СЛЕДУЮЩИЙ УРОК";
            SummarySubject.Text = next.Subject;
            SummaryDetails.Text = $"{FormatTime(next.Start)}–{FormatTime(next.End)}";
            SummaryCountdown.Text = minutes == 0 ? "Начинается сейчас" : $"Начнётся через {FormatDuration(minutes)}";
            return;
        }

        SummaryEyebrow.Text = "НА СЕГОДНЯ";
        SummarySubject.Text = "Уроки закончились";
        SummaryDetails.Text = "Можно выдохнуть — до завтра свободно.";
        SummaryCountdown.Text = "";
    }

    private List<Lesson> GetLessonsForDate(DateTime date)
    {
        var isoDay = ((int)date.DayOfWeek + 6) % 7 + 1;
        return _schedule.ManualLessons.Where(lesson => lesson.DayOfWeek == isoDay)
            .Concat(_schedule.BilimLessons.Where(lesson =>
                !string.IsNullOrWhiteSpace(lesson.Date)
                    ? DateTime.TryParseExact(lesson.Date, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var lessonDate) && lessonDate.Date == date.Date
                    : lesson.DayOfWeek == isoDay))
            .ToList();
    }

    private void RefreshManualLessonCards()
    {
        ManualLessonCards.Clear();
        foreach (var lesson in _schedule.ManualLessons.OrderBy(item => item.DayOfWeek).ThenBy(item => ParseTime(item.Start)))
        {
            var day = new[] { "", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс" }.ElementAtOrDefault(lesson.DayOfWeek) ?? "";
            var summary = $"{day} · {FormatTime(lesson.Start)}–{FormatTime(lesson.End)}";
            if (!string.IsNullOrWhiteSpace(lesson.Room)) summary += $" · {lesson.Room}";
            ManualLessonCards.Add(new ManualLessonCardViewModel { Id = lesson.Id, Subject = lesson.Subject, Summary = summary });
        }
    }

    private async Task RefreshScheduleAsync(bool silent)
    {
        if (_isSyncing) return;
        if (_account is null)
        {
            if (!silent)
            {
                ShowSettings();
                AccountStatus.Text = "Сначала подключите ученический аккаунт BilimClass.";
            }
            return;
        }

        _isSyncing = true;
        RefreshButton.IsEnabled = false;
        RefreshButton.Content = "Загружаю…";
        SyncStatus.Text = "Подключаюсь к BilimClass…";
        try
        {
            var fresh = await _bilim.FetchWeekAsync(_account, _selectedDate);
            var monday = WeekStart(_selectedDate);
            _schedule.BilimLessons = _schedule.BilimLessons
                .Where(lesson => lesson.Date is null || !DateTime.TryParseExact(lesson.Date, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var lessonDate) || WeekStart(lessonDate) != monday)
                .Concat(fresh)
                .ToList();
            _storage.SaveSchedule(_schedule);
            _settings.LastSyncUtc = DateTime.UtcNow;
            SaveSettings();
            SyncStatus.Text = fresh.Count == 0 ? "Синхронизация завершена: расписание пустое." : $"Синхронизировано уроков: {fresh.Count}.";
            if (!silent) AccountStatus.Text = _account.StudentName.Length > 0 ? $"Готово: {_account.StudentName}" : "Синхронизация завершена.";
        }
        catch (BilimClassException ex)
        {
            SyncStatus.Text = ex.Message;
            if (!silent) AccountStatus.Text = ex.Message;
            if (ex.NeedsLogin)
            {
                _storage.ClearAccount();
                _account = null;
                UpdateAccountControls();
            }
        }
        catch (Exception ex) when (ex is HttpRequestException or IOException or TaskCanceledException or System.Security.Cryptography.CryptographicException)
        {
            SyncStatus.Text = "Не удалось синхронизировать расписание. Проверьте интернет и попробуйте ещё раз.";
            if (!silent) AccountStatus.Text = SyncStatus.Text;
        }
        finally
        {
            _isSyncing = false;
            RefreshButton.IsEnabled = true;
            RefreshButton.Content = "↻  Обновить";
            UpdateWidget();
        }
    }

    private async void ConnectButton_Click(object sender, RoutedEventArgs e)
    {
        var login = LoginBox.Text.Trim();
        var password = PasswordBox.Password;
        if (login.Length == 0 || password.Length == 0)
        {
            AccountStatus.Text = "Введите логин и пароль BilimClass.";
            return;
        }

        ConnectButton.IsEnabled = false;
        ConnectButton.Content = "Выполняю вход…";
        AccountStatus.Text = "Проверяю учётные данные…";
        try
        {
            var academicYear = DateTime.Today.Month >= 8 ? DateTime.Today.Year : DateTime.Today.Year - 1;
            var account = await _bilim.LoginAsync(login, password, academicYear, _settings.DeviceId);
            _storage.SaveAccount(account);
            _account = account;
            PasswordBox.Clear();
            LoginBox.Clear();
            UpdateAccountControls();
            await RefreshScheduleAsync(silent: false);
        }
        catch (BilimClassException ex)
        {
            AccountStatus.Text = ex.Message;
            PasswordBox.Clear();
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or System.Security.Cryptography.CryptographicException or IOException)
        {
            AccountStatus.Text = "Не удалось выполнить вход. Проверьте интернет и попробуйте ещё раз.";
            PasswordBox.Clear();
        }
        finally
        {
            ConnectButton.IsEnabled = true;
            ConnectButton.Content = _account is null ? "Войти и синхронизировать" : "Переподключить";
        }
    }

    private void DisconnectButton_Click(object sender, RoutedEventArgs e)
    {
        _storage.ClearAccount();
        _account = null;
        UpdateAccountControls();
        AccountStatus.Text = "Аккаунт отключён. Сохранённое расписание осталось на этом компьютере.";
        UpdateWidget();
    }

    private void AddLessonButton_Click(object sender, RoutedEventArgs e)
    {
        var subject = SubjectBox.Text.Trim();
        if (subject.Length == 0)
        {
            ManualScheduleStatus.Text = "Укажите название предмета.";
            return;
        }
        if (!TryParseTime(StartBox.Text, out var start) || !TryParseTime(EndBox.Text, out var end) || end <= start)
        {
            ManualScheduleStatus.Text = "Проверьте время: конец должен быть позже начала, формат 08:00.";
            return;
        }
        var dayTag = (DayCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString();
        if (!int.TryParse(dayTag, out var day)) day = 1;

        _schedule.ManualLessons.Add(new Lesson
        {
            Id = Guid.NewGuid().ToString("N"),
            Subject = subject,
            DayOfWeek = day,
            Start = start.ToString("HH:mm", CultureInfo.InvariantCulture),
            End = end.ToString("HH:mm", CultureInfo.InvariantCulture),
            Room = RoomBox.Text.Trim(),
            Teacher = TeacherBox.Text.Trim(),
            Source = "manual"
        });
        _storage.SaveSchedule(_schedule);
        SubjectBox.Clear();
        RoomBox.Clear();
        TeacherBox.Clear();
        ManualScheduleStatus.Text = "Урок добавлен.";
        RefreshManualLessonCards();
        UpdateWidget();
    }

    private void DeleteLessonButton_Click(object sender, RoutedEventArgs e)
    {
        if (sender is not Button { Tag: string id }) return;
        _schedule.ManualLessons.RemoveAll(lesson => lesson.Id == id);
        _storage.SaveSchedule(_schedule);
        RefreshManualLessonCards();
        UpdateWidget();
    }

    private void Appearance_Changed(object sender, SelectionChangedEventArgs e)
    {
        if (_loadingSettings || !IsLoaded) return;
        _settings.Palette = (PaletteCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString() ?? _settings.Palette;
        _settings.Theme = (ThemeCombo.SelectedItem as ComboBoxItem)?.Tag?.ToString() ?? _settings.Theme;
        SaveSettings();
        ApplyAppearance();
    }

    private void Appearance_CheckChanged(object sender, RoutedEventArgs e)
    {
        if (_loadingSettings || !IsLoaded) return;
        _settings.ShowRoom = ShowRoomCheck.IsChecked == true;
        _settings.ShowTeacher = ShowTeacherCheck.IsChecked == true;
        _settings.AlwaysOnTop = AlwaysOnTopCheck.IsChecked == true;
        _settings.Compact = CompactCheck.IsChecked == true;
        _settings.AutoStart = AutoStartCheck.IsChecked == true;
        try
        {
            SetAutoStart(_settings.AutoStart);
            SaveSettings();
            ApplyAppearance();
        }
        catch (Exception ex) when (ex is UnauthorizedAccessException or System.Security.SecurityException or IOException)
        {
            _settings.AutoStart = false;
            _loadingSettings = true;
            AutoStartCheck.IsChecked = false;
            _loadingSettings = false;
            ManualScheduleStatus.Text = "Windows не разрешил изменить автозапуск.";
        }
    }

    private void OpacitySlider_Changed(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_loadingSettings || !IsLoaded) return;
        _settings.Opacity = e.NewValue;
        Opacity = e.NewValue;
        SaveSettings();
    }

    private static void SetAutoStart(bool enabled)
    {
        using var key = Registry.CurrentUser.CreateSubKey(@"Software\Microsoft\Windows\CurrentVersion\Run");
        if (key is null) throw new IOException("Не удалось открыть раздел автозапуска.");
        const string valueName = "MollyLesson";
        if (enabled)
        {
            var executable = Environment.ProcessPath;
            if (string.IsNullOrWhiteSpace(executable)) throw new IOException("Путь к приложению не определён.");
            var entryAssembly = Path.Combine(AppContext.BaseDirectory, "MollyLesson.Desktop.dll");
            var command = Path.GetFileNameWithoutExtension(executable).Equals("dotnet", StringComparison.OrdinalIgnoreCase) && !string.IsNullOrWhiteSpace(entryAssembly)
                ? $"\"{executable}\" \"{entryAssembly}\""
                : $"\"{executable}\"";
            key.SetValue(valueName, command);
        }
        else key.DeleteValue(valueName, throwOnMissingValue: false);
    }

    private void ShowSettings()
    {
        WidgetView.Visibility = Visibility.Collapsed;
        SettingsView.Visibility = Visibility.Visible;
        RefreshManualLessonCards();
        UpdateAccountControls();
    }

    private void SettingsButton_Click(object sender, RoutedEventArgs e) => ShowSettings();

    private void BackButton_Click(object sender, RoutedEventArgs e)
    {
        SettingsView.Visibility = Visibility.Collapsed;
        WidgetView.Visibility = Visibility.Visible;
        UpdateWidget();
    }

    private void PreviousDayButton_Click(object sender, RoutedEventArgs e) { _selectedDate = _selectedDate.AddDays(-1); UpdateWidget(); }
    private void NextDayButton_Click(object sender, RoutedEventArgs e) { _selectedDate = _selectedDate.AddDays(1); UpdateWidget(); }
    private void TodayButton_Click(object sender, RoutedEventArgs e) { _selectedDate = DateTime.Today; UpdateWidget(); }
    private async void RefreshButton_Click(object sender, RoutedEventArgs e) => await RefreshScheduleAsync(silent: false);

    private void SupportButton_Click(object sender, RoutedEventArgs e)
    {
        try { Process.Start(new ProcessStartInfo("https://t.me/BilimClassHelpBot") { UseShellExecute = true }); }
        catch (System.ComponentModel.Win32Exception) { AccountStatus.Text = "Не удалось открыть браузер. Найдите @BilimClassHelpBot в Telegram."; }
    }

    private void MinimizeButton_Click(object sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;
    private void CloseButton_Click(object sender, RoutedEventArgs e) => Close();

    private void Header_MouseLeftButtonDown(object sender, System.Windows.Input.MouseButtonEventArgs e)
    {
        if (e.ButtonState == System.Windows.Input.MouseButtonState.Pressed) DragMove();
    }

    private void SaveSettings()
    {
        try { _storage.SaveSettings(_settings); }
        catch (IOException) { SyncStatus.Text = "Не удалось сохранить настройки."; }
    }

    private static DateTime WeekStart(DateTime date) => date.Date.AddDays(-(((int)date.DayOfWeek + 6) % 7));

    private static TimeOnly? ParseTime(string value) => TryParseTime(value, out var result) ? result : null;

    private static bool TryParseTime(string value, out TimeOnly time) => TimeOnly.TryParseExact(value.Trim(), ["H:mm", "HH:mm"], CultureInfo.InvariantCulture, DateTimeStyles.None, out time);

    private static string FormatTime(string value) => ParseTime(value)?.ToString("HH:mm", CultureInfo.InvariantCulture) ?? "—:—";

    private static string FormatDuration(int minutes) => minutes >= 60 ? $"{minutes / 60} ч {minutes % 60} мин." : $"{minutes} мин.";

    private static string TrimText(string value, int max) => value.Length <= max ? value : value[..(max - 1)].TrimEnd() + "…";
}

