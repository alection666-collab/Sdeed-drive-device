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
        Xbox360Button.Y, Xbox360Button.LeftShoulder, Xbox360Button.RightShoulder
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

    // --- Состояние для окна ---
    public string? PadError { get; private set; }
    public string? NetError { get; private set; }
    public bool PadOk => _pad != null;
    public bool Connected => Environment.TickCount64 - Interlocked.Read(ref _lastTick) < 500;

    public float RawAngle;           // угол телефона, градусы
    public float Steer;              // руль после обработки, -1..1 (то, что идёт в геймпад)
    public byte Throttle, Brake;     // то, что идёт в геймпад
    public ushort Buttons;           // то, что идёт в геймпад
    public int PacketsPerSec;
    public double MaxGapMs;
    public long Lost, Spikes;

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
    }

    void Loop()
    {
        var remote = new IPEndPoint(IPAddress.Any, 0);
        uint last = 0;
        bool first = true;
        long lastTs = 0;

        while (_run)
        {
            byte[] data;
            try { data = _udp!.Receive(ref remote); }
            catch (SocketException) { if (!_run) break; continue; }
            catch (ObjectDisposedException) { break; }

            if (data.Length < PacketSize || data[0] != (byte)'S' || data[1] != (byte)'W' || data[2] != 2) continue;

            try { _udp.Send(data, data.Length, remote); } catch { } // эхо: телефон меряет задержку

            long now = Stopwatch.GetTimestamp();
            double dtMs = lastTs == 0 ? 10.0 : (now - lastTs) * 1000.0 / Stopwatch.Frequency;
            lastTs = now;

            uint seq = BitConverter.ToUInt32(data, 4);
            float angle = BitConverter.ToSingle(data, 12);
            byte thr = data[16];
            byte brk = data[17];
            ushort btn = BitConverter.ToUInt16(data, 18);

            bool newSession = first || (seq < last && last - seq > 100);
            if (newSession)
            {
                first = false; Lost = 0; Spikes = 0; last = seq; _filt = 0;
            }
            else
            {
                if (seq > last)
                {
                    if (seq > last + 1) Lost += (long)(seq - last - 1);
                    last = seq;
                }
                if (dtMs > 50) Spikes++;
                long gapUs = (long)(dtMs * 1000.0);
                if (gapUs > Interlocked.Read(ref _maxGapUs)) Interlocked.Exchange(ref _maxGapUs, gapUs);
            }

            RawAngle = angle;
            Interlocked.Increment(ref _window);
            Interlocked.Exchange(ref _lastTick, Environment.TickCount64);
            _idleApplied = false;

            if (!TestMode)
                ApplyOutput(ProcessSteer(angle, Math.Min(dtMs, 100.0)), thr, brk, btn);
        }
    }

    /// <summary>Угол -> руль -1..1: инверсия, мёртвая зона, кривая, сглаживание.</summary>
    float ProcessSteer(float angle, double dtMs)
    {
        float x = Math.Clamp(angle / Math.Max(5f, _s.MaxAngle), -1f, 1f);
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

    void ApplyOutput(float steer, byte thr, byte brk, ushort btn)
    {
        Steer = steer; Throttle = thr; Brake = brk; Buttons = btn;
        if (_pad == null) return;
        short axis = (short)Math.Clamp((int)Math.Round(steer * 32767f), -32767, 32767);
        lock (_padLock)
        {
            _pad.SetAxisValue(Xbox360Axis.LeftThumbX, axis);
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
        try { ApplyOutput(0, 0, 0, 0); } catch { }
        try { _pad?.Disconnect(); } catch { }
        try { _vigem?.Dispose(); } catch { }
    }
}
