using Windows.Devices.Bluetooth.Rfcomm;
using Windows.Networking.Sockets;
using Windows.Storage.Streams;

namespace SmartWheel;

/// <summary>
/// Приём пакетов от телефона по Bluetooth (RFCOMM). Телефон должен быть сопряжён с ПК.
/// Каждый принятый пакет (24 байта) обрабатывается и отправляется обратно как эхо.
/// </summary>
public sealed class BtServer : IDisposable
{
    public static readonly Guid ServiceUuid = Guid.Parse("6f5b7f3e-2c1a-4d7e-9a3b-8e1d5c4a2b90");
    const int PacketSize = 24;

    readonly Func<byte[], bool> _onPacket;
    RfcommServiceProvider? _provider;
    StreamSocketListener? _listener;
    StreamSocket? _socket;
    volatile bool _disposed;

    public volatile string Status = "Bluetooth: запуск...";

    public BtServer(Func<byte[], bool> onPacket) { _onPacket = onPacket; }

    public async void Start()
    {
        try
        {
            _provider = await RfcommServiceProvider.CreateAsync(RfcommServiceId.FromUuid(ServiceUuid));
            _listener = new StreamSocketListener();
            _listener.ConnectionReceived += OnConnection;
            await _listener.BindServiceNameAsync(
                _provider.ServiceId.AsString(),
                SocketProtectionLevel.BluetoothEncryptionAllowNullAuthentication);

            var w = new DataWriter();
            const string name = "SmartWheel";
            w.WriteByte(0x25);                 // SDP: текстовая строка
            w.WriteByte((byte)name.Length);
            w.WriteString(name);
            _provider.SdpRawAttributes.Add(0x100, w.DetachBuffer());

            _provider.StartAdvertising(_listener, true);
            Status = "Bluetooth: ждёт телефон (телефон должен быть сопряжён с ПК)";
        }
        catch (Exception ex)
        {
            Status = "Bluetooth недоступен: " + ex.Message;
        }
    }

    async void OnConnection(StreamSocketListener sender, StreamSocketListenerConnectionReceivedEventArgs args)
    {
        StreamSocket? socket = null;
        try
        {
            _socket?.Dispose();
            socket = args.Socket;
            _socket = socket;
            Status = "Bluetooth: телефон подключён";

            var reader = new DataReader(socket.InputStream);
            var writer = new DataWriter(socket.OutputStream);
            var buf = new byte[PacketSize];

            while (!_disposed)
            {
                uint n = await reader.LoadAsync(PacketSize);
                if (n < PacketSize) break; // связь закрыта
                reader.ReadBytes(buf);
                var copy = (byte[])buf.Clone();
                if (_onPacket(copy))
                {
                    writer.WriteBytes(copy); // эхо для замера задержки
                    await writer.StoreAsync();
                }
            }
            Status = "Bluetooth: ждёт телефон (связь закрыта)";
        }
        catch (Exception ex)
        {
            Status = "Bluetooth: связь прервана: " + ex.Message;
        }
        finally
        {
            try { socket?.Dispose(); } catch { }
        }
    }

    public void Dispose()
    {
        _disposed = true;
        try { _provider?.StopAdvertising(); } catch { }
        try { _listener?.Dispose(); } catch { }
        try { _socket?.Dispose(); } catch { }
    }
}
