using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace Nagivka.MollyLesson.Desktop;

internal sealed class ScheduleStorage
{
    private static readonly JsonSerializerOptions JsonOptions = new() { PropertyNameCaseInsensitive = true, WriteIndented = true };
    private readonly string _root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Nagivka", "MollyLesson");

    private string SettingsPath => Path.Combine(_root, "settings.json");
    private string SchedulePath => Path.Combine(_root, "schedule.dat");
    private string AccountPath => Path.Combine(_root, "account.dat");

    public AppSettings LoadSettings()
    {
        try
        {
            if (!File.Exists(SettingsPath)) return new AppSettings();
            return JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(SettingsPath), JsonOptions) ?? new AppSettings();
        }
        catch (IOException) { return new AppSettings(); }
        catch (JsonException) { return new AppSettings(); }
    }

    public void SaveSettings(AppSettings settings) => WriteAtomic(SettingsPath, JsonSerializer.Serialize(settings, JsonOptions));

    public ScheduleDocument LoadSchedule() => LoadProtected<ScheduleDocument>(SchedulePath) ?? new ScheduleDocument();

    public void SaveSchedule(ScheduleDocument schedule) => SaveProtected(SchedulePath, schedule);

    public BilimAccount? LoadAccount() => LoadProtected<BilimAccount>(AccountPath);

    public void SaveAccount(BilimAccount account) => SaveProtected(AccountPath, account);

    public void ClearAccount()
    {
        if (File.Exists(AccountPath)) File.Delete(AccountPath);
    }

    private T? LoadProtected<T>(string path)
    {
        try
        {
            if (!File.Exists(path)) return default;
            var json = Encoding.UTF8.GetString(WindowsDpapi.Unprotect(File.ReadAllBytes(path)));
            return JsonSerializer.Deserialize<T>(json, JsonOptions);
        }
        catch (Exception ex) when (ex is IOException or JsonException or CryptographicException or Win32Exception or InvalidOperationException)
        {
            return default;
        }
    }

    private void SaveProtected<T>(string path, T data)
    {
        var encrypted = WindowsDpapi.Protect(Encoding.UTF8.GetBytes(JsonSerializer.Serialize(data, JsonOptions)));
        Directory.CreateDirectory(_root);
        var temp = path + ".tmp";
        File.WriteAllBytes(temp, encrypted);
        File.Move(temp, path, overwrite: true);
    }

    private void WriteAtomic(string path, string content)
    {
        Directory.CreateDirectory(_root);
        var temp = path + ".tmp";
        File.WriteAllText(temp, content, new UTF8Encoding(encoderShouldEmitUTF8Identifier: false));
        File.Move(temp, path, overwrite: true);
    }
}

internal static class WindowsDpapi
{
    [StructLayout(LayoutKind.Sequential)]
    private struct DataBlob
    {
        public int Size;
        public IntPtr Data;
    }

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CryptProtectData(ref DataBlob input, string? description, IntPtr entropy, IntPtr reserved, IntPtr prompt, uint flags, out DataBlob output);

    [DllImport("crypt32.dll", SetLastError = true, CharSet = CharSet.Unicode)]
    private static extern bool CryptUnprotectData(ref DataBlob input, out IntPtr description, IntPtr entropy, IntPtr reserved, IntPtr prompt, uint flags, out DataBlob output);

    [DllImport("kernel32.dll")]
    private static extern IntPtr LocalFree(IntPtr memory);

    public static byte[] Protect(byte[] value) => Transform(value, protect: true);

    public static byte[] Unprotect(byte[] value) => Transform(value, protect: false);

    private static byte[] Transform(byte[] value, bool protect)
    {
        if (!OperatingSystem.IsWindows()) throw new PlatformNotSupportedException("Windows DPAPI is required.");
        var inputMemory = Marshal.AllocHGlobal(value.Length);
        Marshal.Copy(value, 0, inputMemory, value.Length);
        var input = new DataBlob { Size = value.Length, Data = inputMemory };
        DataBlob output = default;
        IntPtr description = IntPtr.Zero;
        try
        {
            var success = protect
                ? CryptProtectData(ref input, "MollyLesson protected local data", IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, 0, out output)
                : CryptUnprotectData(ref input, out description, IntPtr.Zero, IntPtr.Zero, IntPtr.Zero, 0, out output);
            if (!success) throw new Win32Exception(Marshal.GetLastWin32Error());
            var result = new byte[output.Size];
            Marshal.Copy(output.Data, result, 0, output.Size);
            return result;
        }
        finally
        {
            Marshal.FreeHGlobal(inputMemory);
            if (output.Data != IntPtr.Zero) LocalFree(output.Data);
            if (description != IntPtr.Zero) LocalFree(description);
        }
    }
}

