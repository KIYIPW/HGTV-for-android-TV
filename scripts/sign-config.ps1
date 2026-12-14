. "$PSScriptRoot/env.ps1"
Invoke-TvGradle '-PcoreOnly' :core:configTool '-Poperation=sign'
& "$PSScriptRoot/validate-config.ps1"
