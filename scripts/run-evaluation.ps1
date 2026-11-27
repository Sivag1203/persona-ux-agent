# Starts a UX test run through the REST API and waits for it to finish. Prints persona outcomes and top issues.
# Signs in with UXAGENT_USER / UXAGENT_PASSWORD (or -Username / -Password). ASCII only (Windows PowerShell 5.1).
# Example: .\scripts\run-evaluation.ps1 -Version A -Journeys purchase -Mode scripted -Api http://localhost:3000
param(
    [ValidateSet('A', 'B')] [string] $Version = 'A',
    [string[]] $Journeys = @('purchase'),
    [string[]] $Personas = @('first-time-cautious', 'low-vision-keyboard', 'impatient-power-user', 'non-native-english'),
    [ValidateSet('scripted', 'ai-guided')] [string] $Mode = 'scripted',
    [string] $Api = 'http://localhost:8080',
    [string] $Username = $env:UXAGENT_USER,
    [string] $Password = $env:UXAGENT_PASSWORD,
    [int] $TimeoutMinutes = 12
)
$ErrorActionPreference = 'Stop'
if (-not $Username -or -not $Password) { throw 'Set UXAGENT_USER and UXAGENT_PASSWORD (or pass -Username/-Password).' }
$Journeys = @($Journeys | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$Personas = @($Personas | ForEach-Object { $_ -split ',' } | Where-Object { $_ })

# Session + CSRF: fetch the XSRF-TOKEN cookie, then send it back as the X-XSRF-TOKEN header on every POST.
Invoke-WebRequest -UseBasicParsing "$Api/api/auth/csrf" -SessionVariable session | Out-Null
function Get-Xsrf { ($session.Cookies.GetCookies($Api) | Where-Object { $_.Name -eq 'XSRF-TOKEN' }).Value }
function Invoke-Post($path, $body) {
    Invoke-RestMethod -Method Post -Uri "$Api$path" -WebSession $session -ContentType 'application/json' -Body ($body | ConvertTo-Json -Depth 5) -Headers @{ 'X-XSRF-TOKEN' = (Get-Xsrf) }
}
Invoke-Post '/api/auth/login' @{ username = $Username; password = $Password } | Out-Null

$target = (Invoke-RestMethod "$Api/api/targets" -WebSession $session) | Where-Object { $_.versionLabel -like "$Version*" -and $_.kind -ne 'EXTERNAL' } | Select-Object -First 1
if (-not $target) { throw "No target registered for version $Version" }
$e = Invoke-Post '/api/evaluations' @{ targetId = $target.id; journeyKeys = $Journeys; personaKeys = $Personas; mode = $Mode }
Write-Host "Test run $($e.id) started ($($e.runs.Count) persona runs, $Mode, version $Version)"
$deadline = (Get-Date).AddMinutes($TimeoutMinutes)
do {
    Start-Sleep -Seconds 5
    $e = Invoke-RestMethod "$Api/api/evaluations/$($e.id)" -WebSession $session
} while ($e.status -notin @('COMPLETED', 'CANCELLED', 'INTERRUPTED') -and (Get-Date) -lt $deadline)
Write-Host "Status: $($e.status); issues: $($e.findingsStatus) - $($e.findingsMessage)"
$e.runs | Select-Object journeyKey, personaKey, status, stepCount, highestMilestone, llmCalls, aiFallbacks, outcomeDetail | Format-Table -AutoSize | Out-String -Width 220 | Write-Host
$f = Invoke-RestMethod "$Api/api/findings?run=$($e.id)" -WebSession $session
$f | ForEach-Object { $_.finding } | Select-Object -First 30 publicId, priority, severity, evidenceTier, ruleId, title, pageKey | Format-Table -AutoSize | Out-String -Width 220 | Write-Host
$e.id
