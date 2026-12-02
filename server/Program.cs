using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Diagnostics;
using Nefarius.ViGEm.Client;
using Nefarius.ViGEm.Client.Targets;
using Nefarius.ViGEm.Client.Targets.Xbox360;

// SMART WHEEL: этапы 4-6 - приёмник UDP от телефона и виртуальный геймпад Xbox 360.
// Пакет 24 байта (little-endian): 'S','W', версия(2), тип(0), seq u32, время_мкс u32,
// руль float (градусы), газ u8, тормоз u8, кнопки u16, резерв u32
const int Port = 9876;
const int PacketSize = 24;
// Угол телефона (в градусах), при котором стик отклонён на максимум. Можно задать: dotnet run -- 60
float maxAngle = args.Length > 0 && float.TryParse(args[0], System.Globalization.NumberStyles.Float,
    System.Globalization.CultureInfo.InvariantCulture, out var ma) && ma > 5f ? ma : 90f;

Console.OutputEncoding = System.Text.Encoding.UTF8;
Console.WriteLine("SMART WHEEL server, этап 6 (руль + педали + кнопки)");
Console.WriteLine($"Слушаю UDP-порт {Port}. Введите на телефоне один из этих адресов:");
foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
{
    if (ni.OperationalStatus != OperationalStatus.Up) continue;
    foreach (var ua in ni.GetIPProperties().UnicastAddresses)
        if (ua.Address.AddressFamily == AddressFamily.InterNetwork && !IPAddress.IsLoopback(ua.Address))
            Console.WriteLine($"  {ua.Address}   ({ni.Name})");
}
Console.WriteLine();

// --- Виртуальный геймпад Xbox 360 (драйвер ViGEmBus) ---
ViGEmClient? vigem = null;
IXbox360Controller? pad = null;
var padLock = new object();
try
{
    vigem = new ViGEmClient();
    pad = vigem.CreateXbox360Controller();
    pad.AutoSubmitReport = false; // отправляем состояние одним отчётом за пакет
    pad.Connect();
    Console.WriteLine($"Виртуальный геймпад Xbox 360 создан. Полный стик = {maxAngle:F0}° наклона телефона.");
}
catch (Exception ex)
{
    pad = null;
    Console.WriteLine("ВИРТУАЛЬНЫЙ ГЕЙМПАД НЕ СОЗДАН: " + ex.Message);
    Console.WriteLine("Установите драйвер ViGEmBus (см. README) и перезапустите программу.");
}
Console.WriteLine();

// Номер бита кнопки в пакете -> кнопка геймпада
var buttonMap = new[]
{
    Xbox360Button.A, Xbox360Button.B, Xbox360Button.X,
    Xbox360Button.Y, Xbox360Button.LeftShoulder, Xbox360Button.RightShoulder
};

void Apply(short axis, byte throttle, byte brake, ushort buttons)
{
    if (pad == null) return;
    lock (padLock)
    {
        pad.SetAxisValue(Xbox360Axis.LeftThumbX, axis);
        pad.SetSliderValue(Xbox360Slider.RightTrigger, throttle);
        pad.SetSliderValue(Xbox360Slider.LeftTrigger, brake);
        for (int i = 0; i < buttonMap.Length; i++)
            pad.SetButtonState(buttonMap[i], (buttons & (1 << i)) != 0);
        pad.SubmitReport();
    }
}

var st = new State();
var gapWatch = Stopwatch.StartNew();
double lastArrival = 0;

using var reporter = new Timer(_ =>
{
    long w = Interlocked.Exchange(ref st.Window, 0);
    double gap = Interlocked.Exchange(ref st.MaxGapUs, 0) / 1000.0;
    if (w == 0)
    {
        Apply(0, 0, 0, 0); // нет связи: руль в центр, педали и кнопки отпущены
        Console.WriteLine("Нет данных от телефона, всё сброшено в ноль...");
    }
    else
    {
        string btn = Convert.ToString(st.Btn, 2).PadLeft(6, '0');
        Console.WriteLine($"{w,4} п/с | пауза {gap,5:F1} мс | потерь {st.Lost} | рывков>50мс {st.Spikes} | руль {st.Value,6:F1}° | газ {st.Thr,3} | тормоз {st.Brk,3} | кнопки {btn}");
    }
}, null, 1000, 1000);

using var udp = new UdpClient(Port);
var remote = new IPEndPoint(IPAddress.Any, 0);
uint last = 0;
bool first = true;

while (true)
{
    var data = udp.Receive(ref remote);
    if (data.Length < PacketSize || data[0] != (byte)'S' || data[1] != (byte)'W' || data[2] != 2) continue;

    udp.Send(data, data.Length, remote); // эхо обратно: телефон по нему меряет задержку

    uint seq = BitConverter.ToUInt32(data, 4);
    float angle = BitConverter.ToSingle(data, 12);
    byte thr = data[16];
    byte brk = data[17];
    ushort btn = BitConverter.ToUInt16(data, 18);

    st.Value = angle; st.Thr = thr; st.Brk = brk; st.Btn = btn;
    short axis = (short)Math.Clamp((int)Math.Round(angle / maxAngle * 32767f), -32767, 32767);
    Apply(axis, thr, brk, btn);

    bool newSession = first || (seq < last && last - seq > 100);
    if (newSession)
    {
        first = false; st.Lost = 0; st.Spikes = 0; last = seq; // "Старт" на телефоне обнуляет счётчики
    }
    else if (seq > last)
    {
        if (seq > last + 1) st.Lost += seq - last - 1;
        last = seq;
    }

    double now = gapWatch.Elapsed.TotalMilliseconds * 1000.0;
    if (lastArrival > 0)
    {
        long g = (long)(now - lastArrival);
        if (g > Interlocked.Read(ref st.MaxGapUs)) Interlocked.Exchange(ref st.MaxGapUs, g);
        if (g > 50_000) Interlocked.Increment(ref st.Spikes);
    }
    lastArrival = now;
    Interlocked.Increment(ref st.Window);
}

class State
{
    public long Window;
    public long Lost;
    public long Spikes;
    public long MaxGapUs;
    public float Value;
    public byte Thr;
    public byte Brk;
    public ushort Btn;
}
