# Runs the backend locally (outside Docker) with settings from ../.env.
# Prerequisites: JDK 21, `docker compose up -d db demo-app` (or `node demo-app/server.mjs`).
# Secrets are loaded into this process only; nothing is printed.
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $env:JAVA_HOME) { $env:JAVA_HOME = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Machine') }
$envFile = Join-Path $root '.env'
if (Test-Path $envFile) {
    Get-Content $envFile | Where-Object { $_ -match '^\s*([A-Z0-9_]+)=(.*)$' } | ForEach-Object {
        if ($matches[2] -ne '') { [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process') }
    }
}
New-Item -ItemType Directory -Force (Join-Path $root 'data') | Out-Null
$env:ARTIFACTS_DIR = Join-Path $root 'data\artifacts'
Set-Location (Join-Path $root 'backend')
& .\mvnw.cmd -B -q spring-boot:run
