param([switch]$ReuseChecks)
$ErrorActionPreference = "Stop"
$dist = Resolve-Path "desktop/build/compose/binaries/main"
$msi = @(Get-ChildItem "$dist/msi/*.msi")
if ($msi.Count -ne 1 -or $msi[0].BaseName -notmatch '^AMI-(\d+\.\d+\.\d+)$') { throw "Unexpected MSI name" }
$version = $Matches[1]
if ($env:GITHUB_REF_TYPE -eq "tag" -and $env:GITHUB_REF_NAME -ne "windows-v$version") { throw "Version mismatch" }
if ($env:GITHUB_ACTIONS -eq 'true' -and $env:GITHUB_REF_TYPE -ne 'tag' -and $version -ne $env:ORG_GRADLE_PROJECT_amiWindowsVersion) {
    throw "Windows preview package version mismatch"
}
Write-Output "Verified Windows package version $version"
$name = "AMI-Windows-x64-$version"
$out = New-Item -ItemType Directory -Force "desktop/build/verified"
function Invoke-AmiSelfTest([string]$exe) {
    $env:AMI_SELF_TEST_REPORT = Join-Path $env:RUNNER_TEMP 'ami-self-test.txt'
    'Launcher' | Set-Content $env:AMI_SELF_TEST_REPORT -Encoding ascii
    $test = Start-Process -FilePath $exe -ArgumentList '--self-test' -PassThru
    if (!$test.WaitForExit(60000)) {
        $test.Kill()
        throw "AMI self-test timed out at $(Get-Content $env:AMI_SELF_TEST_REPORT)"
    }
    $stage = Get-Content $env:AMI_SELF_TEST_REPORT
    if ($test.ExitCode -ne 0 -or $stage -ne 'OK') { throw "AMI runtime self-test failed at $stage" }
}

function Invoke-Installer([string]$mode, [string]$target, [string]$release) {
    $log = Join-Path $env:RUNNER_TEMP "AMI-$release-$($mode.TrimStart('/')).log"
    $result = Start-Process msiexec.exe -ArgumentList "$mode $target /quiet /norestart /L*v `"$log`"" -Wait -PassThru
    if ($result.ExitCode -ne 0) {
        if ((Test-Path $log) -and (Select-String -LiteralPath $log -Pattern 'Error 1926|Error: 5\b' -Quiet)) {
            Write-Warning "Windows Installer could not set file security. Check rollback volume permissions."
        }
        throw "Windows Installer $mode AMI $release returned $($result.ExitCode)"
    }
}

function Assert-Registration([string]$query) {
    $probe = Start-Process "$helper/AmiUninstall.exe" -ArgumentList $query -PassThru -Wait
    if ($probe.ExitCode -ne 0) { throw "AMI registration check failed ($query)" }
}

function Install-Ami([IO.FileInfo]$package, [string]$release, [string]$directory = '') {
    # Install from a disposable download. The original source must be unavailable
    # both during an upgrade and when uninstalling from Windows Settings.
    $source = Join-Path $env:RUNNER_TEMP "AMI download $([guid]::NewGuid()).msi"
    Copy-Item -LiteralPath $package.FullName -Destination $source
    try {
        $target = "`"$source`""
        if ($directory) { $target += " INSTALLDIR=`"$directory`"" }
        Invoke-Installer '/i' $target $release
    } finally {
        Remove-Item -LiteralPath $source
    }

    # Do not execute an UninstallString or trust a user-writable product code alone.
    # Match it to the sole registered per-user AMI with the expected upgrade code.
    $raw = Get-ItemPropertyValue -LiteralPath "HKCU:\Software\longzhousz\AMI\$release" -Name ProductCode
    $code = [guid]::ParseExact($raw, 'B').ToString('B').ToUpperInvariant()
    Assert-Registration "--check $release $code"
    return $code
}

function Assert-Install([string]$directory, [string]$release) {
    $config = Join-Path $directory 'app/AMI.cfg'
    if (!(Test-Path -LiteralPath "$directory/AMI.exe" -PathType Leaf) -or
        !((Get-Content -LiteralPath $config) -contains "java-options=-Djpackage.app-version=$release")) {
        throw "Installed AMI runtime does not match $release"
    }
}

function Assert-Removed([string]$directory, [string]$release) {
    if (($directory -and (Test-Path -LiteralPath $directory)) -or (Test-Path -LiteralPath "HKCU:\Software\longzhousz\AMI\$release")) {
        throw "AMI $release files or installer registration remain"
    }
}

if ($msi[0].Length -eq 0 -or !(Test-Path -PathType Leaf "$dist/app/AMI/AMI.exe")) { throw "Incomplete Windows package" }
if (!$ReuseChecks) { Invoke-AmiSelfTest "$dist/app/AMI/AMI.exe" }

# Even a tree-identical main build creates a new product code and a different MSI.
$helper = Join-Path $env:RUNNER_TEMP 'ami-uninstall'
dotnet build desktop/src/windows/uninstall/AmiUninstall.csproj -c Release -o "$helper" "-p:BaseIntermediateOutputPath=$helper/obj/"
if ($LASTEXITCODE) { throw "Failed to compile the AMI uninstall helper" }
$installed = Join-Path $env:LOCALAPPDATA 'AMI'

# A blank legacy directory uses the default path shared by both versions.
function Test-Installation([IO.FileInfo]$previous, [string]$legacy = '') {
    Assert-Registration '--check-absent'
    Assert-Removed $installed $version
    $code = $null
    $oldCode = $null
    try {
        if ($previous) {
            Assert-Removed $legacy '0.0.1'
            $oldCode = Install-Ami $previous '0.0.1' $legacy
            $previousPath = if ($legacy) { $legacy } else { $installed }
            Assert-Install $previousPath '0.0.1'
        }
        $code = Install-Ami $msi[0] $version
        Assert-Install $installed $version
        if ($previous) {
            if ($code -eq $oldCode) { throw 'MSI upgrade reused the previous product code' }
            Assert-Removed $legacy '0.0.1'
            if (!$legacy) { Invoke-AmiSelfTest "$installed/AMI.exe" }
        }
    } finally {
        if ($code) {
            Invoke-Installer '/x' $code $version
        } elseif ($oldCode -and (Test-Path -LiteralPath 'HKCU:\Software\longzhousz\AMI\0.0.1')) {
            # A failed upgrade can roll back to the fixture. Recheck before removing it.
            Assert-Registration "--check 0.0.1 $oldCode"
            Invoke-Installer '/x' $oldCode '0.0.1'
        }
    }
    Assert-Registration '--check-absent'
    Assert-Removed $installed $version
    if ((Get-Content -LiteralPath $marker -Raw).Trim() -ne 'preserve') { throw 'User data was changed' }
    Write-Host "AMI $version uninstalled by product code without the source MSI. User data preserved."
}

$data = New-Item -ItemType Directory -Force "$env:LOCALAPPDATA/longzhousz/AMI"
$marker = Join-Path $data "upgrade-$([guid]::NewGuid()).txt"
'preserve' | Set-Content -LiteralPath $marker -Encoding ascii
try {
    if ($ReuseChecks) {
        Test-Installation
    } else {
        $fixture = Get-Item -LiteralPath (Join-Path $env:RUNNER_TEMP 'previous.msi')
        Test-Installation -previous $fixture
        Test-Installation -previous $fixture -legacy (Join-Path $env:RUNNER_TEMP "AMI legacy $([guid]::NewGuid())")
    }
} finally {
    if (Test-Path -LiteralPath $marker) { Remove-Item -LiteralPath $marker }
}
Copy-Item $msi[0] "$out/$name.msi"
[IO.Compression.ZipFile]::CreateFromDirectory("$dist/app/AMI", "$out/$name.zip", [IO.Compression.CompressionLevel]::Optimal, $true)
Get-ChildItem "$out/$name.*" | Sort-Object Name | ForEach-Object {
    "$((Get-FileHash $_ -Algorithm SHA256).Hash.ToLowerInvariant())  $($_.Name)"
} | Set-Content "$out/SHA256SUMS.txt" -Encoding ascii
