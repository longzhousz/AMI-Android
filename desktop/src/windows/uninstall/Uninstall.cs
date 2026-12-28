using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Windows.Forms;

internal static class Uninstall
{
    private const string Title = "AMI 卸载助手";

    private static int Report(int result, string text)
    {
        MessageBox.Show(text, Title, MessageBoxButtons.OK,
            result == 0 || result == 3010 ? MessageBoxIcon.Information : MessageBoxIcon.Warning);
        return result;
    }

    [STAThread]
    private static int Main(string[] args)
    {
        // CI may verify the newly installed version. No command line can request removal.
        bool probe = args.Length != 0;
        try
        {
            string product = InstalledAmi.Find(out Version version);
            if (probe)
                return product != null && args.Length == 2 && args[0] == "--check" &&
                    version.ToString() == args[1] ? 0 : 1;
            if (product == null)
                return Report(1605, "当前账户没有已注册的 AMI 安装包。请使用安装时的 Windows 账户。便携版无需运行此工具。");

            var choice = MessageBox.Show(
                $"已找到 AMI {version}。请先从系统托盘菜单最下方退出 AMI。\n\n" +
                "如果此前卸载时出现 Config.Msi 错误 5，可选择让 Windows 安装程序使用管理员权限重试。请使用原账户确认，若要求输入其他账户，请取消。\n\n" +
                "是　请求管理员权限\n否　使用普通权限\n取消　退出助手\n\n" +
                "Windows 将再次确认是否卸载。助手不会删除曲库数据或修改磁盘权限。",
                Title, MessageBoxButtons.YesNoCancel, MessageBoxIcon.Question, MessageBoxDefaultButton.Button3);
            if (choice == DialogResult.Cancel) return 1602;

            var start = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "msiexec.exe"),
                "/x " + product + " /norestart") { UseShellExecute = true };
            if (choice == DialogResult.Yes) start.Verb = "runas";
            using (var process = Process.Start(start))
            {
                if (process == null) return Report(1, "未能启动 Windows 安装程序。请在系统设置中检查 AMI 的安装状态。");
                process.WaitForExit();
                int code = process.ExitCode;
                switch (code)
                {
                    case 0: return Report(code, "AMI 已卸载。个人曲库数据保留在原目录。");
                    case 3010: return Report(code, "请保存手头的工作并重启 Windows，以完成卸载。");
                    case 1602: return code;
                    case 1618: return Report(code, "另一项安装正在运行。请等它完成后重试。");
                    case 1605: return Report(code, "安装程序未找到此版本。请确认正在使用安装时的同一账户。");
                    default:
                        return Report(code, $"Windows 安装程序返回 {code}。\n\n" +
                            "若提示 Config.Msi 错误 5，请重启后重试。若仍失败，请使用 Windows 的安装和卸载疑难解答，或请管理员检查报错卷的权限和安全软件拦截记录。请勿删除 Config.Msi 文件夹。");
                }
            }
        }
        catch (Win32Exception error)
        {
            if (probe || error.NativeErrorCode == 1223) return error.NativeErrorCode;
            return Report(error.NativeErrorCode, $"Windows 返回错误 {error.NativeErrorCode}。请在系统设置中检查 AMI 的安装状态。");
        }
        catch (InvalidOperationException)
        {
            return probe ? 1 : Report(1, "无法唯一确认当前账户的 AMI 安装信息，已停止。请在系统设置中检查已安装的应用。");
        }
    }
}
