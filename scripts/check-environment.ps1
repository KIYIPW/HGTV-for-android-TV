. "$PSScriptRoot/env.ps1"
[Environment]::OSVersion.VersionString
"CPU: $env:PROCESSOR_ARCHITECTURE"
"JAVA_HOME: $env:JAVA_HOME"
"ANDROID_HOME: $env:ANDROID_HOME"
foreach ($name in 'git','java','gradle','adb','node','npm','gh','winget') {
    $exe = Get-Command $name -ErrorAction SilentlyContinue | Select-Object -First 1
    "$name on PATH: $(if ($exe) { $exe.Source } else { 'missing' })"
}
foreach ($file in "$env:JAVA_HOME/bin/javac.exe","$env:ProgramFiles/Android/Android Studio/bin/studio64.exe",
    "$androidRoot/gradlew.bat","$env:ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager.bat",
    "$env:ANDROID_HOME/platforms/android-35/android.jar","$env:ANDROID_HOME/build-tools/35.0.0/aapt2.exe",
    "$env:ANDROID_HOME/platform-tools/adb.exe","$env:ANDROID_HOME/emulator/emulator.exe",
    "$env:ANDROID_HOME/system-images/android-34/android-tv/x86/system.img") {
    "$file = $(Test-Path $file)"
}
if (Test-Path "$env:JAVA_HOME/bin/java.exe") { & "$env:JAVA_HOME/bin/java.exe" -version }
