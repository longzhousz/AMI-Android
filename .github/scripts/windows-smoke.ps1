param([switch]$PackageOnly)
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
function Invoke-Installer([string]$mode, [IO.FileInfo]$package) {
    # msiexec needs a native filesystem path, including for the upgrade fixture.
    $file = $package.FullName
    $log = Join-Path $env:RUNNER_TEMP "$($package.BaseName)-$($mode.TrimStart('/')).log"
    Write-Host "Windows Installer $mode $($package.Name) ($($package.Length) bytes)"
    $result = Start-Process msiexec.exe -ArgumentList "$mode `"$file`" /quiet /norestart /L*v `"$log`"" -Wait -PassThru
    if ($result.ExitCode -ne 0) {
        if (Test-Path $log) { Select-String -Path $log -Pattern 'Return value 3|Error [0-9]{4}|MainEngineThread is returning' }
        throw "Windows Installer $mode $($package.Name) returned $($result.ExitCode)"
    }
}
if ($msi[0].Length -eq 0 -or !(Test-Path -PathType Leaf "$dist/app/AMI/AMI.exe")) { throw "Incomplete Windows package" }
if (!$PackageOnly) {
    Invoke-AmiSelfTest "$dist/app/AMI/AMI.exe"
    # Probe registration using the same read-only lookup as the standalone recovery tool.
    $helper = Join-Path $env:RUNNER_TEMP 'ami-uninstall'
    dotnet build desktop/src/windows/uninstall/AmiUninstall.csproj -c Release -o "$helper" "-p:BaseIntermediateOutputPath=$helper/obj/"
    if ($LASTEXITCODE) { throw "Failed to compile the AMI uninstall helper" }
    $previous = Get-Item -LiteralPath (Join-Path $env:RUNNER_TEMP 'previous.msi')
    Invoke-Installer '/i' $previous
    $remove = $previous
    try {
        $data = New-Item -ItemType Directory -Force "$env:LOCALAPPDATA/longzhousz/AMI"
        $marker = Join-Path $data "upgrade-$([guid]::NewGuid()).txt"
        'preserve' | Set-Content $marker -Encoding ascii
        Invoke-Installer '/i' $msi[0]
        $remove = $msi[0]
        $installed = @("$env:LOCALAPPDATA/AMI/AMI.exe", "$env:LOCALAPPDATA/Programs/AMI/AMI.exe", "$env:ProgramFiles/AMI/AMI.exe") |
            Where-Object { Test-Path $_ } | Select-Object -First 1
        if (!$installed) { throw "Installed AMI launcher not found" }
        $config = Join-Path (Split-Path $installed) 'app/AMI.cfg'
        if (!(Select-String -Path $config -Pattern "jpackage.app-version=$version" -SimpleMatch -Quiet)) { throw "MSI upgrade did not replace the runtime" }
        $probe = Start-Process "$helper/AmiUninstall.exe" -ArgumentList "--check $version" -PassThru -Wait
        if ($probe.ExitCode -ne 0) { throw "Installer registration did not identify AMI $version" }
        Invoke-AmiSelfTest $installed
    } finally {
        Invoke-Installer '/x' $remove
    }
    if ((Get-Content $marker) -ne 'preserve') { throw "User data was removed" }
    Remove-Item $marker
    if (Test-Path $installed) { throw "Launcher remained after uninstall" }
}
Copy-Item $msi[0] "$out/$name.msi"
[IO.Compression.ZipFile]::CreateFromDirectory("$dist/app/AMI", "$out/$name.zip", [IO.Compression.CompressionLevel]::Optimal, $true)
Get-ChildItem "$out/$name.*" | Sort-Object Name | ForEach-Object {
    "$((Get-FileHash $_ -Algorithm SHA256).Hash.ToLowerInvariant())  $($_.Name)"
} | Set-Content "$out/SHA256SUMS.txt" -Encoding ascii
