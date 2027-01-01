using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;
using System.Windows.Shapes;

namespace LocalScribe;

public partial class RecordingBar : Window
{
    [DllImport("user32.dll")] private static extern nint GetWindowLongPtrW(nint hwnd, int index);
    [DllImport("user32.dll")] private static extern nint SetWindowLongPtrW(nint hwnd, int index, nint value);

    private readonly Action stop;
    private readonly Action cancel;

    internal RecordingBar(Action stop, Action cancel)
    {
        InitializeComponent();
        this.stop = stop;
        this.cancel = cancel;
        var area = SystemParameters.WorkArea;
        Left = area.Left + (area.Width - Width) / 2;
        Top = area.Bottom - Height - 36;
        SourceInitialized += (_, _) =>
        {
            var hwnd = new WindowInteropHelper(this).Handle;
            nint style = GetWindowLongPtrW(hwnd, -20);
            SetWindowLongPtrW(hwnd, -20, style | 0x08000080); // NOACTIVATE | TOOLWINDOW
            HwndSource.FromHwnd(hwnd)?.AddHook(NoFocus);
        };
    }

    private static nint NoFocus(nint hwnd, int message, nint w, nint l, ref bool handled)
    {
        if (message != 0x21) return 0; // WM_MOUSEACTIVATE
        handled = true;
        return 3; // MA_NOACTIVATE
    }

    private void End(object sender, RoutedEventArgs e) => stop();
    private void Cancel(object sender, RoutedEventArgs e) => cancel();

    private bool? showingLive;

    public void Refresh(string time, double level, string status, string route, bool listening, bool cancelled = false)
    {
        if (showingLive != listening)
        {
            showingLive = listening;
            Indicator.SetResourceReference(Shape.FillProperty, listening ? "Live" : "Accent");
            Level.SetResourceReference(ForegroundProperty, listening ? "Live" : "Accent");
        }
        if (RouteHint.Text != route) RouteHint.Text = route;
        Clock.Text = time;
        Level.Value = level;
        EndButton.Visibility = listening ? Visibility.Visible : Visibility.Collapsed;
        CancelButton.IsEnabled = !cancelled;
        Level.IsIndeterminate = !listening;
        int start = Math.Max(0, status.Length - 26);
        if (start > 0 && char.IsLowSurrogate(status[start])) start++;
        Preview.Text = start > 0 ? "…" + status[start..] : status;
    }
}
