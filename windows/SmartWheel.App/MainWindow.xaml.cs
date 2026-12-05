using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Media;
using System.Windows.Threading;

namespace SmartWheel;

public partial class MainWindow : Window
{
    readonly Settings _settings = Settings.Load();
    readonly Engine _engine;
    readonly DispatcherTimer _ui = new() { Interval = TimeSpan.FromMilliseconds(33) };
    readonly Border[] _boxes;
    readonly ToggleButton[] _tbs;
    bool _loading = true;
    bool _dirty;
    int _tick;

    static readonly Brush OnBrush = new SolidColorBrush(Color.FromRgb(0xFF, 0x5A, 0x1F));
    static readonly Brush OffBrush = new SolidColorBrush(Color.FromRgb(0x33, 0x33, 0x33));

    public MainWindow()
    {
        InitializeComponent();
        _engine = new Engine(_settings);
        _boxes = new[] { B0, B1, B2, B3, B4, B5 };
        _tbs = new[] { TB0, TB1, TB2, TB3, TB4, TB5 };

        SMax.Value = _settings.MaxAngle;
        SDead.Value = _settings.Deadzone;
        SCurve.Value = _settings.Curve;
        SSmooth.Value = _settings.SmoothingMs;
        SMouse.Value = _settings.MouseSpeed;
        ChkInvert.IsChecked = _settings.Invert;
        _loading = false;
        UpdateLabels();

        TxtIps.Text = "Введите на телефоне один из адресов:\n" + Engine.GetLocalIps();
        _engine.Start();

        _ui.Tick += (_, _) => Refresh();
        _ui.Start();
        Closing += (_, _) =>
        {
            _ui.Stop();
            _settings.Save();
            _engine.Dispose();
        };
    }

    // ---------- настройки ----------
    void ApplySettings()
    {
        if (_loading) return;
        _settings.MaxAngle = (float)SMax.Value;
        _settings.Deadzone = (float)SDead.Value;
        _settings.Curve = (float)Math.Round(SCurve.Value, 1);
        _settings.SmoothingMs = (float)SSmooth.Value;
        _settings.MouseSpeed = (float)Math.Round(SMouse.Value, 1);
        _settings.Invert = ChkInvert.IsChecked == true;
        UpdateLabels();
        _dirty = true;
    }

    void UpdateLabels()
    {
        LblMax.Text = $"{SMax.Value:F0}°";
        LblDead.Text = $"{SDead.Value:F0}%";
        LblCurve.Text = $"{SCurve.Value:F1}";
        LblSmooth.Text = $"{SSmooth.Value:F0} мс";
        LblMouse.Text = $"x{SMouse.Value:F1}";
    }

    void OnSlider(object sender, RoutedPropertyChangedEventArgs<double> e) => ApplySettings();
    void OnCheck(object sender, RoutedEventArgs e) => ApplySettings();

    void OnReset(object sender, RoutedEventArgs e)
    {
        var d = new Settings();
        _loading = true;
        SMax.Value = d.MaxAngle;
        SDead.Value = d.Deadzone;
        SCurve.Value = d.Curve;
        SSmooth.Value = d.SmoothingMs;
        SMouse.Value = d.MouseSpeed;
        ChkInvert.IsChecked = d.Invert;
        _loading = false;
        ApplySettings();
    }

    void OnTestRumble(object sender, RoutedEventArgs e) => _engine.TestRumble(700);

    // ---------- тестовый режим ----------
    void OnTestToggle(object sender, RoutedEventArgs e) => _engine.TestMode = ChkTest.IsChecked == true;

    void OnTestSlider(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        if (_loading) return;
        _engine.TestSteer = (float)TSteer.Value;
        _engine.TestThrottle = (byte)Math.Clamp(TThr.Value, 0, 255);
        _engine.TestBrake = (byte)Math.Clamp(TBrk.Value, 0, 255);
    }

    void OnTestButton(object sender, RoutedEventArgs e)
    {
        ushort mask = 0;
        for (int i = 0; i < _tbs.Length; i++)
            if (_tbs[i].IsChecked == true) mask |= (ushort)(1 << i);
        _engine.TestButtons = mask;
    }

    // ---------- обновление экрана ----------
    void Refresh()
    {
        var e = _engine;
        bool conn = e.Connected;

        if (e.NetError != null)
        {
            StatusDot.Fill = Brushes.OrangeRed;
            StatusText.Text = "Порт 9876 занят (закройте другую копию программы): " + e.NetError;
        }
        else
        {
            StatusDot.Fill = conn ? Brushes.LimeGreen : Brushes.OrangeRed;
            StatusText.Text = conn ? "Телефон подключён" : "Ожидание телефона...";
        }

        PadText.Text = e.PadOk
            ? "Виртуальный геймпад Xbox 360: активен"
            : "Виртуальный геймпад НЕ создан: " + (e.PadError ?? "неизвестная ошибка") + ". Установите драйвер ViGEmBus и перезапустите программу.";

        float steer = e.Steer;
        SteerBar.Value = steer;
        TxtAngle.Text = e.StickMode ? $"Виртуальный стик: {e.RawAngle * 100f:F0}%" : $"Угол телефона: {e.RawAngle:F1}°";
        TxtSteer.Text = $"Руль после обработки: {steer * 100f:F0}%   (ось {(int)Math.Round(steer * 32767f)})";

        BrkBar.Value = e.Brake;
        ThrBar.Value = e.Throttle;
        TxtBrk.Text = $"{e.Brake * 100 / 255}%  ({e.Brake})";
        TxtThr.Text = $"{e.Throttle * 100 / 255}%  ({e.Throttle})";

        ushort b = e.Buttons;
        for (int i = 0; i < _boxes.Length; i++)
            _boxes[i].Background = (b & (1 << i)) != 0 ? OnBrush : OffBrush;

        TxtBt.Text = e.BtError != null ? "Bluetooth недоступен: " + e.BtError : e.BtStatus;

        string[] extraNames = { "Back", "Start", "Вверх", "Вниз", "Влево", "Вправо", "L3", "R3", "ЛКМ", "ПКМ" };
        var pressed = new List<string>();
        for (int i = 0; i < extraNames.Length; i++)
            if ((b & (1 << (6 + i))) != 0) pressed.Add(extraNames[i]);
        TxtExtra.Text = pressed.Count > 0 ? "Нажато: " + string.Join(", ", pressed) : "";
        TxtStick.Text = e.StickMode
            ? (e.StickY != 0f ? $"Левый стик Y (меню): {e.StickY * 100f:F0}%" : "")
            : (e.StickX != 0f || e.StickY != 0f ? $"Правый стик (камера): X {e.StickX * 100f:F0}%, Y {e.StickY * 100f:F0}%" : "");

        TxtRumble.Text = $"Вибрация от игры: большой мотор {e.RumbleLarge}, малый {e.RumbleSmall}";

        TxtStats.Text = $"{e.PacketsPerSec} пак/с    макс. пауза {e.MaxGapMs:F1} мс    потеряно {e.Lost}    рывков>50мс {e.Spikes}";

        if (_dirty && ++_tick % 30 == 0)
        {
            _settings.Save();
            _dirty = false;
        }
    }
}
