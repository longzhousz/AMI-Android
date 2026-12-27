$ErrorActionPreference = "Stop"
$dist = Resolve-Path "desktop/build/compose/binaries/main"
$msi = @(Get-ChildItem "$dist/msi/*.msi")
if ($msi.Count -ne 1 -or $msi[0].BaseName -notmatch '^AMI-(\d+\.\d+\.\d+)$') { throw "Unexpected MSI name" }
$version = $Matches[1]
if ($env:GITHUB_REF_TYPE -eq "tag" -and $env:GITHUB_REF_NAME -ne "windows-v$version") { throw "Version mismatch" }
$name = "AMI-Windows-x64-$version"
$out = New-Item -ItemType Directory -Force "desktop/build/verified"
function Invoke-AmiSelfTest([string]$exe) {
    $test = Start-Process -FilePath $exe -ArgumentList '--self-test' -PassThru
    if (!$test.WaitForExit(60000)) {
        $test.Kill()
        throw "AMI self-test timed out"
    }
    if ($test.ExitCode -ne 0) { throw "AMI runtime self-test failed" }
}
function Invoke-Installer([string]$mode) {
    $package = $msi[0].FullName
    $result = Start-Process msiexec.exe -ArgumentList "$mode `"$package`" /quiet /norestart" -Wait -PassThru
    if ($result.ExitCode -ne 0) { throw "Windows Installer returned $($result.ExitCode)" }
}
Invoke-AmiSelfTest "$dist/app/AMI/AMI.exe"
Invoke-Installer '/i'
try {
    $installed = @("$env:LOCALAPPDATA/AMI/AMI.exe", "$env:LOCALAPPDATA/Programs/AMI/AMI.exe", "$env:ProgramFiles/AMI/AMI.exe") |
        Where-Object { Test-Path $_ } | Select-Object -First 1
    if (!$installed) { throw "Installed AMI launcher not found" }
    Invoke-AmiSelfTest $installed
} finally {
    Invoke-Installer '/x'
}
if (Test-Path $installed) { throw "Launcher remained after uninstall" }
Copy-Item $msi[0] "$out/$name.msi"
[IO.Compression.ZipFile]::CreateFromDirectory("$dist/app/AMI", "$out/$name.zip", [IO.Compression.CompressionLevel]::Optimal, $true)
Get-ChildItem "$out/$name.*" | Sort-Object Name | ForEach-Object {
    "$((Get-FileHash $_ -Algorithm SHA256).Hash.ToLowerInvariant())  $($_.Name)"
} | Set-Content "$out/SHA256SUMS.txt" -Encoding ascii
