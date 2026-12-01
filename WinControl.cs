using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Text.RegularExpressions;
using System.Windows.Forms;

namespace NikkiLinkPC;

public static class WinControl
{
    [DllImport("user32.dll")]
    private static extern bool SetCursorPos(int X, int Y);

    [DllImport("user32.dll")]
    private static extern bool GetCursorPos(out POINT lpPoint);

    [DllImport("user32.dll")]
    private static extern void mouse_event(uint dwFlags, int dx, int dy, int dwData, UIntPtr dwExtraInfo);

    [DllImport("user32.dll")]
    private static extern void keybd_event(byte bVk, byte bScan, uint dwFlags, UIntPtr dwExtraInfo);

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X; public int Y; }

    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    private const uint MOUSEEVENTF_WHEEL = 0x0800;
    private const uint KEYEVENTF_KEYUP = 0x0002;

    private const byte VK_RETURN = 0x0D;
    private const byte VK_BACK = 0x08;
    private const byte VK_TAB = 0x09;
    private const byte VK_CONTROL = 0x11;
    private const byte VK_MENU = 0x12; // Alt
    private const byte VK_LWIN = 0x5B;
    private const byte VK_F4 = 0x73;
    private const byte VK_VOLUME_MUTE = 0xAD;
    private const byte VK_VOLUME_DOWN = 0xAE;
    private const byte VK_VOLUME_UP = 0xAF;
    private const byte VK_MEDIA_PLAY_PAUSE = 0xB3;

    private static readonly object ScreenLock = new();
    private static Form _lockForm;

    public static byte[] CaptureScreenJpeg(int width = 960, int height = 540, long quality = 60L)
    {
        lock (ScreenLock)
        {
            var bounds = Screen.PrimaryScreen.Bounds;
            using var full = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format24bppRgb);
            using (var g = Graphics.FromImage(full))
            {
                g.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size);
            }
            using var resized = new Bitmap(width, height);
            using (var g2 = Graphics.FromImage(resized))
            {
                g2.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.Bilinear;
                g2.DrawImage(full, 0, 0, width, height);
            }
            using var ms = new MemoryStream();
            var encoder = ImageCodecInfo.GetImageEncoders().First(c => c.FormatID == ImageFormat.Jpeg.Guid);
            var ep = new EncoderParameters(1);
            ep.Param[0] = new EncoderParameter(Encoder.Quality, quality);
            resized.Save(ms, encoder, ep);
            return ms.ToArray();
        }
    }

    public static void SaveFullScreenshot(string filePath)
    {
        lock (ScreenLock)
        {
            var bounds = Screen.PrimaryScreen.Bounds;
            using var full = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format24bppRgb);
            using (var g = Graphics.FromImage(full))
            {
                g.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size);
            }
            full.Save(filePath, ImageFormat.Png);
        }
    }

    public static void ClickNormalized(double xPct, double yPct)
    {
        var bounds = Screen.PrimaryScreen.Bounds;
        int x = (int)(Math.Clamp(xPct, 0, 1) * bounds.Width);
        int y = (int)(Math.Clamp(yPct, 0, 1) * bounds.Height);
        SetCursorPos(x, y);
        mouse_event(MOUSEEVENTF_LEFTDOWN | MOUSEEVENTF_LEFTUP, 0, 0, 0, UIntPtr.Zero);
    }

    public static void MoveCursorRelative(int dx, int dy)
    {
        if (GetCursorPos(out var pt))
        {
            SetCursorPos(pt.X + dx, pt.Y + dy);
        }
    }

    public static void LeftClick() => mouse_event(MOUSEEVENTF_LEFTDOWN | MOUSEEVENTF_LEFTUP, 0, 0, 0, UIntPtr.Zero);
    public static void RightClick() => mouse_event(MOUSEEVENTF_RIGHTDOWN | MOUSEEVENTF_RIGHTUP, 0, 0, 0, UIntPtr.Zero);
    public static void Scroll(int delta) => mouse_event(MOUSEEVENTF_WHEEL, 0, 0, delta, UIntPtr.Zero);

    private static void PressKey(byte vk)
    {
        keybd_event(vk, 0, 0, UIntPtr.Zero);
        keybd_event(vk, 0, KEYEVENTF_KEYUP, UIntPtr.Zero);
    }

    private static void Hotkey(byte mod, byte key)
    {
        keybd_event(mod, 0, 0, UIntPtr.Zero);
        keybd_event(key, 0, 0, UIntPtr.Zero);
        keybd_event(key, 0, KEYEVENTF_KEYUP, UIntPtr.Zero);
        keybd_event(mod, 0, KEYEVENTF_KEYUP, UIntPtr.Zero);
    }

    public static void ExecuteQuickAction(string action, string dropFolder)
    {
        switch (action)
        {
            case "vol_up":
                for (int i = 0; i < 4; i++) PressKey(VK_VOLUME_UP);
                break;
            case "vol_down":
                for (int i = 0; i < 4; i++) PressKey(VK_VOLUME_DOWN);
                break;
            case "mute": PressKey(VK_VOLUME_MUTE); break;
            case "play_pause": PressKey(VK_MEDIA_PLAY_PAUSE); break;
            case "desktop": Hotkey(VK_LWIN, (byte)'D'); break;
            case "alt_tab": Hotkey(VK_MENU, VK_TAB); break;
            case "close": Hotkey(VK_MENU, VK_F4); break;
            case "enter": PressKey(VK_RETURN); break;
            case "backspace": PressKey(VK_BACK); break;
            case "left_click": LeftClick(); break;
            case "right_click": RightClick(); break;
            case "scroll_up": Scroll(360); break;
            case "scroll_down": Scroll(-360); break;
            case "screenshot":
                SaveFullScreenshot(Path.Combine(dropFolder, $"Snap_{DateTimeOffset.UtcNow.ToUnixTimeSeconds()}.png"));
                break;
        }
    }

    public static void TypeTextViaClipboard(string text)
    {
        SetClipboard(text);
        Thread.Sleep(120);
        Hotkey(VK_CONTROL, (byte)'V');
        Thread.Sleep(80);
        PressKey(VK_RETURN);
    }

    public static string GetClipboard()
    {
        string result = "";
        var t = new Thread(() =>
        {
            try
            {
                if (Clipboard.ContainsText()) result = Clipboard.GetText();
            }
            catch { }
        });
        t.SetApartmentState(ApartmentState.STA);
        t.Start();
        t.Join(1500);
        return result;
    }

    public static void SetClipboard(string text)
    {
        if (text == null) return;
        var t = new Thread(() =>
        {
            try { Clipboard.SetText(text); } catch { }
        });
        t.SetApartmentState(ApartmentState.STA);
        t.Start();
        t.Join(1500);
    }

    public static void ShowLockScreen(Form owner, string passcode, Action onUnlocked)
    {
        if (owner == null || owner.IsDisposed) return;
        owner.BeginInvoke(() =>
        {
            if (_lockForm != null && !_lockForm.IsDisposed) return;
            var f = new Form
            {
                FormBorderStyle = FormBorderStyle.None,
                WindowState = FormWindowState.Maximized,
                TopMost = true,
                BackColor = Color.FromArgb(5, 6, 11),
                ShowInTaskbar = false
            };

            var panel = new Panel { Size = new Size(460, 260), BackColor = Color.Transparent };
            var title = new Label
            {
                Text = "WORKSTATION LOCKED",
                Font = new Font("Segoe UI", 26, FontStyle.Bold),
                ForeColor = Color.White,
                AutoSize = false,
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(460, 56),
                Location = new Point(0, 10)
            };
            var sub = new Label
            {
                Text = "Unlock from Phone App or enter PIN",
                Font = new Font("Segoe UI", 11),
                ForeColor = Color.FromArgb(148, 163, 184),
                AutoSize = false,
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(460, 28),
                Location = new Point(0, 70)
            };
            var pinBox = new TextBox
            {
                Font = new Font("Consolas", 22),
                PasswordChar = '•',
                TextAlign = HorizontalAlignment.Center,
                BackColor = Color.FromArgb(20, 23, 36),
                ForeColor = Color.White,
                BorderStyle = BorderStyle.FixedSingle,
                Size = new Size(220, 44),
                Location = new Point(120, 116)
            };
            var err = new Label
            {
                Text = "",
                Font = new Font("Segoe UI", 10),
                ForeColor = Color.FromArgb(244, 63, 94),
                AutoSize = false,
                TextAlign = ContentAlignment.MiddleCenter,
                Size = new Size(460, 26),
                Location = new Point(0, 174)
            };

            pinBox.KeyDown += (_, e) =>
            {
                if (e.KeyCode == Keys.Enter)
                {
                    if (pinBox.Text == passcode)
                    {
                        f.Close();
                    }
                    else
                    {
                        err.Text = "Incorrect PIN";
                        pinBox.Clear();
                    }
                }
            };

            f.FormClosed += (_, _) =>
            {
                _lockForm = null;
                onUnlocked?.Invoke();
            };

            panel.Controls.AddRange(new Control[] { title, sub, pinBox, err });
            f.Controls.Add(panel);
            f.Load += (_, _) =>
            {
                panel.Location = new Point((f.ClientSize.Width - panel.Width) / 2, (f.ClientSize.Height - panel.Height) / 2);
                pinBox.Focus();
            };
            _lockForm = f;
            f.Show();
        });
    }

    public static void CloseLockScreen(Form owner)
    {
        if (owner == null || owner.IsDisposed) return;
        owner.BeginInvoke(() =>
        {
            if (_lockForm != null && !_lockForm.IsDisposed)
            {
                _lockForm.Close();
                _lockForm = null;
            }
        });
    }

    public static bool OpenTarget(string target)
    {
        try
        {
            Process.Start(new ProcessStartInfo { FileName = target, UseShellExecute = true });
            return true;
        }
        catch { return false; }
    }

    public static string RunShellCommand(string cmd)
    {
        try
        {
            var psi = new ProcessStartInfo("cmd.exe", "/c " + cmd)
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false,
                CreateNoWindow = true
            };
            using var p = Process.Start(psi);
            string stdout = p.StandardOutput.ReadToEnd();
            string stderr = p.StandardError.ReadToEnd();
            p.WaitForExit(10000);
            var combined = (stdout + "\n" + stderr).Trim();
            return string.IsNullOrEmpty(combined) ? "Done." : combined;
        }
        catch (Exception ex) { return "Error: " + ex.Message; }
    }

    public static string LaunchAnyWindowsApp(string rawName)
    {
        string clean = Regex.Replace(rawName, @"\b(please|plz|open|launch|start|run|app|application|software|on|my|laptop|pc|computer|kholo|khol|chalu|karo|the)\b", "", RegexOptions.IgnoreCase);
        clean = Regex.Replace(clean, @"\s+", " ").Trim().ToLowerInvariant();
        if (string.IsNullOrEmpty(clean)) clean = rawName.Trim().ToLowerInvariant();

        string home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        var map = new Dictionary<string, string>
        {
            ["notepad"] = "notepad.exe",
            ["calculator"] = "calc.exe",
            ["calc"] = "calc.exe",
            ["paint"] = "mspaint.exe",
            ["cmd"] = "cmd.exe",
            ["terminal"] = "wt.exe",
            ["powershell"] = "powershell.exe",
            ["explorer"] = "explorer.exe",
            ["files"] = "explorer.exe",
            ["downloads"] = Path.Combine(home, "Downloads"),
            ["documents"] = Path.Combine(home, "Documents"),
            ["desktop"] = Path.Combine(home, "Desktop"),
            ["settings"] = "ms-settings:",
            ["wifi"] = "ms-settings:network-wifi",
            ["bluetooth"] = "ms-settings:bluetooth",
            ["task manager"] = "taskmgr.exe",
            ["camera"] = "microsoft.windows.camera:",
            ["chrome"] = "chrome.exe",
            ["google chrome"] = "chrome.exe",
            ["edge"] = "msedge.exe",
            ["brave"] = "brave.exe",
            ["vscode"] = "code",
            ["vs code"] = "code",
            ["word"] = "winword.exe",
            ["excel"] = "excel.exe",
            ["powerpoint"] = "powerpnt.exe",
            ["spotify"] = "spotify:",
            ["whatsapp"] = "whatsapp:",
            ["snipping tool"] = "snippingtool.exe"
        };

        if (map.TryGetValue(clean, out var target) && OpenTarget(target))
            return $"Opened {char.ToUpper(clean[0]) + clean[1..]}";

        if (clean.Contains('.') && !clean.Contains(' '))
        {
            OpenTarget("https://" + clean);
            return $"Opened {clean}";
        }

        // Layer 2: Windows Get-StartApps registry
        try
        {
            string safe = clean.Replace("'", "");
            string ps = $"$app = Get-StartApps | Where-Object {{ $_.Name -like '*{safe}*' }} | Select-Object -First 1; if ($app) {{ Start-Process ('shell:AppsFolder\\' + $app.AppID); Write-Output $app.Name }}";
            var psi = new ProcessStartInfo("powershell.exe", $"-NoProfile -Command \"{ps}\"")
            {
                RedirectStandardOutput = true,
                UseShellExecute = false,
                CreateNoWindow = true
            };
            using var p = Process.Start(psi);
            string found = p.StandardOutput.ReadToEnd().Trim();
            p.WaitForExit(3500);
            if (!string.IsNullOrEmpty(found)) return $"Launched {found}";
        }
        catch { }

        // Layer 3: Start Menu fallback
        PressKey(VK_LWIN);
        Thread.Sleep(600);
        TypeTextViaClipboard(clean);
        return $"Launched '{clean}'";
    }
}
