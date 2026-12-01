using System.Collections.Concurrent;
using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Net.WebSockets;
using System.Reflection;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Windows.Forms;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Microsoft.Extensions.Logging;

namespace NikkiLinkPC;

public class AppConfig
{
    public string gemini_api_key { get; set; } = "";
    public string passcode { get; set; } = "2026";
    public Dictionary<string, string> contacts { get; set; } = new()
    {
        ["father"] = "919876543210",
        ["mother"] = "919876543210"
    };
}

public class ActivityEntry
{
    public string time { get; set; } = "";
    public string direction { get; set; } = "system";
    public string message { get; set; } = "";
}

public class PhoneInfo
{
    public string name { get; set; } = "Waiting on Wi-Fi...";
    public int? battery { get; set; } = null;
    public bool accessibility { get; set; } = false;
}

public class BridgeState
{
    public string pc_name { get; set; } = Environment.MachineName;
    public string local_ip { get; set; } = "127.0.0.1";
    public int port { get; set; } = 5050;
    public bool is_locked { get; set; } = false;
    public bool phone_connected { get; set; } = false;
    public PhoneInfo phone_info { get; set; } = new();
    public string pc_agent_log { get; set; } = "Ready — Auto-connected on Wi-Fi.";
    public string phone_agent_log { get; set; } = "Ready — Control your phone from here.";
    public string vision_answer { get; set; } = "Tap 'Scan Laptop Screen' for an instant AI answer.";
    public string clipboard_cache { get; set; } = "";
    public List<ActivityEntry> activity_feed { get; set; } = new();
}

public class BridgeBackend
{
    public const int HttpPort = 5050;
    public const int UdpPort = 5051;

    public readonly string DropFolder;
    private readonly string _configPath;
    private readonly Form _hostForm;
    private readonly HttpClient _http = new() { Timeout = TimeSpan.FromSeconds(25) };

    public AppConfig Config { get; private set; }
    public BridgeState State { get; } = new();

    private readonly ConcurrentDictionary<string, WebSocket> _phoneSockets = new();
    private readonly ConcurrentDictionary<string, WebSocket> _pcUiSockets = new();
    private byte[] _latestFrame = Array.Empty<byte>();
    private DateTime _lastFrameReq = DateTime.MinValue;

    public BridgeBackend(Form hostForm)
    {
        _hostForm = hostForm;
        DropFolder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads", "NikkiLink_Drop");
        Directory.CreateDirectory(DropFolder);
        _configPath = Path.Combine(DropFolder, "nikkilink_config.json");
        Config = LoadConfig();
        State.local_ip = GetLocalIp();
    }

    private AppConfig LoadConfig()
    {
        try
        {
            if (File.Exists(_configPath))
            {
                var loaded = JsonSerializer.Deserialize<AppConfig>(File.ReadAllText(_configPath));
                if (loaded != null)
                {
                    loaded.contacts ??= new Dictionary<string, string>();
                    return loaded;
                }
            }
        }
        catch { }
        return new AppConfig();
    }

    private void SaveConfig()
    {
        try
        {
            File.WriteAllText(_configPath, JsonSerializer.Serialize(Config, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch { }
    }

    public static string GetLocalIp()
    {
        try
        {
            using var s = new Socket(AddressFamily.InterNetwork, SocketType.Dgram, 0);
            s.Connect("8.8.8.8", 80);
            if (s.LocalEndPoint is IPEndPoint ep) return ep.Address.ToString();
        }
        catch { }
        return "127.0.0.1";
    }

    public void Start()
    {
        Task.Run(UdpDiscoveryLoop);
        Task.Run(ScreenStreamerLoop);
        Task.Run(StartKestrelServer);
    }

    private async Task UdpDiscoveryLoop()
    {
        UdpClient udp = null;
        try
        {
            udp = new UdpClient();
            udp.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
            udp.EnableBroadcast = true;
            udp.Client.Bind(new IPEndPoint(IPAddress.Any, UdpPort));
        }
        catch
        {
            udp = new UdpClient { EnableBroadcast = true };
        }

        _ = Task.Run(async () =>
        {
            while (true)
            {
                try
                {
                    var res = await udp.ReceiveAsync();
                    string txt = Encoding.UTF8.GetString(res.Buffer);
                    if (txt.Contains("NIKKILINK_DISCOVER"))
                    {
                        byte[] reply = BuildBeaconBytes();
                        await udp.SendAsync(reply, reply.Length, res.RemoteEndPoint);
                    }
                }
                catch { await Task.Delay(500); }
            }
        });

        while (true)
        {
            try
            {
                State.local_ip = GetLocalIp();
                byte[] beacon = BuildBeaconBytes();
                await udp.SendAsync(beacon, beacon.Length, new IPEndPoint(IPAddress.Broadcast, UdpPort));
            }
            catch { }
            await Task.Delay(1800);
        }
    }

    private byte[] BuildBeaconBytes()
    {
        var payload = JsonSerializer.Serialize(new
        {
            service = "NIKKILINK_PC",
            pc_name = State.pc_name,
            ip = State.local_ip,
            port = HttpPort
        });
        return Encoding.UTF8.GetBytes(payload);
    }

    private async Task ScreenStreamerLoop()
    {
        while (true)
        {
            if ((DateTime.UtcNow - _lastFrameReq).TotalSeconds < 3.0)
            {
                try { _latestFrame = WinControl.CaptureScreenJpeg(960, 540, 60L); } catch { }
                await Task.Delay(90);
            }
            else
            {
                await Task.Delay(250);
            }
        }
    }

    private void AddActivity(string dir, string msg)
    {
        lock (State.activity_feed)
        {
            State.activity_feed.Insert(0, new ActivityEntry
            {
                time = DateTime.Now.ToString("HH:mm:ss"),
                direction = dir,
                message = msg
            });
            if (State.activity_feed.Count > 25) State.activity_feed.RemoveRange(25, State.activity_feed.Count - 25);
        }
        _ = BroadcastStateAsync();
    }

    private async Task BroadcastJsonAsync(ConcurrentDictionary<string, WebSocket> map, object payload)
    {
        byte[] data = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(payload));
        var seg = new ArraySegment<byte>(data);
        foreach (var kv in map)
        {
            if (kv.Value.State == WebSocketState.Open)
            {
                try { await kv.Value.SendAsync(seg, WebSocketMessageType.Text, true, CancellationToken.None); }
                catch { map.TryRemove(kv.Key, out _); }
            }
            else
            {
                map.TryRemove(kv.Key, out _);
            }
        }
    }

    public Task BroadcastStateAsync()
    {
        var msg = new { type = "state", data = State };
        return Task.WhenAll(
            BroadcastJsonAsync(_pcUiSockets, msg),
            BroadcastJsonAsync(_phoneSockets, msg)
        );
    }

    public Task SendToPhoneAsync(object payload) => BroadcastJsonAsync(_phoneSockets, payload);

    private static string LoadEmbeddedDashboardHtml()
    {
        var asm = Assembly.GetExecutingAssembly();
        using var stream = asm.GetManifestResourceStream("NikkiLinkPC.ui.pc_dashboard.html");
        if (stream == null) return "<h1>Dashboard resource missing</h1>";
        using var sr = new StreamReader(stream, Encoding.UTF8);
        return sr.ReadToEnd();
    }

    private async Task StartKestrelServer()
    {
        var builder = WebApplication.CreateBuilder();
        builder.Logging.ClearProviders();
        builder.WebHost.UseUrls($"http://0.0.0.0:{HttpPort}");

        var app = builder.Build();
        app.UseWebSockets(new WebSocketOptions { KeepAliveInterval = TimeSpan.FromSeconds(15) });

        string dashboardHtml = LoadEmbeddedDashboardHtml();

        app.MapGet("/", () => Results.Content(dashboardHtml, "text/html"));

        app.Map("/ws", async (HttpContext ctx) =>
        {
            if (!ctx.WebSockets.IsWebSocketRequest)
            {
                ctx.Response.StatusCode = 400;
                return;
            }
            string role = ctx.Request.Query["role"].ToString();
            if (string.IsNullOrEmpty(role)) role = "pc_ui";
            string id = Guid.NewGuid().ToString("N");
            using var ws = await ctx.WebSockets.AcceptWebSocketAsync();

            if (role == "phone")
            {
                _phoneSockets[id] = ws;
                State.phone_connected = true;
                AddActivity("system", "Phone auto-connected on Wi-Fi");
            }
            else
            {
                _pcUiSockets[id] = ws;
                await BroadcastJsonAsync(_pcUiSockets, new { type = "state", data = State });
            }

            var buf = new byte[1024 * 64];
            try
            {
                while (ws.State == WebSocketState.Open)
                {
                    var res = await ws.ReceiveAsync(new ArraySegment<byte>(buf), CancellationToken.None);
                    if (res.MessageType == WebSocketMessageType.Close) break;
                    string text = Encoding.UTF8.GetString(buf, 0, res.Count);
                    if (role == "phone") await HandlePhoneWsMessage(text);
                }
            }
            catch { }
            finally
            {
                if (role == "phone")
                {
                    _phoneSockets.TryRemove(id, out _);
                    State.phone_connected = !_phoneSockets.IsEmpty;
                    if (!State.phone_connected) AddActivity("system", "Phone disconnected");
                }
                else
                {
                    _pcUiSockets.TryRemove(id, out _);
                }
            }
        });

        app.MapGet("/api/pc/screenshot", () =>
        {
            _lastFrameReq = DateTime.UtcNow;
            if (_latestFrame.Length == 0)
            {
                try { _latestFrame = WinControl.CaptureScreenJpeg(960, 540, 60L); } catch { }
            }
            return _latestFrame.Length > 0 ? Results.Bytes(_latestFrame, "image/jpeg") : Results.StatusCode(204);
        });

        app.MapPost("/api/phone/cmd", async (HttpContext ctx) =>
        {
            var doc = await JsonDocument.ParseAsync(ctx.Request.Body);
            string cmd = doc.RootElement.TryGetProperty("command", out var p) ? p.GetString() ?? "" : "";
            string msg = await DispatchPhoneCommandAsync(cmd);
            return Results.Json(new { ok = true, message = msg });
        });

        app.MapPost("/api/phone/control", async (HttpContext ctx) =>
        {
            using var sr = new StreamReader(ctx.Request.Body);
            string raw = await sr.ReadToEndAsync();
            var obj = JsonSerializer.Deserialize<Dictionary<string, object>>(raw);
            await SendToPhoneAsync(obj);
            AddActivity("pc->phone", "Sent phone touch/key control");
            return Results.Json(new { ok = true });
        });

        app.MapPost("/api/pc/cmd", async (HttpContext ctx) =>
        {
            var doc = await JsonDocument.ParseAsync(ctx.Request.Body);
            string cmd = doc.RootElement.TryGetProperty("command", out var p) ? p.GetString() ?? "" : "";
            _ = Task.Run(() => RunPcAgentAsync(cmd));
            return Results.Json(new { ok = true });
        });

        app.MapPost("/api/pc/shell", async (HttpContext ctx) =>
        {
            var doc = await JsonDocument.ParseAsync(ctx.Request.Body);
            string cmd = doc.RootElement.TryGetProperty("cmd", out var p) ? p.GetString() ?? "" : "";
            string output = WinControl.RunShellCommand(cmd);
            AddActivity("phone->pc", $"CMD: {cmd}");
            return Results.Json(new { output });
        });

        app.MapPost("/api/pc/lock", () => { TriggerLock(); return Results.Json(new { ok = true }); });
        app.MapPost("/api/pc/unlock", () => { TriggerUnlock(); return Results.Json(new { ok = true }); });

        app.MapGet("/api/clipboard", () => Results.Json(new { text = WinControl.GetClipboard() }));
        app.MapPost("/api/clipboard", async (HttpContext ctx) =>
        {
            var doc = await JsonDocument.ParseAsync(ctx.Request.Body);
            string text = doc.RootElement.TryGetProperty("text", out var t) ? t.GetString() ?? "" : "";
            string target = doc.RootElement.TryGetProperty("target", out var tg) ? tg.GetString() ?? "phone" : "phone";
            State.clipboard_cache = text;
            WinControl.SetClipboard(text);
            if (target == "phone")
            {
                await SendToPhoneAsync(new { type = "clipboard", text });
                AddActivity("pc->phone", "Sent clipboard to phone");
            }
            return Results.Json(new { ok = true });
        });

        app.MapPost("/api/upload", async (HttpContext ctx) =>
        {
            var form = await ctx.Request.ReadFormAsync();
            bool pushToPhone = form["push_to_phone"].ToString() == "1";
            var saved = new List<string>();
            foreach (var file in form.Files)
            {
                string clean = Path.GetFileName(file.FileName);
                string dest = Path.Combine(DropFolder, clean);
                await using var fs = File.Create(dest);
                await file.CopyToAsync(fs);
                saved.Add(clean);
            }
            if (saved.Count > 0)
            {
                if (pushToPhone)
                {
                    foreach (var name in saved)
                        await SendToPhoneAsync(new { type = "download_file", filename = name, url = $"/api/download/{Uri.EscapeDataString(name)}" });
                    AddActivity("pc->phone", $"Beamed {saved.Count} file(s) to phone");
                }
                else
                {
                    AddActivity("phone->pc", $"Received {saved.Count} file(s) from phone");
                }
            }
            return Results.Json(new { ok = true, files = saved });
        });

        app.MapGet("/api/files", () =>
        {
            var list = new DirectoryInfo(DropFolder).GetFiles()
                .Where(f => f.Name != "nikkilink_config.json" && f.Name != "lock.flag")
                .OrderByDescending(f => f.LastWriteTimeUtc)
                .Select(f => new { name = f.Name, size_kb = Math.Round(f.Length / 1024.0, 1) })
                .ToList();
            return Results.Json(new { files = list });
        });

        app.MapGet("/api/download/{filename}", (string filename) =>
        {
            string clean = Path.GetFileName(filename);
            string full = Path.Combine(DropFolder, clean);
            if (!File.Exists(full)) return Results.NotFound();
            return Results.File(full, "application/octet-stream", clean);
        });

        app.MapGet("/api/settings", () => Results.Json(Config));
        app.MapPost("/api/settings", async (HttpContext ctx) =>
        {
            var doc = await JsonDocument.ParseAsync(ctx.Request.Body);
            var root = doc.RootElement;
            if (root.TryGetProperty("gemini_api_key", out var k)) Config.gemini_api_key = (k.GetString() ?? "").Trim();
            if (root.TryGetProperty("passcode", out var pc) && !string.IsNullOrWhiteSpace(pc.GetString())) Config.passcode = pc.GetString().Trim();
            if (root.TryGetProperty("contact_name", out var cn) && root.TryGetProperty("contact_phone", out var cp))
            {
                string name = (cn.GetString() ?? "").Trim().ToLowerInvariant();
                string phone = Regex.Replace(cp.GetString() ?? "", @"\D", "");
                if (!string.IsNullOrEmpty(name) && !string.IsNullOrEmpty(phone)) Config.contacts[name] = phone;
            }
            if (root.TryGetProperty("delete_contact", out var dc))
                Config.contacts.Remove((dc.GetString() ?? "").Trim().ToLowerInvariant());
            SaveConfig();
            return Results.Json(Config);
        });

        app.MapPost("/api/vision_solve", async (HttpContext ctx) =>
        {
            var doc = await JsonDocument.ParseAsync(ctx.Request.Body);
            string prompt = doc.RootElement.TryGetProperty("prompt", out var p) ? p.GetString() ?? "" : "";
            _ = Task.Run(() => AnalyzeScreenWithGeminiAsync(prompt));
            return Results.Json(new { ok = true });
        });

        await app.RunAsync();
    }

    private async Task HandlePhoneWsMessage(string raw)
    {
        try
        {
            using var doc = JsonDocument.Parse(raw);
            var root = doc.RootElement;
            string type = root.TryGetProperty("type", out var tp) ? tp.GetString() ?? "" : "";

            switch (type)
            {
                case "hello":
                    State.phone_connected = true;
                    State.phone_info = new PhoneInfo
                    {
                        name = root.TryGetProperty("name", out var n) ? n.GetString() ?? "Android Phone" : "Android Phone",
                        battery = root.TryGetProperty("battery", out var b) && b.ValueKind == JsonValueKind.Number ? b.GetInt32() : null,
                        accessibility = root.TryGetProperty("accessibility", out var a) && a.ValueKind == JsonValueKind.True
                    };
                    await BroadcastStateAsync();
                    break;
                case "pc_click":
                    WinControl.ClickNormalized(root.GetProperty("x").GetDouble(), root.GetProperty("y").GetDouble());
                    break;
                case "pc_move":
                    WinControl.MoveCursorRelative(root.GetProperty("dx").GetInt32(), root.GetProperty("dy").GetInt32());
                    break;
                case "pc_quick":
                    string act = root.GetProperty("action").GetString() ?? "";
                    WinControl.ExecuteQuickAction(act, DropFolder);
                    AddActivity("phone->pc", $"Quick action: {act}");
                    break;
                case "pc_agent":
                    string cmd = root.GetProperty("command").GetString() ?? "";
                    _ = Task.Run(() => RunPcAgentAsync(cmd));
                    break;
                case "pc_lock":
                    TriggerLock();
                    break;
                case "pc_unlock":
                    TriggerUnlock();
                    break;
                case "clipboard":
                    string text = root.GetProperty("text").GetString() ?? "";
                    State.clipboard_cache = text;
                    WinControl.SetClipboard(text);
                    AddActivity("phone->pc", "Synced clipboard from phone");
                    await BroadcastJsonAsync(_pcUiSockets, new { type = "clipboard", text });
                    break;
                case "vision_solve":
                    string prompt = root.TryGetProperty("prompt", out var pr) ? pr.GetString() ?? "" : "";
                    _ = Task.Run(() => AnalyzeScreenWithGeminiAsync(prompt));
                    break;
            }
        }
        catch { }
    }

    public void TriggerLock()
    {
        if (State.is_locked) return;
        State.is_locked = true;
        WinControl.ShowLockScreen(_hostForm, Config.passcode, () =>
        {
            State.is_locked = false;
            AddActivity("system", "Workstation unlocked");
        });
        AddActivity("phone->pc", "Locked workstation");
    }

    public void TriggerUnlock()
    {
        State.is_locked = false;
        WinControl.CloseLockScreen(_hostForm);
        AddActivity("phone->pc", "Unlocked workstation");
    }

    private async Task<string> GetFirstYouTubeUrlAsync(string query)
    {
        try
        {
            string url = $"https://www.youtube.com/results?search_query={Uri.EscapeDataString(query)}";
            var req = new HttpRequestMessage(HttpMethod.Get, url);
            req.Headers.Add("User-Agent", "Mozilla/5.0");
            using var resp = await _http.SendAsync(req);
            string html = await resp.Content.ReadAsStringAsync();
            var m = Regex.Match(html, @"watch\?v=([a-zA-Z0-9_-]{11})");
            if (m.Success) return $"https://www.youtube.com/watch?v={m.Groups[1].Value}&autoplay=1";
        }
        catch { }
        return $"https://www.youtube.com/results?search_query={Uri.EscapeDataString(query)}";
    }

    private async Task<string> CallGeminiAsync(string prompt, byte[] jpegBytes = null)
    {
        if (string.IsNullOrWhiteSpace(Config.gemini_api_key)) return null;
        string[] models = { "gemini-2.5-flash", "gemini-2.0-flash" };
        foreach (var model in models)
        {
            try
            {
                var parts = new List<object>();
                if (jpegBytes != null)
                {
                    parts.Add(new { inline_data = new { mime_type = "image/jpeg", data = Convert.ToBase64String(jpegBytes) } });
                }
                parts.Add(new { text = prompt });

                var body = JsonSerializer.Serialize(new { contents = new[] { new { parts } } });
                string endpoint = $"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={Uri.EscapeDataString(Config.gemini_api_key)}";
                using var resp = await _http.PostAsync(endpoint, new StringContent(body, Encoding.UTF8, "application/json"));
                if (!resp.IsSuccessStatusCode) continue;
                using var doc = JsonDocument.Parse(await resp.Content.ReadAsStringAsync());
                var text = doc.RootElement.GetProperty("candidates")[0].GetProperty("content").GetProperty("parts")[0].GetProperty("text").GetString();
                if (!string.IsNullOrWhiteSpace(text)) return text.Trim();
            }
            catch { }
        }
        return null;
    }

    private async Task AnalyzeScreenWithGeminiAsync(string customPrompt)
    {
        if (string.IsNullOrWhiteSpace(Config.gemini_api_key))
        {
            State.vision_answer = "Save your Gemini API Key in Settings first.";
            await BroadcastStateAsync();
            return;
        }
        State.vision_answer = "Scanning laptop screen with Gemini...";
        await BroadcastStateAsync();
        try
        {
            byte[] jpeg = WinControl.CaptureScreenJpeg(1024, 576, 70L);
            string prompt = string.IsNullOrWhiteSpace(customPrompt)
                ? "Look at my laptop screen. If there is a JEE/Physics/Chemistry/Math question, solve it clearly step-by-step with a shortcut. If there is code or an error, fix it concisely. Otherwise summarize what is on screen."
                : customPrompt;
            string ans = await CallGeminiAsync(prompt, jpeg);
            State.vision_answer = ans ?? "Could not analyze screen. Check your Gemini API Key.";
            AddActivity("system", "AI Screen Eye finished");
        }
        catch (Exception ex)
        {
            State.vision_answer = "AI Vision Error: " + ex.Message;
        }
        await BroadcastStateAsync();
    }

    private async Task RunPcAgentAsync(string command)
    {
        string s = command.Trim();
        string sl = s.ToLowerInvariant();
        string result;

        var mNote = Regex.Match(s, @"^.*?\bnotepad\b.*?\b(?:and|aur|then)?\s*\b(?:write|type|likho)\s+(.+)$", RegexOptions.IgnoreCase);
        if (mNote.Success)
        {
            string topic = mNote.Groups[1].Value.Trim();
            string content = topic;
            if (topic.Split(' ').Length >= 3 && Regex.IsMatch(topic, @"\b(formula|essay|code|letter|note|about|laws|table)\b", RegexOptions.IgnoreCase))
            {
                string ai = await CallGeminiAsync($"Write clean plain-text content for Notepad on: {topic}");
                if (!string.IsNullOrWhiteSpace(ai)) content = ai;
            }
            string file = Path.Combine(DropFolder, $"Nikki_Note_{DateTimeOffset.UtcNow.ToUnixTimeSeconds()}.txt");
            File.WriteAllText(file, content, Encoding.UTF8);
            Process.Start("notepad.exe", $"\"{file}\"");
            result = $"Opened Notepad with: {topic}";
        }
        else if (sl.Contains("youtube") || (Regex.IsMatch(sl, @"\b(play|chala|chalao|song|video)\b") && !sl.Contains("spotify")))
        {
            string q = Regex.Replace(s, @"\b(please|open|launch|go to|youtube|and|aur|then|play|search|for|on|pe|song|video|chala|chalao)\b", "", RegexOptions.IgnoreCase);
            q = Regex.Replace(q, @"\s+", " ").Trim();
            string url = string.IsNullOrEmpty(q) ? "https://www.youtube.com" : await GetFirstYouTubeUrlAsync(q);
            WinControl.OpenTarget(url);
            result = string.IsNullOrEmpty(q) ? "Opened YouTube" : $"Playing '{q}' on YouTube";
        }
        else if (Regex.IsMatch(sl, @"\b(whatsapp|message|msg|text|bhej)\b"))
        {
            result = "Opened WhatsApp";
            foreach (var kv in Config.contacts)
            {
                if (sl.Contains(kv.Key))
                {
                    string msg = Regex.Replace(s, $@"^.*?\b{Regex.Escape(kv.Key)}\b\s*(ko|that|ki|to|on whatsapp)?\s*", "", RegexOptions.IgnoreCase).Trim();
                    if (string.IsNullOrEmpty(msg)) msg = "Hello!";
                    WinControl.OpenTarget($"whatsapp://send?phone={kv.Value}&text={Uri.EscapeDataString(msg)}");
                    result = $"WhatsApp to {kv.Key}: '{msg}'";
                    break;
                }
            }
        }
        else if (Regex.IsMatch(sl, @"^(type|write|likho|enter)\s+"))
        {
            string txt = Regex.Replace(s, @"^(type|write|likho|enter)\s+", "", RegexOptions.IgnoreCase).Trim();
            WinControl.TypeTextViaClipboard(txt);
            result = $"Typed: '{txt}'";
        }
        else if (Regex.IsMatch(sl, @"\b(search|google|who is|what is|how to)\b"))
        {
            string q = Regex.Replace(s, @"^.*?\b(search|google)\b\s*(for|on|about|in chrome)?\s*", "", RegexOptions.IgnoreCase).Trim();
            WinControl.OpenTarget($"https://www.google.com/search?q={Uri.EscapeDataString(string.IsNullOrEmpty(q) ? s : q)}");
            result = $"Searched Google: '{(string.IsNullOrEmpty(q) ? s : q)}'";
        }
        else if (sl.Contains("mute")) { WinControl.ExecuteQuickAction("mute", DropFolder); result = "Toggled Mute"; }
        else if (sl.Contains("volume up") || sl.Contains("louder")) { WinControl.ExecuteQuickAction("vol_up", DropFolder); result = "Volume Up"; }
        else if (sl.Contains("volume down")) { WinControl.ExecuteQuickAction("vol_down", DropFolder); result = "Volume Down"; }
        else if (sl.Contains("minimize") || sl.Contains("show desktop") || sl == "desktop") { WinControl.ExecuteQuickAction("desktop", DropFolder); result = "Minimized to Desktop"; }
        else if (sl.Contains("close")) { WinControl.ExecuteQuickAction("close", DropFolder); result = "Closed Active Window"; }
        else if (sl.Contains("lock")) { TriggerLock(); result = "Locked Workstation"; }
        else if (sl.Contains("screenshot") || sl.Contains("snap")) { WinControl.ExecuteQuickAction("screenshot", DropFolder); result = "Saved Screenshot to NikkiLink_Drop"; }
        else { result = WinControl.LaunchAnyWindowsApp(s); }

        State.pc_agent_log = result;
        AddActivity("phone->pc", result);
    }

    private async Task<string> DispatchPhoneCommandAsync(string command)
    {
        string s = command.Trim();
        string sl = s.ToLowerInvariant();
        string msg;

        var phoneApps = new Dictionary<string, (string url, string pkg)>
        {
            ["whatsapp"] = ("whatsapp://send", "com.whatsapp"),
            ["youtube"] = ("https://m.youtube.com", "com.google.android.youtube"),
            ["instagram"] = ("https://www.instagram.com", "com.instagram.android"),
            ["insta"] = ("https://www.instagram.com", "com.instagram.android"),
            ["spotify"] = ("https://open.spotify.com", "com.spotify.music"),
            ["telegram"] = ("https://t.me", "org.telegram.messenger"),
            ["gmail"] = ("https://mail.google.com", "com.google.android.gm"),
            ["chrome"] = ("https://www.google.com", "com.android.chrome"),
            ["camera"] = ("camera", "com.sec.android.app.camera"),
            ["settings"] = ("settings", "com.android.settings")
        };

        if (Regex.IsMatch(sl, @"\b(ring|find my phone|ping|buzz)\b"))
        {
            await SendToPhoneAsync(new { type = "ring" });
            msg = "Ringing phone";
        }
        else if (Regex.IsMatch(sl, @"\b(whatsapp|message|msg|text|bhej|bol)\b"))
        {
            string matchedName = null, matchedPhone = null;
            foreach (var kv in Config.contacts)
            {
                if (sl.Contains(kv.Key)) { matchedName = kv.Key; matchedPhone = kv.Value; break; }
            }
            if (matchedName != null)
            {
                string body = Regex.Replace(s, $@"^.*?\b{Regex.Escape(matchedName)}\b\s*(ko|that|ki|to|on whatsapp)?\s*", "", RegexOptions.IgnoreCase).Trim();
                if (string.IsNullOrEmpty(body)) body = "Hey!";
                await SendToPhoneAsync(new { type = "open_url", url = $"https://api.whatsapp.com/send?phone={matchedPhone}&text={Uri.EscapeDataString(body)}" });
                msg = $"WhatsApp -> {matchedName}: '{body}'";
            }
            else
            {
                string body = Regex.Replace(s, @"^.*?\b(whatsapp|message|msg|text)\b\s*(to|ko)?\s*", "", RegexOptions.IgnoreCase).Trim();
                if (string.IsNullOrEmpty(body)) body = "Hey!";
                await SendToPhoneAsync(new { type = "open_url", url = $"https://api.whatsapp.com/send?text={Uri.EscapeDataString(body)}" });
                msg = $"WhatsApp: '{body}'";
            }
        }
        else if (sl.StartsWith("call "))
        {
            string phone = null;
            foreach (var kv in Config.contacts) if (sl.Contains(kv.Key)) { phone = kv.Value; break; }
            phone ??= Regex.Replace(s, @"\D", "");
            await SendToPhoneAsync(new { type = "open_url", url = $"tel:{phone}" });
            msg = $"Dialing {phone}";
        }
        else if (sl.Contains("youtube") || Regex.IsMatch(sl, @"\b(play|song|video|chala|chalao)\b"))
        {
            string q = Regex.Replace(s, @"\b(please|open|youtube|and|play|search|for|on|song|video|chala|chalao)\b", "", RegexOptions.IgnoreCase);
            q = Regex.Replace(q, @"\s+", " ").Trim();
            string url = string.IsNullOrEmpty(q) ? "https://m.youtube.com" : await GetFirstYouTubeUrlAsync(q);
            await SendToPhoneAsync(new { type = "open_url", url });
            msg = string.IsNullOrEmpty(q) ? "Opened YouTube on Phone" : $"Playing '{q}' on Phone YouTube";
        }
        else if (Regex.IsMatch(sl, @"\b(map|maps|navigate|location|route)\b"))
        {
            string q = Regex.Replace(s, @"\b(open|map|maps|navigate|location|to|search|for)\b", "", RegexOptions.IgnoreCase).Trim();
            await SendToPhoneAsync(new { type = "open_url", url = $"https://www.google.com/maps/search/{Uri.EscapeDataString(string.IsNullOrEmpty(q) ? s : q)}" });
            msg = $"Maps on Phone: '{(string.IsNullOrEmpty(q) ? s : q)}'";
        }
        else
        {
            string foundKey = phoneApps.Keys.FirstOrDefault(k => sl.Contains(k));
            if (foundKey != null)
            {
                var info = phoneApps[foundKey];
                await SendToPhoneAsync(new { type = "open_app", package = info.pkg, url = info.url });
                msg = $"Opened {char.ToUpper(foundKey[0]) + foundKey[1..]} on Phone";
            }
            else
            {
                string q = Regex.Replace(s, @"^(search|google|open)\s+", "", RegexOptions.IgnoreCase).Trim();
                string url = q.StartsWith("http", StringComparison.OrdinalIgnoreCase) ? q : $"https://www.google.com/search?q={Uri.EscapeDataString(q)}";
                await SendToPhoneAsync(new { type = "open_url", url });
                msg = $"Opened '{q}' on Phone";
            }
        }

        State.phone_agent_log = msg;
        AddActivity("pc->phone", msg);
        return msg;
    }
}
