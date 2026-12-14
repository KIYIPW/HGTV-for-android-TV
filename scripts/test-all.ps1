param([switch]$CoreOnly)
. "$PSScriptRoot/env.ps1"
Invoke-TvGradle '-PcoreOnly' :core:configTool :core:test --rerun-tasks
if (!$CoreOnly) { Invoke-TvGradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease }
