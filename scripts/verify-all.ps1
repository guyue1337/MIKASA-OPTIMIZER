[CmdletBinding()]
param(
    [switch]$SkipGitCheck,
    [switch]$SkipAndroid,
    [switch]$StrictVersions
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (Get-Variable PSNativeCommandUseErrorActionPreference -ErrorAction SilentlyContinue) {
    $PSNativeCommandUseErrorActionPreference = $false
}

$root = Split-Path -Parent $PSScriptRoot
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$outDir = Join-Path $root "artifacts\verify-all-$stamp"
$logPath = Join-Path $outDir 'verify.log'
$summaryPath = Join-Path $outDir 'verify-summary.txt'

New-Item -ItemType Directory -Path $outDir -Force | Out-Null

function Write-Section {
    param([string]$Text)
    $line = "`n==> $Text"
    Write-Host $line -ForegroundColor Cyan
    $line | Out-File -LiteralPath $logPath -Append -Encoding utf8
}

function Write-Log {
    param([string]$Text)
    Write-Host $Text
    $Text | Out-File -LiteralPath $logPath -Append -Encoding utf8
}

function Get-RequiredCommand {
    param([string]$Name)
    $command = Get-Command $Name -ErrorAction SilentlyContinue
    if (-not $command) {
        throw "Required command not found: $Name"
    }
    return $command.Source
}

function Invoke-External {
    param(
        [string]$Name,
        [string]$FilePath,
        [string[]]$Arguments = @(),
        [int]$MinimumPassed = 0,
        [string]$WorkingDirectory = $root
    )

    Write-Section $Name
    $previousErrorAction = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $exitCode = 1
    Push-Location -LiteralPath $WorkingDirectory
    try {
        $output = @(& $FilePath @Arguments 2>&1)
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $previousErrorAction
        Pop-Location
    }

    $lines = @($output | ForEach-Object { "$_" })
    foreach ($line in $lines) {
        Write-Host $line
    }
    if ($lines.Count -gt 0) {
        $lines | Out-File -LiteralPath $logPath -Append -Encoding utf8
    }
    if ($exitCode -ne 0) {
        throw "$Name failed with exit code $exitCode"
    }

    if ($MinimumPassed -gt 0) {
        $passed = 0
        foreach ($line in $lines) {
            if ($line -match '^test result: ok\.\s+(\d+) passed;') {
                $passed += [int]$Matches[1]
            }
        }
        Write-Log "Parsed test count: $passed"
        if ($passed -lt $MinimumPassed) {
            throw "$Name reported $passed passing tests; expected at least $MinimumPassed"
        }
    }
}

function Assert-TauriContract {
    Write-Section 'Tauri command contract'
    $contractPath = Join-Path $root 'docs\contracts\tauri-commands.json'
    if (-not (Test-Path -LiteralPath $contractPath)) {
        throw "Contract file missing: $contractPath"
    }

    $contract = Get-Content -Raw -Encoding utf8 -LiteralPath $contractPath | ConvertFrom-Json
    $commands = @($contract.commands)
    $events = @($contract.events)

    if ([int]$contract.commandCount -ne 62) {
        throw "Contract commandCount is $($contract.commandCount); expected 62"
    }
    if ($commands.Count -ne 62) {
        throw "Contract commands array has $($commands.Count) entries; expected 62"
    }
    if ($events.Count -ne 5) {
        throw "Contract events array has $($events.Count) entries; expected 5"
    }

    $duplicates = @($commands | Group-Object name | Where-Object { $_.Count -gt 1 })
    if ($duplicates.Count -gt 0) {
        $names = ($duplicates | ForEach-Object { $_.Name }) -join ', '
        throw "Duplicate command names in contract: $names"
    }

    Write-Log "Contract OK: $($commands.Count) commands, $($events.Count) events."
}

function Assert-ForbiddenPathsNotTracked {
    Write-Section 'Git tracked path safety'
    if ($SkipGitCheck) {
        Write-Log 'SKIPPED: -SkipGitCheck was supplied; no Git command was executed.'
        return
    }

    $git = Get-Command git.exe -ErrorAction SilentlyContinue
    if (-not $git) {
        $git = Get-Command git -ErrorAction SilentlyContinue
    }
    if (-not $git) {
        throw 'Git is required for the tracked-path safety check. Use -SkipGitCheck only when Git is unavailable.'
    }

    $tracked = @(& $git.Source -C $root ls-files 2>&1)
    if ($LASTEXITCODE -ne 0) {
        throw "git ls-files failed with exit code $LASTEXITCODE"
    }

    $patterns = @(
        '^private/',
        '^\.env\.donation\.local$',
        '^\.env[^/]*\.local$',
        '^artifacts/',
        '^dist/',
        '^node_modules/',
        '^src-tauri/target/',
        '^crates/[^/]+/target/',
        '^android/\.gradle/',
        '^android/\.kotlin/',
        '^android/(?:.+/)?build/',
        '^android/local\.properties$',
        '\.(?:sqlite|sqlite-shm|sqlite-wal|db|db-shm|db-wal)$'
    )

    $bad = @()
    foreach ($path in $tracked) {
        foreach ($pattern in $patterns) {
            if ($path -match $pattern) {
                $bad += $path
                break
            }
        }
    }

    if ($bad.Count -gt 0) {
        throw "Forbidden generated or private paths are tracked:`n$($bad -join "`n")"
    }
    Write-Log "Tracked-path check OK: $($tracked.Count) paths, no forbidden entries."
}

function Get-AndroidSdk {
    $candidates = @()
    if ($env:ANDROID_SDK_ROOT) {
        $candidates += $env:ANDROID_SDK_ROOT
    }
    if ($env:ANDROID_HOME) {
        $candidates += $env:ANDROID_HOME
    }

    $localProperties = Join-Path $root 'android\local.properties'
    if (Test-Path -LiteralPath $localProperties) {
        $line = Get-Content -Encoding utf8 -LiteralPath $localProperties |
            Where-Object { $_ -match '^\s*sdk\.dir\s*=' } |
            Select-Object -First 1
        if ($line) {
            $value = ($line -replace '^\s*sdk\.dir\s*=\s*', '').Trim()
            $value = $value -replace '\\:', ':'
            $value = $value -replace '\\\\', '\'
            $candidates += $value
        }
    }

    if ($env:LOCALAPPDATA) {
        $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
    }
    $candidates += 'D:\Tools\android-sdk'
    $candidates += 'C:\Android\Sdk'

    foreach ($candidate in @($candidates | Where-Object { $_ } | Select-Object -Unique)) {
        if (Test-Path -LiteralPath (Join-Path $candidate 'platforms')) {
            return $candidate
        }
    }
    return $null
}

function Invoke-AndroidBuild {
    Write-Section 'Android assembleDebug'
    if ($SkipAndroid) {
        Write-Log 'SKIPPED: -SkipAndroid was supplied.'
        return
    }

    $gradlew = Join-Path $root 'android\gradlew.bat'
    if (-not (Test-Path -LiteralPath $gradlew)) {
        Write-Log 'SKIPPED: android\gradlew.bat is missing.'
        return
    }

    $sdk = Get-AndroidSdk
    if (-not $sdk) {
        Write-Log 'SKIPPED: Android SDK not found via ANDROID_SDK_ROOT, ANDROID_HOME, android\local.properties, or %LOCALAPPDATA%\Android\Sdk.'
        return
    }

    $java = Get-Command java.exe -ErrorAction SilentlyContinue
    if (-not $java) {
        Write-Log 'SKIPPED: java.exe is not available on PATH.'
        return
    }

    Write-Log "Android SDK: $sdk"
    $env:ANDROID_SDK_ROOT = $sdk
    $env:ANDROID_HOME = $sdk
    Invoke-External 'gradlew assembleDebug' $gradlew @('assembleDebug', '--no-daemon') 0 (Join-Path $root 'android')

    $apkDir = Join-Path $root 'android\app\build\outputs\apk\debug'
    $apk = Get-ChildItem -LiteralPath $apkDir -Filter '*.apk' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending |
        Select-Object -First 1
    if (-not $apk) {
        throw "Android build completed but no APK was found under $apkDir"
    }
    Write-Log "Android APK: $($apk.FullName)"
}

try {
    Write-Section 'Environment and versions'
    $node = Get-RequiredCommand 'node.exe'
    $npm = Get-RequiredCommand 'npm.cmd'
    $rustc = Get-RequiredCommand 'rustc.exe'
    $cargo = Get-RequiredCommand 'cargo.exe'

    $nodeVersion = (& $node --version).Trim()
    $npmVersion = (& $npm --version).Trim()
    $rustcVersion = (& $rustc --version).Trim()
    $cargoVersion = (& $cargo --version).Trim()

    $expectedNode = 'v' + ((Get-Content -Raw -Encoding utf8 -LiteralPath (Join-Path $root '.nvmrc')).Trim())
    $toolchainText = Get-Content -Raw -Encoding utf8 -LiteralPath (Join-Path $root 'rust-toolchain.toml')
    $expectedRust = if ($toolchainText -match 'channel\s*=\s*"([^"]+)"') { $Matches[1] } else { '' }
    $expectedNpm = '11.19.1'

    $versionLines = @(
        "Node: $nodeVersion (expected $expectedNode)",
        "npm: $npmVersion (expected $expectedNpm)",
        "rustc: $rustcVersion (expected rustc $expectedRust)",
        "cargo: $cargoVersion"
    )
    $versionLines | ForEach-Object { Write-Log $_ }

    $mismatches = @()
    if ($nodeVersion -ne $expectedNode) {
        $mismatches += "Node $nodeVersion != $expectedNode"
    }
    if ($npmVersion -ne $expectedNpm) {
        $mismatches += "npm $npmVersion != $expectedNpm"
    }
    if ($expectedRust -and $rustcVersion -notmatch [regex]::Escape("rustc $expectedRust")) {
        $mismatches += "rustc $rustcVersion != rustc $expectedRust"
    }
    if ($mismatches.Count -gt 0) {
        $message = "Version mismatch: $($mismatches -join '; ')"
        if ($StrictVersions) {
            throw $message
        }
        Write-Warning $message
        Write-Log "WARNING: $message"
    }
    else {
        Write-Log 'Version check OK.'
    }

    if (-not (Test-Path -LiteralPath (Join-Path $root 'node_modules'))) {
        throw 'node_modules is missing. Run npm ci manually before scripts\verify-all.ps1.'
    }

    Invoke-External 'npm run build' $npm @('run', 'build')
    Invoke-External 'src-tauri cargo test' $cargo @(
        'test', '--manifest-path', 'src-tauri\Cargo.toml', '--locked'
    ) 25
    Invoke-External 'mikasa-core cargo test' $cargo @(
        'test', '--manifest-path', 'crates\mikasa-core\Cargo.toml', '--locked'
    ) 1
    Invoke-External 'mikasa-ffi cargo test' $cargo @(
        'test', '--manifest-path', 'crates\mikasa-ffi\Cargo.toml', '--locked'
    ) 1

    Assert-TauriContract
    Assert-ForbiddenPathsNotTracked
    Invoke-AndroidBuild

    $summary = @(
        'MIKASA OPTIMIZER verify-all',
        "Timestamp: $stamp",
        "Node: $nodeVersion",
        "npm: $npmVersion",
        "rustc: $rustcVersion",
        "cargo: $cargoVersion",
        'Frontend: PASS',
        'src-tauri tests: PASS (at least 25)',
        'mikasa-core tests: PASS',
        'mikasa-ffi tests: PASS',
        'Contract: PASS (62 commands, 5 events)',
        "Git check: $(if ($SkipGitCheck) { 'SKIPPED' } else { 'PASS' })",
        "Android: $(if ($SkipAndroid) { 'SKIPPED' } else { 'PASS or SKIPPED; see log' })",
        "Log: $logPath"
    )
    $summary | Set-Content -LiteralPath $summaryPath -Encoding utf8
    Write-Section 'Result'
    $summary | ForEach-Object { Write-Host $_ }
}
catch {
    Write-Log "FAILED: $($_.Exception.Message)"
    throw
}
