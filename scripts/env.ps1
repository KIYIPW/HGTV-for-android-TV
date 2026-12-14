$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path -Parent $PSScriptRoot
$androidRoot = Join-Path $projectRoot 'android-tv'
if (!(Test-Path Env:TV_REPOSITORY)) { $env:TV_REPOSITORY = 'KIYIPW/HGTV-for-android-TV' }
$portable = Get-ChildItem "$projectRoot/.tools/jdk*" -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
if (!$env:JAVA_HOME -and $portable) { $env:JAVA_HOME = $portable.FullName }
if (!$env:JAVA_HOME -and (Test-Path "$env:ProgramFiles/Android/Android Studio/jbr")) { $env:JAVA_HOME = "$env:ProgramFiles/Android/Android Studio/jbr" }
if (!$env:ANDROID_HOME) {
    $env:ANDROID_HOME = "$env:LOCALAPPDATA/Android/Sdk"
    if (Test-Path "$projectRoot/.tools/sdk") { $env:ANDROID_HOME = "$projectRoot/.tools/sdk" }
}
if (!$env:GRADLE_USER_HOME) { $env:GRADLE_USER_HOME = "$projectRoot/.tools/gradle" }
function Invoke-TvGradle {
    & "$androidRoot/gradlew.bat" -p $androidRoot @args
    if ($LASTEXITCODE) { throw "Gradle failed ($LASTEXITCODE)" }
}
