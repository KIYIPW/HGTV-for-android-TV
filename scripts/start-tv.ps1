. "$PSScriptRoot/env.ps1"
$env:ANDROID_HOME = (Resolve-Path -LiteralPath $env:ANDROID_HOME).Path
$env:ANDROID_AVD_HOME = Join-Path $projectRoot '.tools/avds'
$emulator = Join-Path $env:ANDROID_HOME 'emulator/emulator.exe'
$manager = Join-Path $env:ANDROID_HOME 'cmdline-tools/latest/bin/avdmanager.bat'
$name = 'HonggTV_API34'
if (!(Test-Path $emulator) -or !(Test-Path "$env:ANDROID_HOME/system-images/android-34/android-tv/x86/system.img")) {
    throw 'Run scripts/setup-dev.ps1 -WithEmulator first.'
}
& $emulator -accel-check
if ($LASTEXITCODE) {
    throw 'Enable Windows Hypervisor Platform and restart Windows before starting the TV emulator.'
}
if (!(Test-Path "$env:ANDROID_AVD_HOME/$name.ini")) {
    New-Item -ItemType Directory -Force $env:ANDROID_AVD_HOME | Out-Null
    'no' | & $manager create avd -n $name -k 'system-images;android-34;android-tv;x86' -d tv_720p
    if ($LASTEXITCODE) { throw 'Failed to create the TV emulator.' }
}
& $emulator -avd $name -accel on -no-snapshot-load
if ($LASTEXITCODE) { throw "TV emulator exited with code $LASTEXITCODE" }
