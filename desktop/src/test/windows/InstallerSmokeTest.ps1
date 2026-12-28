# Run offline with pwsh -NoProfile -File desktop/src/test/windows/InstallerSmokeTest.ps1.
$ErrorActionPreference = 'Stop'
$smoke = (Resolve-Path "$PSScriptRoot/../../../../.github/scripts/windows-smoke.ps1").Path

function Test-InstallerFlow([string]$fault, [string]$expected = '', [switch]$reuse) {
    $temp = [IO.Directory]::CreateTempSubdirectory('AMI smoke ')
    Push-Location $temp.FullName
    try {
        # Shadow even the environment and registry providers in this function scope.
        foreach ($drive in 'Env', 'HKCU') {
            $root = New-Item -ItemType Directory $drive
            $null = New-PSDrive $drive FileSystem $root.FullName -Scope Local
            $localDrive = Get-PSDrive -Name $drive -Scope Local
            if ($localDrive.Provider.Name -ne 'FileSystem' -or $localDrive.Root -ne $root.FullName) {
                throw "Could not isolate $drive"
            }
        }
        function Assert-SandboxPath([string]$path) {
            $prefix = $temp.FullName + [IO.Path]::DirectorySeparatorChar
            if (![IO.Path]::GetFullPath($path).StartsWith($prefix, [StringComparison]::Ordinal)) {
                throw 'Unexpected path outside test directory'
            }
        }
        $env:RUNNER_TEMP = $temp.FullName
        $env:LOCALAPPDATA = Join-Path $temp.FullName 'profile'
        $distRoot = 'desktop/build/compose/binaries/main'
        $null = New-Item -ItemType Directory -Force "$distRoot/msi", "$distRoot/app/AMI"
        'launcher' | Set-Content "$distRoot/app/AMI/AMI.exe"
        '0.1.0' | Set-Content "$distRoot/msi/AMI-0.1.0.msi"
        if (!$reuse) { '0.0.1' | Set-Content previous.msi }

        $ids = @{ '0.0.1' = [guid]::NewGuid().ToString('B'); '0.1.0' = [guid]::NewGuid().ToString('B') }
        $mock = @{ events = ''; active = ''; source = ''; path = '' }
        if ($fault -eq 'existing') { $mock.active = '0.0.1' }
        $registry = 'HKCU:\Software\longzhousz\AMI'
        $LASTEXITCODE = 0
        function dotnet { if ($args[0] -ne 'build') { throw 'Unexpected dotnet command' } }
        function Get-ItemPropertyValue($LiteralPath, $Name) {
            if ($Name -ne 'ProductCode' -or $LiteralPath -ne "$registry\$($mock.active)") { throw 'Wrong product lookup' }
            if ($fault -eq 'wrongCode') { return [guid]::NewGuid().ToString('B') }
            return $ids[$mock.active]
        }

        function Start-Process($FilePath, $ArgumentList, [switch]$Wait, [switch]$PassThru) {
            $result = [pscustomobject]@{ ExitCode = 0 }
            if ($FilePath -like '*/AmiUninstall.exe') {
                if ($ArgumentList -eq '--check-absent') {
                    $mock.events += ' absent'
                    if ($mock.active) { $result.ExitCode = 1 }
                } else {
                    $mock.events += ' probe'
                    if ($ArgumentList -ne "--check $($mock.active) $($ids[$mock.active])") { $result.ExitCode = 1 }
                }
            } elseif ($ArgumentList -eq '--self-test') {
                $mock.events += ' runtime'
                'OK' | Set-Content $env:AMI_SELF_TEST_REPORT
                $result | Add-Member ScriptMethod WaitForExit { return $true }
            } elseif ($FilePath -ne 'msiexec.exe') {
                throw 'Unexpected executable'
            } elseif ($ArgumentList -match '^/i "([^"]+)"(?: INSTALLDIR="([^"]+)")? /quiet /norestart ') {
                $sourceFile = $Matches[1]
                $custom = $Matches[2]
                Assert-SandboxPath $sourceFile
                if ($mock.active) {
                    if (Test-Path -LiteralPath $mock.source) { throw 'Upgrade still has the old MSI' }
                    if ($fault -eq 'upgradeDenied') {
                        $result.ExitCode = 1603
                        return $result
                    }
                    if ($fault -ne 'legacy') { Remove-Item -LiteralPath $mock.path -Recurse }
                    Remove-Item -LiteralPath "$registry\$($mock.active)"
                }
                $mock.active = Get-Content -LiteralPath $sourceFile
                if (!$ids.ContainsKey($mock.active)) { throw 'Unknown fixture version' }
                $mock.source = $sourceFile
                $mock.events += " install-$($mock.active)"
                if ($custom) {
                    if ($mock.active -ne '0.0.1' -or (Split-Path $custom) -ne $temp.FullName) { throw 'Unexpected custom directory' }
                    $mock.events += ' custom'
                    $mock.path = $custom
                } else {
                    $mock.path = Join-Path $env:LOCALAPPDATA AMI
                }
                Assert-SandboxPath $mock.path
                $null = New-Item -ItemType Directory -Force "$registry\$($mock.active)", "$($mock.path)/app"
                'launcher' | Set-Content "$($mock.path)/AMI.exe"
                "java-options=-Djpackage.app-version=$($mock.active)" | Set-Content "$($mock.path)/app/AMI.cfg"
            } elseif ($mock.active -and $ArgumentList -like "/x $($ids[$mock.active]) /quiet /norestart *") {
                if (Test-Path -LiteralPath $mock.source) { throw 'Uninstall still has the source MSI' }
                $mock.events += ' remove'
                if ($fault -eq 'denied') {
                    'Error 1926. Cannot set file security for PrivateFile.rbf. Error: 5.' |
                        Set-Content -LiteralPath (Join-Path $temp.FullName 'AMI-0.1.0-x.log')
                    $result.ExitCode = 1603
                    return $result
                }
                if ($fault -ne 'files') { Remove-Item -LiteralPath $mock.path -Recurse }
                if ($fault -ne 'key') { Remove-Item -LiteralPath "$registry\$($mock.active)" }
                if ($fault -ne 'registration') { $mock.active = '' }
                if ($fault -eq 'data') { Get-ChildItem "$env:LOCALAPPDATA/longzhousz/AMI" | Set-Content -Value 'damaged' }
            } else { throw 'Unexpected installer arguments' }
            return $result
        }

        $failure = ''
        try { & $smoke -ReuseChecks:$reuse 3> warnings.log 6> $null > $null } catch { $failure = $_.Exception.Message }
        if ($failure -notlike $expected) { throw "$fault expected '$expected', got '$failure'" }
        if ($fault -eq 'denied') {
            $warnings = Get-Content warnings.log -Raw
            if ($warnings -notmatch 'rollback volume permissions' -or $warnings -match 'PrivateFile') { throw 'Bad permission warning' }
        }
        $files = @(Get-ChildItem desktop/build/verified)
        if ($expected) {
            if ($fault -eq 'existing' -and $mock.events -ne ' absent') { throw 'Existing installation touched' }
            if ($files.Count -ne 0 -or ($fault -eq 'wrongCode' -and $mock.events.Contains('remove'))) { throw "Unsafe failure: $fault" }
            if ($fault -eq 'upgradeDenied' -and $mock.active) { throw 'Legacy fixture left installed after upgrade failure' }
        } else {
            $steps = if ($reuse) { ' absent install-0.1.0 probe remove absent' }
                else {
                    ' runtime absent install-0.0.1 probe install-0.1.0 probe runtime remove absent' +
                    ' absent install-0.0.1 custom probe install-0.1.0 probe remove absent'
                }
            if ($mock.events -ne $steps -or $files.Count -ne 3) { throw "Unexpected flow: $($mock.events)" }
        }
    } finally {
        Pop-Location
        Remove-Item -LiteralPath $temp.FullName -Recurse -Force
    }
}

Test-InstallerFlow 'upgrade'
Test-InstallerFlow 'main' -reuse
Test-InstallerFlow 'existing' 'AMI registration check failed (--check-absent)' -reuse
Test-InstallerFlow 'upgradeDenied' 'Windows Installer /i AMI 0.1.0 returned 1603'
Test-InstallerFlow 'legacy' 'AMI 0.0.1 files or installer registration remain'
Test-InstallerFlow 'wrongCode' 'AMI registration check failed (--check 0.1.0 *)' -reuse
Test-InstallerFlow 'denied' 'Windows Installer /x * returned 1603' -reuse
Test-InstallerFlow 'registration' 'AMI registration check failed (--check-absent)' -reuse
Test-InstallerFlow 'files' 'AMI 0.1.0 files or installer registration remain' -reuse
Test-InstallerFlow 'key' 'AMI 0.1.0 files or installer registration remain' -reuse
Test-InstallerFlow 'data' 'User data was changed' -reuse
Write-Host 'Offline installer flow tests passed.'
