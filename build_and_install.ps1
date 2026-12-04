$ErrorActionPreference = "Stop"

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
    $javaCandidates = @(
        "C:\Program Files\Eclipse Adoptium\jdk-21*",
        "C:\Program Files\Eclipse Adoptium\jdk-17*",
        "C:\Program Files\Android\Android Studio\jbr",
        "C:\Program Files\Java\jdk-21*",
        "C:\Program Files\Java\jdk-17*"
    )
    foreach ($pattern in $javaCandidates) {
        $match = Get-Item $pattern -ErrorAction SilentlyContinue | Sort-Object Name -Descending | Select-Object -First 1
        if ($match -and (Test-Path (Join-Path $match.FullName "bin\java.exe"))) {
            $env:JAVA_HOME = $match.FullName
            $env:Path = "$($env:JAVA_HOME)\bin;$env:Path"
            break
        }
    }
}

$projectDir = Join-Path $PSScriptRoot "android"
Push-Location $projectDir
try {
    & .\gradlew.bat testDebugUnitTest assembleDebug --no-daemon
    if ($LASTEXITCODE -ne 0) {
        exit $LASTEXITCODE
    }
    $apk = Join-Path $projectDir "app\build\outputs\apk\debug\app-debug.apk"
    Write-Host "APK ready: $apk"

    $adbCmd = Get-Command adb -ErrorAction SilentlyContinue
    $adbPath = if ($adbCmd) { $adbCmd.Source } else { $null }
    if (-not $adbPath) {
        $sdkRoots = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk", "C:\Android\Sdk")
        foreach ($sdk in $sdkRoots) {
            if ($sdk) {
                $candidate = Join-Path $sdk "platform-tools\adb.exe"
                if (Test-Path $candidate) {
                    $adbPath = $candidate
                    break
                }
            }
        }
    }

    if ($adbPath) {
        Write-Host "Installing APK via $adbPath..."
        & $adbPath install -r $apk
    } else {
        Write-Host "adb not found in PATH or Android SDK; skipping install."
    }
} finally {
    Pop-Location
}
