param(
    [Parameter(Mandatory)][ValidatePattern('^emulator-\d+$')][string]$Serial,
    [switch]$Prepare
)
. "$PSScriptRoot/env.ps1"
$adb = "$env:ANDROID_HOME/platform-tools/adb.exe"
function Invoke-ConfigDevice {
    $result = & $adb -s $Serial @args
    if ($LASTEXITCODE) { throw "Device command failed: $args" }
    $result
}
function Get-InstalledIdentity {
    $path = (Invoke-ConfigDevice shell pm path tv.hongg | Select-Object -First 1) -replace '^package:', ''
    if (!$path) { throw "Missing tv.hongg. Use -Prepare on the project emulator first." }
    $hash = ((Invoke-ConfigDevice shell sha256sum $path) -split '\s+')[0]
    if ($hash -notmatch '^[a-f0-9]{64}$') { throw 'Failed to read APK hash' }
    $package = Invoke-ConfigDevice shell dumpsys package tv.hongg
    $times = ($package | Select-String 'lastUpdateTime=|firstInstallTime=|versionCode=') -join ' '
    if (!$times.Contains('lastUpdateTime=')) { throw 'Missing package timestamp' }
    "SHA256=$hash $times"
}
if ((Invoke-ConfigDevice shell getprop sys.boot_completed) -ne '1') { throw 'Emulator has not booted' }
if ($Prepare) {
    Invoke-TvGradle '-PcoreOnly' :core:configTool '-Poperation=tvFixtures'
    Invoke-TvGradle :app:assembleDebug :app:assembleDebugAndroidTest
    Invoke-ConfigDevice install -r "$androidRoot/app/build/outputs/apk/debug/app-debug.apk"
    Invoke-ConfigDevice install -r "$androidRoot/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
}
$before = Get-InstalledIdentity
"Before: $before"
try {
    $output = Invoke-ConfigDevice shell am instrument -w tv.hongg.test/tv.hongg.ConfigTestRunner
    $output
    if (($output -join ' ') -notmatch 'OK \(1 test\)') { throw 'TV configuration acceptance failed' }
} finally {
    $after = Get-InstalledIdentity
    "After: $after"
    if ($before -ne $after) { throw 'The installed APK changed during verification' }
}
