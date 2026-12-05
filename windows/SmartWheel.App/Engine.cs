using System.Diagnostics;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Targets;
using Nefarius.ViGEm.Client.Targets.Xbox360;

namespace SmartWheel;

/// <summary>
/// Приём UDP от телефона (Wi-Fi или USB-модем), обработка руля (мёртвая зона, кривая, сглаживание)
/// и вывод в виртуальный геймпад Xbox 360.
/// Пакет 24 байта (little-endian): 'S','W', версия=2, тип, seq u32, время_мкс u32,
/// руль float (градусы), газ u8, тормоз u8, кнопки u16, резерв u32.
/// </summary>
public sealed class Engine : IDisposable
{
    public const int Port = 9876;
    const int PacketSize = 24;

    static readonly Xbox360Button[] ButtonMap =
    {
        Xbox360Button.A, Xbox360Button.B, Xbox360Button.X,
        Xbox360Button.Y, Xbox360Button.LeftShoulder, Xbox360Button.RightShoulder,
        Xbox360Button.Back, Xbox360Button.Start,
        Xbox360Button.Up, Xbox360Button.Down, Xbox360Button.Left, Xbox360Button.Right,
        Xbox360Button.LeftThumb, Xbox360Button.RightThumb
    };

    readonly Settings _s;
    UdpClient? _udp;
    Thread? _thread;
    volatile bool _run;
    ViGEmClient? _vigem;
    IXbox360Controller? _pad;
    readonly object _padLock = new();
    System.Threading.Timer? _timer;

    long _window;
    long _maxGapUs;
    long _lastTick;
    int _ticks;
    volatile bool _idleApplied;
    float _filt;

    readonly object _procLock = new();
    uint _last;
    bool _first = true;
    long _lastTs;
    ushort _prevMouseBtn;
    float _mouseRemX, _mouseRemY;
    BtServer? _bt;

    // --- Состояние для окна ---
    public string? PadError { get; private set; }
    public string? NetError { get; private set; }
    public bool PadOk => _pad != null;
    public string BtStatus => _bt?.Status ?? "Bluetooth: не запущен";
    public bool Connected => Environment.TickCount64 - Interlocked.Read(ref _lastTick) < 500;

    public float RawAngle;           // угол телефона, градусы
    public float Steer;              // руль после обработки, -1..1 (то, что идёт в геймпад)
    public byte Throttle, Brake;     // то, что идёт в геймпад
    public ushort Buttons;           // то, что идёт в геймпад
    public int PacketsPerSec;
    public double MaxGapMs;
    public long Lost, Spikes;
    public volatile bool StickMode;           // руль идёт с виртуального стика телефона
    public float StickX, StickY;              // плавающий стик телефона, -1..1
    public byte RumbleLarge, RumbleSmall;   // вибрация, которую игра шлёт геймпаду
    long _testRumbleUntil;

    /// <summary>Проверка вибрации телефона без игры.</summary>
    public void TestRumble(int ms) => Interlocked.Exchange(ref _testRumbleUntil, Environment.TickCount64 + ms);

    void OnFeedback(object sender, Xbox360FeedbackReceivedEventArgs e)
    {
        RumbleLarge = e.LargeMotor;
        RumbleSmall = e.SmallMotor;
    }

    // --- Тестовый режим: ручное управление из окна, телефон игнорируется ---
    public volatile bool TestMode;
    public float TestSteer;
    public byte TestThrottle, TestBrake;
    public ushort TestButtons;

    public Engine(Settings s) { _s = s; }

    public void Start()
    {
        try
        {
            _vigem = new ViGEmClient();
            _pad = _vigem.CreateXbox360Controller();
            _pad.AutoSubmitReport = false;
            _pad.FeedbackReceived += OnFeedback;
            _pad.Connect();
        }
        catch (Exception ex)
        {
            PadError = ex.Message;
            _pad = null;
        }

        try
        {
            _udp = new UdpClient(Port);
            try { _udp.Client.IOControl((IOControlCode)(-1744830452), new byte[] { 0 }, null); } catch { } // не падать на ICMP-ответах
        }
        catch (Exception ex)
        {
            NetError = ex.Message;
            return;
        }

        _run = true;
        _thread = new Thread(Loop) { IsBackground = true, Name = "sw-udp", Priority = ThreadPriority.AboveNormal };
        _thread.Start();
        _timer = new System.Threading.Timer(_ => Tick(), null, 50, 50);

        try
        {
            _bt = new BtServer(HandlePacket);
            _bt.Start();
        }
        catch (Exception ex)
        {
            _bt = null;
            BtError = ex.Message;
        }
    }

    public string? BtError { get; private set; }

    void Loop()
    {
        var remote = new IPEndPoint(IPAddress.Any, 0);
        while (_run)
        {
            byte[] data;
            try { data = _udp!.Receive(ref remote); }
            catch (SocketException) { if (!_run) break; continue; }
            catch (ObjectDisposedException) { break; }

            if (HandlePacket(data))
            {
                try { _udp.Send(data, data.Length, remote); } catch { } // эхо: телефон меряет задержку
            }
        }
    }

    /// <summary>Обработка одного пакета (из UDP или Bluetooth). Возвращает false, если пакет не наш.</summary>
    bool HandlePacket(byte[] data)
    {
        if (data.Length < PacketSize || data[0] != (byte)'S' || data[1] != (byte)'W' || data[2] != 2) return false;

        lock (_procLock)
        {
            long now = Stopwatch.GetTimestamp();
            double dtMs = _lastTs == 0 ? 10.0 : (now - _lastTs) * 1000.0 / Stopwatch.Frequency;
            _lastTs = now;

            uint seq = BitConverter.ToUInt32(data, 4);
            float angle = BitConverter.ToSingle(data, 12);
            byte thr = data[16];
            byte brk = data[17];
            ushort btn = BitConverter.ToUInt16(data, 18);
            int mdx = (sbyte)data[20];
            int mdy = (sbyte)data[21];
            float sx = Math.Max(-1f, (sbyte)data[22] / 127f);
            float sy = Math.Max(-1f, (sbyte)data[23] / 127f);
            bool stick = data[3] == 1; // тип 1: стик-режим (левый стик: X = руль, Y = меню); тип 0: гироскоп + правый стик (камера)
            StickMode = stick;
            StickX = sx;
            StickY = sy;

            bool newSession = _first || (seq < _last && _last - seq > 100);
            if (newSession)
            {
                _first = false; Lost = 0; Spikes = 0; _last = seq; _filt = 0;
            }
            else
            {
                if (seq > _last)
                {
                    if (seq > _last + 1) Lost += (long)(seq - _last - 1);
                    _last = seq;
                }
                if (dtMs > 50) Spikes++;
                long gapUs = (long)(dtMs * 1000.0);
                if (gapUs > Interlocked.Read(ref _maxGapUs)) Interlocked.Exchange(ref _maxGapUs, gapUs);
            }

            RawAngle = stick ? sx : angle;
            Interlocked.Increment(ref _window);
            Interlocked.Exchange(ref _lastTick, Environment.TickCount64);
            _idleApplied = false;

            if (!TestMode)
            {
                float steerOut = ProcessSteer(stick ? sx : angle, stick, Math.Min(dtMs, 100.0));
                if (stick) ApplyOutput(steerOut, thr, brk, btn, sy, 0f, 0f);
                else ApplyOutput(steerOut, thr, brk, btn, 0f, sx, sy);
                ApplyMouse(mdx, mdy, btn);
            }

            // Вибрация уходит на телефон в эхо-ответе: байт 16 = большой мотор, байт 17 = малый
            bool testRumble = Environment.TickCount64 < Interlocked.Read(ref _testRumbleUntil);
            data[16] = testRumble ? (byte)200 : RumbleLarge;
            data[17] = testRumble ? (byte)200 : RumbleSmall;
        }
        return true;
    }

    /// <summary>Сенсорное поле телефона -> курсор мыши, биты 14/15 -> ЛКМ/ПКМ.</summary>
    void ApplyMouse(int dx, int dy, ushort btn)
    {
        if (dx != 0 || dy != 0)
        {
            float fx = dx * _s.MouseSpeed + _mouseRemX;
            float fy = dy * _s.MouseSpeed + _mouseRemY;
            int ix = (int)fx;
            int iy = (int)fy;
            _mouseRemX = fx - ix;
            _mouseRemY = fy - iy;
            MouseInjector.Move(ix, iy);
        }

        ushort mb = (ushort)(btn & 0xC000);
        ushort changed = (ushort)(mb ^ _prevMouseBtn);
        if ((changed & 0x4000) != 0) MouseInjector.Button(true, (mb & 0x4000) != 0);
        if ((changed & 0x8000) != 0) MouseInjector.Button(false, (mb & 0x8000) != 0);
        _prevMouseBtn = mb;
    }

    void ReleaseMouse()
    {
        lock (_procLock)
        {
            if ((_prevMouseBtn & 0x4000) != 0) MouseInjector.Button(true, false);
            if ((_prevMouseBtn & 0x8000) != 0) MouseInjector.Button(false, false);
            _prevMouseBtn = 0;
        }
    }

    /// <summary>Угол -> руль -1..1: инверсия, мёртвая зона, кривая, сглаживание.</summary>
    float ProcessSteer(float value, bool normalized, double dtMs)
    {
        float x = normalized
            ? Math.Clamp(value, -1f, 1f)
            : Math.Clamp(value / Math.Max(5f, _s.MaxAngle), -1f, 1f);
        if (_s.Invert) x = -x;

        float dz = Math.Clamp(_s.Deadzone / 100f, 0f, 0.9f);
        float ax = Math.Abs(x);
        float y = ax <= dz ? 0f : (ax - dz) / (1f - dz);
        y = MathF.Pow(y, Math.Clamp(_s.Curve, 0.3f, 4f)) * (x < 0 ? -1f : 1f);

        if (_s.SmoothingMs > 0.5f)
        {
            float a = 1f - MathF.Exp(-(float)dtMs / _s.SmoothingMs);
            _filt += a * (y - _filt);
        }
        else _filt = y;
        return Math.Clamp(_filt, -1f, 1f);
    }

    static short ToAxis(float v) => (short)Math.Clamp((int)Math.Round(v * 32767f), -32767, 32767);

    void ApplyOutput(float steer, byte thr, byte brk, ushort btn, float ly = 0f, float rx = 0f, float ry = 0f)
    {
        Steer = steer; Throttle = thr; Brake = brk; Buttons = btn;
        if (_pad == null) return;
        short axis = ToAxis(steer);
        lock (_padLock)
        {
            _pad.SetAxisValue(Xbox360Axis.LeftThumbX, axis);
            _pad.SetAxisValue(Xbox360Axis.LeftThumbY, ToAxis(ly));
            _pad.SetAxisValue(Xbox360Axis.RightThumbX, ToAxis(rx));
            _pad.SetAxisValue(Xbox360Axis.RightThumbY, ToAxis(ry));
            _pad.SetSliderValue(Xbox360Slider.RightTrigger, thr);
            _pad.SetSliderValue(Xbox360Slider.LeftTrigger, brk);
            for (int i = 0; i < ButtonMap.Length; i++)
                _pad.SetButtonState(ButtonMap[i], (btn & (1 << i)) != 0);
            _pad.SubmitReport();
        }
    }

    void Tick()
    {
        if (++_ticks % 20 == 0)
        {
            PacketsPerSec = (int)Interlocked.Exchange(ref _window, 0);
            MaxGapMs = Interlocked.Exchange(ref _maxGapUs, 0) / 1000.0;
        }

        if (TestMode)
        {
            ApplyOutput(Math.Clamp(TestSteer, -1f, 1f), TestThrottle, TestBrake, TestButtons);
            _idleApplied = false;
        }
        else if (!Connected && !_idleApplied)
        {
            _idleApplied = true; // нет связи: руль в центр, педали и кнопки отпущены
            _filt = 0;
            ApplyOutput(0, 0, 0, 0);
            ReleaseMouse();
        }
    }

    public static string GetLocalIps()
    {
        var lines = new List<string>();
        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up) continue;
            foreach (var ua in ni.GetIPProperties().UnicastAddresses)
                if (ua.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(ua.Address))
                    lines.Add($"  {ua.Address}   ({ni.Name})");
        }
        return lines.Count > 0 ? string.Join("\n", lines) : "  (сеть не найдена)";
    }

    public void Dispose()
    {
        _run = false;
        _timer?.Dispose();
        try { _udp?.Close(); } catch { }
        _thread?.Join(500);
        try { _bt?.Dispose(); } catch { }
        try { ApplyOutput(0, 0, 0, 0); } catch { }
        try { ReleaseMouse(); } catch { }
        try { _pad?.Disconnect(); } catch { }
        try { _vigem?.Dispose(); } catch { }
    }
}
