using System.Drawing;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

namespace NikkiLinkPC;

static class Program
{
    [STAThread]
    static void Main()
    {
        ApplicationConfiguration.Initialize();
        Application.Run(new MainWindow());
    }
}

public class MainWindow : Form
{
    private readonly WebView2 _webView;
    private readonly BridgeBackend _backend;

    public MainWindow()
    {
        Text = "NikkiLink — PC & Phone Bridge";
        Size = new Size(1180, 760);
        MinimumSize = new Size(920, 620);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(7, 8, 13);

        _backend = new BridgeBackend(this);
        _backend.Start();

        _webView = new WebView2
        {
            Dock = DockStyle.Fill,
            DefaultBackgroundColor = Color.FromArgb(7, 8, 13)
        };
        Controls.Add(_webView);

        Load += async (_, _) =>
        {
            try
            {
                string userData = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "NikkiLink_WebView2");
                var env = await CoreWebView2Environment.CreateAsync(null, userData);
                await _webView.EnsureCoreWebView2Async(env);
                _webView.CoreWebView2.Settings.AreDefaultContextMenusEnabled = false;
                _webView.CoreWebView2.Settings.AreDevToolsEnabled = false;
                await Task.Delay(350);
                _webView.Source = new Uri($"http://127.0.0.1:{BridgeBackend.HttpPort}/");
            }
            catch (Exception ex)
            {
                MessageBox.Show(
                    "Could not initialize WebView2 desktop window:\n" + ex.Message,
                    "NikkiLink PC",
                    MessageBoxButtons.OK,
                    MessageBoxIcon.Error
                );
            }
        };
    }
}
