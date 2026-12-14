param([string]$Serial,[string]$Apk)
. "$PSScriptRoot/env.ps1"
if (!$Apk) { $Apk = "$androidRoot/app/build/outputs/apk/debug/app-debug.apk" }
$target = @()
if ($Serial) { $target = @('-s',$Serial) }
& "$env:ANDROID_HOME/platform-tools/adb.exe" @target install -r $Apk
if ($LASTEXITCODE) { throw 'ADB installation failed' }
