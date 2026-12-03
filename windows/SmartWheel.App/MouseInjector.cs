using System.Runtime.InteropServices;

namespace SmartWheel;

/// <summary>Управление курсором мыши Windows (для карты в игре) через SendInput.</summary>
static class MouseInjector
{
    [StructLayout(LayoutKind.Sequential)]
    struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    struct INPUT
    {
        public uint type;
        public MOUSEINPUT mi;
    }

    [DllImport("user32.dll", SetLastError = true)]
    static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    const uint INPUT_MOUSE = 0;
    const uint MOVE = 0x0001, LEFTDOWN = 0x0002, LEFTUP = 0x0004, RIGHTDOWN = 0x0008, RIGHTUP = 0x0010;

    static void Send(uint flags, int dx = 0, int dy = 0)
    {
        var input = new INPUT { type = INPUT_MOUSE, mi = new MOUSEINPUT { dx = dx, dy = dy, dwFlags = flags } };
        SendInput(1, new[] { input }, Marshal.SizeOf<INPUT>());
    }

    public static void Move(int dx, int dy)
    {
        if (dx == 0 && dy == 0) return;
        Send(MOVE, dx, dy);
    }

    public static void Button(bool left, bool down)
        => Send(left ? (down ? LEFTDOWN : LEFTUP) : (down ? RIGHTDOWN : RIGHTUP));
}
