using System.IO;
using System.Text.Json;

namespace SmartWheel;

/// <summary>Настройки руля. Хранятся в %AppData%\SmartWheel\settings.json.</summary>
public sealed class Settings
{
    /// <summary>Угол телефона (градусы), при котором руль в упоре.</summary>
    public float MaxAngle { get; set; } = 90f;
    /// <summary>Мёртвая зона в процентах от хода.</summary>
    public float Deadzone { get; set; } = 2f;
    /// <summary>Кривая отклика: 1 = линейная, больше = мягче у центра, меньше = острее.</summary>
    public float Curve { get; set; } = 1f;
    /// <summary>Сглаживание (постоянная времени фильтра), мс. 0 = выключено.</summary>
    public float SmoothingMs { get; set; } = 15f;
    public bool Invert { get; set; }
    /// <summary>Множитель скорости курсора мыши от сенсорного поля телефона.</summary>
    public float MouseSpeed { get; set; } = 1.5f;

    static string FilePath => System.IO.Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "SmartWheel", "settings.json");

    public static Settings Load()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                var s = JsonSerializer.Deserialize<Settings>(File.ReadAllText(FilePath)) ?? new Settings();
                s.MaxAngle = Math.Clamp(s.MaxAngle, 30f, 180f);
                s.Deadzone = Math.Clamp(s.Deadzone, 0f, 30f);
                s.Curve = Math.Clamp(s.Curve, 0.5f, 3f);
                s.SmoothingMs = Math.Clamp(s.SmoothingMs, 0f, 100f);
                s.MouseSpeed = Math.Clamp(s.MouseSpeed, 0.3f, 5f);
                return s;
            }
        }
        catch { }
        return new Settings();
    }

    public void Save()
    {
        try
        {
            Directory.CreateDirectory(System.IO.Path.GetDirectoryName(FilePath)!);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch { }
    }
}
