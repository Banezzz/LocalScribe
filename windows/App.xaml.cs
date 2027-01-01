using System.Windows;
using System.Windows.Media;
using Microsoft.Win32;

namespace LocalScribe;

public partial class App : Application
{
    internal static void Palette(int appearance)
    {
        bool dark = appearance == 2;
        if (appearance == 0)
        {
            try
            {
                dark = Registry.GetValue(@"HKEY_CURRENT_USER\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize",
                    "AppsUseLightTheme", 1) is 0;
            }
            catch (System.Security.SecurityException) { }
            catch (System.IO.IOException) { }
            catch (UnauthorizedAccessException) { }
        }

        void Set(string name, string light, string night, Brush highContrast)
        {
            if (SystemParameters.HighContrast)
            {
                Current.Resources[name] = highContrast;
                return;
            }
            var brush = new SolidColorBrush((Color)ColorConverter.ConvertFromString(dark ? night : light));
            brush.Freeze();
            Current.Resources[name] = brush;
        }
        Set("Paper", "#F5F6FA", "#101119", SystemColors.WindowBrush);
        Set("Surface", "#FFFFFF", "#1C1E2A", SystemColors.WindowBrush);
        Set("Ink", "#16192C", "#F3F4FE", SystemColors.WindowTextBrush);
        Set("Muted", "#60657B", "#B4B8CC", SystemColors.WindowTextBrush);
        Set("Accent", "#4C4BD6", "#B7B5FF", SystemColors.HotTrackBrush);
        Set("Primary", "#504CE0", "#5853D8", SystemColors.HighlightBrush);
        Set("OnPrimary", "#FFFFFF", "#FFFFFF", SystemColors.HighlightTextBrush);
        Set("Tint", "#ECECFA", "#313351", SystemColors.ControlBrush);
        Set("Line", "#DFE2EE", "#3A3C51", SystemColors.WindowTextBrush);
        Set("Recording", "#C52B42", "#B72D47", SystemColors.HighlightBrush);
        Set("Live", "#BF2940", "#FF9FAC", SystemColors.WindowTextBrush);
        Set("Warning", "#854007", "#FFD69E", SystemColors.WindowTextBrush);
        Set("Risk", "#FFF0D6", "#402D20", SystemColors.WindowBrush);
        Set("Local", "#136C55", "#81E1C5", SystemColors.WindowTextBrush);
    }

    protected override void OnStartup(StartupEventArgs e)
    {
        Palette(0);
        base.OnStartup(e);
    }
}
