[CmdletBinding()]
param(
    [switch]$Apply,
    [ValidatePattern('^chubb-apac-claims-mvp(?:-[a-z0-9]+)*$')]
    [string]$ProjectName = 'chubb-apac-claims-mvp'
)

$ErrorActionPreference = 'Stop'
$repository = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$composeFile = Join-Path $repository 'compose.yaml'
$composeArgs = @('compose', '--project-name', $ProjectName, '--project-directory', $repository, '--file', $composeFile)

Write-Output "Reset target: $ProjectName ($composeFile)"
Write-Output "This deletes $($ProjectName)_claims-data and $($ProjectName)_kafka-data, including all local claims, attachments and Kafka history."
if (-not $Apply) {
    Write-Output 'Preview only. Pass -Apply to delete those volumes and restart the demo with fresh seed data.'
    return
}

& docker @composeArgs config --quiet
if ($LASTEXITCODE -ne 0) { throw "Compose configuration failed ($LASTEXITCODE)." }
& docker @composeArgs down --volumes
if ($LASTEXITCODE -ne 0) { throw "Demo cleanup failed ($LASTEXITCODE)." }
& docker @composeArgs up --build --detach
if ($LASTEXITCODE -ne 0) { throw "Demo startup failed ($LASTEXITCODE)." }
Write-Output 'Demo containers started. Run scripts/smoke-check.ps1 to wait for seeding and Kafka projections.'
