using System;
using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text;

[assembly: DefaultDllImportSearchPaths(DllImportSearchPath.System32)]

// Windows Installer's registered product, not a file path or an UninstallString
// from the registry. The product code changes on every AMI release.
internal static class InstalledAmi
{
    private const string UpgradeCode = "{15B45BB0-55B4-4BFC-947E-5711A416E3EA}";
    private const uint NoMoreItems = 259;

    [DllImport("msi.dll", CharSet = CharSet.Unicode)]
    private static extern uint MsiEnumRelatedProducts(string upgradeCode, uint reserved, uint index, StringBuilder product);

    [DllImport("msi.dll", CharSet = CharSet.Unicode)]
    private static extern uint MsiGetProductInfo(string product, string property, StringBuilder value, ref uint size);

    private static string Read(string product, string property)
    {
        var value = new StringBuilder(256);
        uint size = (uint)value.Capacity;
        uint result = MsiGetProductInfo(product, property, value, ref size);
        if (result != 0) throw new Win32Exception((int)result);
        return value.ToString();
    }

    // Missing and unreadable are different results. Only NoMoreItems means absent.
    internal static bool Check(string[] args)
    {
        string product = Find(out Version version);
        if (args.Length == 1 && args[0] == "--check-absent") return product == null;
        if (product == null || args.Length < 2 || args[0] != "--check") return false;
        return version.ToString() == args[1] &&
            (args.Length == 2 || (args.Length == 3 && product == args[2]));
    }

    internal static string Find(out Version version)
    {
        version = null;
        var code = new StringBuilder(39);
        uint result = MsiEnumRelatedProducts(UpgradeCode, 0, 0, code);
        if (result == NoMoreItems) return null;
        if (result != 0) throw new Win32Exception((int)result);
        string product = code.ToString();
        if (!Guid.TryParseExact(product, "B", out Guid id) ||
            MsiEnumRelatedProducts(UpgradeCode, 0, 1, code) != NoMoreItems ||
            Read(product, "AssignmentType") != "0" ||
            Read(product, "InstalledProductName") != "AMI" ||
            Read(product, "Publisher") != "longzhousz" ||
            !Version.TryParse(Read(product, "VersionString"), out version))
            throw new InvalidOperationException();
        return id.ToString("B").ToUpperInvariant();
    }
}
