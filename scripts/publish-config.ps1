param([switch]$Publish)
. "$PSScriptRoot/env.ps1"
& "$PSScriptRoot/validate-config.ps1"
if (!$Publish) { Write-Output 'Dry run complete. Use -Publish to dispatch the protected workflow.'; return }
if ($env:TV_REPOSITORY -notmatch '^[a-zA-Z0-9_-]+/[a-zA-Z0-9_.-]+$') { throw 'Set TV_REPOSITORY' }
$changes = git -C $projectRoot status --porcelain
if ($LASTEXITCODE -or $changes) { throw 'Commit changes and push main first' }
$commit = git -C $projectRoot rev-parse HEAD
if ($LASTEXITCODE) { throw 'Missing HEAD' }
gh workflow run publish-config.yml --repo $env:TV_REPOSITORY --ref main -f "revision=$commit"
if ($LASTEXITCODE) { throw 'Workflow dispatch failed' }
