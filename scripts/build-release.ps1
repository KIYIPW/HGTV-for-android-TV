. "$PSScriptRoot/env.ps1"
foreach ($name in 'TV_KEYSTORE','TV_STORE_PASSWORD','TV_KEY_ALIAS','TV_KEY_PASSWORD','TV_REPOSITORY') {
    if (![Environment]::GetEnvironmentVariable($name)) { throw "Missing $name" }
}
Invoke-TvGradle :core:configTool :app:assembleRelease
$apk = "$androidRoot/app/build/outputs/apk/release/app-release.apk"
& "$env:ANDROID_HOME/build-tools/35.0.0/apksigner.bat" verify --print-certs $apk
if ($LASTEXITCODE) { throw 'APK verification failed' }
New-Item -ItemType Directory -Force "$projectRoot/release" | Out-Null
Copy-Item -LiteralPath $apk -Destination "$projectRoot/release/HonggTV.apk"
Get-FileHash "$projectRoot/release/HonggTV.apk"
