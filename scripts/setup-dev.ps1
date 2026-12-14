[CmdletBinding()]
param([switch]$InstallStudio, [switch]$WithEmulator)
. "$PSScriptRoot/env.ps1"
if ($InstallStudio) {
    winget install --exact --id Google.AndroidStudio
    if ($LASTEXITCODE) { throw 'Studio installation failed' }
    . "$PSScriptRoot/env.ps1"
}
$manager = "$env:ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager.bat"
if (!(Test-Path -LiteralPath $manager)) {
    $candidate = Get-ChildItem -Path "$env:ANDROID_HOME/cmdline-tools/*/bin/sdkmanager.bat" -File -ErrorAction SilentlyContinue |
        Where-Object { $_.Directory.Parent.Name -match '^\d+(\.\d+){1,3}$' } |
        Sort-Object { [version]$_.Directory.Parent.Name } -Descending | Select-Object -First 1
    if (!$candidate) { throw 'Install Android SDK Command-line Tools from Android Studio SDK Manager.' }
    $manager = $candidate.FullName
}
$packages = [ordered]@{
    'platform-tools' = 'platform-tools/adb.exe'
    'platforms;android-35' = 'platforms/android-35/android.jar'
    'build-tools;35.0.0' = 'build-tools/35.0.0/aapt2.exe'
}
if ($WithEmulator) {
    $packages['emulator'] = 'emulator/emulator.exe'
    $packages['system-images;android-34;android-tv;x86'] = 'system-images/android-34/android-tv/x86/system.img'
}
function Get-MissingSdkPackage {
    foreach ($name in $packages.Keys) {
        if (!(Test-Path -LiteralPath (Join-Path $env:ANDROID_HOME $packages[$name]))) { $name }
    }
}
$missing = @(Get-MissingSdkPackage)
if ($missing.Count) {
    # A batch script can split unquoted SDK IDs at semicolons on Windows.
    $packageFile = [IO.Path]::GetTempFileName()
    try {
        [IO.File]::WriteAllLines($packageFile, [string[]]$missing, [Text.Encoding]::ASCII)
        & $manager "--sdk_root=$env:ANDROID_HOME" "--package_file=$packageFile"
        if ($LASTEXITCODE) { throw "SDK setup failed ($LASTEXITCODE)" }
    } finally {
        Remove-Item -LiteralPath $packageFile -ErrorAction SilentlyContinue
    }
    $missing = @(Get-MissingSdkPackage)
    if ($missing.Count) { throw "Missing SDK packages after installation: $($missing -join ', ')" }
}
& "$PSScriptRoot/check-environment.ps1"
