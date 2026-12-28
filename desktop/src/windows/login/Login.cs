using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.WinForms;

internal sealed class LoginWindow : Form
{
    private const string Home = "https://music.163.com/";
    private const string Login = Home + "m/login";
    private const string Hint = "等待网易云网页确认授权，登录后将自动返回 AMI。";
    private readonly WebView2 view = new WebView2 { Dock = DockStyle.Fill, AllowExternalDrop = false };
    private readonly Label host = Caption("网易云音乐");
    private readonly Label status = Caption("正在打开网易云音乐…");
    private readonly Button finish = Action("检查登录", 112);
    private readonly Button back = Action("后退");
    private readonly Button forward = Action("前进");
    private readonly Panel tools = new Panel { Dock = DockStyle.Top, Height = 52, Enabled = false };
    private readonly StreamReader commands;
    private readonly StreamWriter replies;
    private readonly string profile;
    private readonly LoginWatch watch = new LoginWatch();
    private readonly System.Windows.Forms.Timer poll = new System.Windows.Forms.Timer { Interval = 1000 };

    private static Button Action(string text, int width = 64)
    {
        var button = new Button {
            Text = text, Width = width, Dock = DockStyle.Left, FlatStyle = FlatStyle.Flat,
            Cursor = Cursors.Hand, ForeColor = Color.White, BackColor = Color.FromArgb(30, 30, 30),
            UseVisualStyleBackColor = false
        };
        button.FlatAppearance.BorderSize = 0;
        button.FlatAppearance.MouseOverBackColor = Color.FromArgb(60, 60, 60);
        return button;
    }

    private static Label Caption(string text) => new Label {
        Text = text, Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleLeft,
        AutoEllipsis = true, Padding = new Padding(14, 0, 8, 0), ForeColor = Color.Gainsboro
    };

    private LoginWindow(string directory, StreamReader input, StreamWriter output)
    {
        commands = input;
        replies = output;
        profile = directory;
        Text = "网易云音乐登录 · AMI";
        Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath);
        BackColor = Color.FromArgb(30, 30, 30);
        Font = new Font("Microsoft YaHei UI", 10F);
        StartPosition = FormStartPosition.CenterScreen;
        AutoScaleDimensions = new SizeF(96F, 96F);
        AutoScaleMode = AutoScaleMode.Dpi;
        MinimumSize = new Size(690, 480);
        ClientSize = new Size(1100, 760);

        var reload = Action("刷新");
        var home = Action("官网首页", 92);
        var login = Action("登录页", 80);
        tools.Controls.AddRange(new Control[] { host, home, login, reload, forward, back });
        back.Click += (_, __) => view.GoBack();
        forward.Click += (_, __) => view.GoForward();
        reload.Click += (_, __) => view.Reload();
        home.Click += (_, __) => view.CoreWebView2.Navigate(Home);
        login.Click += (_, __) => view.CoreWebView2.Navigate(Login);
        finish.Dock = DockStyle.Right;
        finish.Enabled = false;
        finish.BackColor = Color.White;
        finish.ForeColor = Color.Black;
        finish.FlatAppearance.MouseOverBackColor = Color.Gainsboro;
        finish.Click += (_, __) => CheckLogin(true);
        poll.Tick += (_, __) => CheckLogin(false);
        var footer = new Panel { Dock = DockStyle.Bottom, Height = 60, Padding = new Padding(0, 10, 14, 10) };
        footer.Controls.AddRange(new Control[] { status, finish });
        Controls.AddRange(new Control[] { view, tools, footer });
        Shown += Start;
        FormClosing += (_, __) => {
            watch.Close();
            poll.Dispose();
            // Notify AMI before WebView2 releases the profile, even during verification.
            try { replies.WriteLine("CLOSED"); }
            catch (IOException) { }
            catch (InvalidOperationException) { }
        };
    }

    private async void Start(object sender, EventArgs args)
    {
        var screen = Screen.FromControl(this).WorkingArea;
        MinimumSize = new Size(Math.Min(MinimumSize.Width, screen.Width), Math.Min(MinimumSize.Height, screen.Height));
        Size = new Size(Math.Min(Width, screen.Width), Math.Min(Height, screen.Height));
        Location = new Point(screen.Left + (screen.Width - Width) / 2, screen.Top + (screen.Height - Height) / 2);
        Listen();
        try
        {
            var environment = await CoreWebView2Environment.CreateAsync(null, profile);
            if (IsDisposed) return;
            var options = environment.CreateCoreWebView2ControllerOptions();
            options.IsInPrivateModeEnabled = true;
            await view.EnsureCoreWebView2Async(environment, options);
            if (IsDisposed) return;
            var web = view.CoreWebView2;
            if (!web.Profile.IsInPrivateModeEnabled) throw new InvalidOperationException();
            web.Settings.IsPasswordAutosaveEnabled = false;
            web.Settings.IsGeneralAutofillEnabled = false;
            web.Settings.AreDevToolsEnabled = false;
            web.Settings.AreDefaultContextMenusEnabled = false;
            web.Settings.AreHostObjectsAllowed = false;
            web.Settings.IsWebMessageEnabled = false;
            web.DownloadStarting += (_, e) => e.Cancel = true;
            web.PermissionRequested += (_, e) => e.State = CoreWebView2PermissionState.Deny;
            web.LaunchingExternalUriScheme += (_, e) => e.Cancel = true;
            web.NewWindowRequested += (_, e) => {
                e.Handled = true;
                if (Allowed(e.Uri)) web.Navigate(e.Uri);
                else Blocked();
            };
            web.NavigationStarting += (_, e) => {
                if (!Allowed(e.Uri)) { e.Cancel = true; Blocked(); }
            };
            web.SourceChanged += (_, __) => {
                host.Text = Allowed(web.Source) ? new Uri(web.Source).GetLeftPart(UriPartial.Authority) : "";
            };
            web.HistoryChanged += (_, __) => {
                back.Enabled = web.CanGoBack;
                forward.Enabled = web.CanGoForward;
            };
            web.NavigationCompleted += (_, e) => {
                if (watch.Closed || watch.Verifying || e.WebErrorStatus == CoreWebView2WebErrorStatus.OperationCanceled) return;
                status.Text = e.IsSuccess ? Hint : "页面加载失败，请刷新或试试「官网首页」。";
                if (e.IsSuccess) CheckLogin(false);
            };
            web.ProcessFailed += (_, e) => {
                if (e.ProcessFailedKind == CoreWebView2ProcessFailedKind.BrowserProcessExited) Fail();
            };
            back.Enabled = forward.Enabled = false;
            tools.Enabled = finish.Enabled = true;
            web.Navigate(Login);
            // A QR authorization can complete without any page navigation.
            poll.Start();
        }
        catch (Exception) { Fail(); }
    }

    private void Fail()
    {
        if (IsDisposed) return;
        Environment.ExitCode = 2;
        Close();
    }

    private void Blocked()
    {
        if (!watch.Verifying) status.Text = "仅支持网易云网页。可以返回「登录页」或「官网首页」。";
    }

    internal static bool Allowed(string address)
    {
        if (!Uri.TryCreate(address, UriKind.Absolute, out var uri) || uri.Scheme != Uri.UriSchemeHttps ||
            uri.UserInfo.Length != 0 || uri.Port != 443) return false;
        var name = uri.IdnHost.ToLowerInvariant();
        return name == "163.com" || name.EndsWith(".163.com", StringComparison.Ordinal)
            || name == "netease.com" || name.EndsWith(".netease.com", StringComparison.Ordinal);
    }

    private void Retry(string hint)
    {
        watch.Retry();
        finish.Enabled = true;
        finish.Text = "检查登录";
        status.Text = hint;
    }

    private async Task<IEnumerable<KeyValuePair<string, string>>> ReadSession()
    {
        // Only this temporary WebView2 profile and the official music site.
        var cookies = await view.CoreWebView2.CookieManager.GetCookiesAsync(Home);
        return cookies.Select(c => new KeyValuePair<string, string>(c.Name, c.Value));
    }

    private async void CheckLogin(bool manual)
    {
        if (watch.Closed || watch.Verifying || view.CoreWebView2 == null) return;
        if (manual) status.Text = "正在检查网页登录状态…";
        try
        {
            await watch.CheckAsync(manual, ReadSession,
                () => status.Text = "网页尚未确认授权，正在继续检测。也可以点「官网首页」重试。",
                session => {
                    finish.Enabled = false;
                    finish.Text = "正在核验…";
                    status.Text = "已收到网页授权，正在核验网易云账号…";
                    return replies.WriteLineAsync("SESSION " + session);
                });
        }
        catch (IOException) { if (!watch.Closed) Fail(); }
        catch (Exception) { if (!watch.Closed) Retry("暂时无法确认登录，请刷新网页后再试。"); }
    }

    private async void Listen()
    {
        try
        {
            while (!watch.Closed)
            {
                var command = await Task.Run(() => commands.ReadLine());
                if (watch.Closed) return;
                if (command == "VERIFIED")
                {
                    status.Text = "登录成功，正在返回 AMI…";
                    await Task.Delay(300);
                    break;
                }
                if (command == "TIMEOUT") Retry("核验超时，请检查网络，点击「检查登录」重试。");
                else if (command == "RETRY") Retry("账号核验失败。请点击「检查登录」重试，或重新登录。");
                else break;
            }
        }
        catch (IOException) { }
        if (!watch.Closed) Close();
    }

    [DllImport("user32.dll")]
    private static extern bool SetProcessDpiAwarenessContext(IntPtr context);

    [STAThread]
    private static int Main()
    {
        if (!Console.IsInputRedirected || !Console.IsOutputRedirected) return 1;
        using (var input = new StreamReader(Console.OpenStandardInput(), new UTF8Encoding(false)))
        using (var output = new StreamWriter(Console.OpenStandardOutput(), new UTF8Encoding(false)) { AutoFlush = true })
        {
            if (input.ReadLine() != "AMI-LOGIN-1") return 1;
            var folder = Path.Combine(Path.GetTempPath(), "AMI-WebView2-" + Guid.NewGuid().ToString("N"));
            try
            {
                try { SetProcessDpiAwarenessContext(new IntPtr(-4)); } catch (EntryPointNotFoundException) { }
                Application.EnableVisualStyles();
                Application.SetCompatibleTextRenderingDefault(false);
                CoreWebView2Environment.SetLoaderDllFolderPath(AppDomain.CurrentDomain.BaseDirectory);
                using (var window = new LoginWindow(folder, input, output)) Application.Run(window);
                return Environment.ExitCode;
            }
            catch (Exception) { return 2; }
            finally
            {
                // Give Edge a chance to release the private profile after the control is disposed.
                for (int attempt = 0; attempt < 12 && Directory.Exists(folder); attempt++)
                {
                    try { Directory.Delete(folder, true); }
                    catch (IOException) { Thread.Sleep(75); }
                    catch (UnauthorizedAccessException) { Thread.Sleep(75); }
                }
            }
        }
    }
}
