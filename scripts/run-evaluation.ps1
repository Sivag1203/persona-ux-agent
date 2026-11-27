# Starts an evaluation through the REST API and waits for it to finish. Prints run outcomes and top findings.
# Example: .\scripts\run-evaluation.ps1 -Version A -Journeys purchase -Mode scripted
param(
    [ValidateSet('A', 'B')] [string] $Version = 'A',
    [string[]] $Journeys = @('purchase'),
    [string[]] $Personas = @('first-time-cautious', 'low-vision-keyboard', 'impatient-power-user', 'non-native-english'),
    [ValidateSet('scripted', 'ai-guided')] [string] $Mode = 'scripted',
    [string] $Api = 'http://localhost:8080',
    [int] $TimeoutMinutes = 12
)
$ErrorActionPreference = 'Stop'
# Accept "a,b" as well as arrays (powershell -File passes comma lists as one string).
$Journeys = @($Journeys | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$Personas = @($Personas | ForEach-Object { $_ -split ',' } | Where-Object { $_ })
$target = (Invoke-RestMethod "$Api/api/targets") | Where-Object { $_.versionLabel -like "$Version*" } | Select-Object -First 1
if (-not $target) { throw "No target registered for version $Version" }
$body = @{ targetId = $target.id; journeyKeys = $Journeys; personaKeys = $Personas; mode = $Mode } | ConvertTo-Json
$e = Invoke-RestMethod -Method Post -Uri "$Api/api/evaluations" -ContentType 'application/json' -Body $body
Write-Host "Evaluation $($e.id) started ($($e.runs.Count) runs, $Mode, version $Version)"
$deadline = (Get-Date).AddMinutes($TimeoutMinutes)
do {
    Start-Sleep -Seconds 5
    $e = Invoke-RestMethod "$Api/api/evaluations/$($e.id)"
} while ($e.status -notin @('COMPLETED', 'CANCELLED', 'INTERRUPTED') -and (Get-Date) -lt $deadline)
Write-Host "Status: $($e.status); findings: $($e.findingsStatus) - $($e.findingsMessage)"
$e.runs | Select-Object journeyKey, personaKey, status, stepCount, highestMilestone, llmCalls, aiFallbacks, outcomeDetail | Format-Table -AutoSize | Out-String -Width 220 | Write-Host
$f = Invoke-RestMethod "$Api/api/evaluations/$($e.id)/findings"
$f | Select-Object -First 30 publicId, severity, priorityScore, evidenceTier, ruleId, title, pageKey | Format-Table -AutoSize | Out-String -Width 220 | Write-Host
$e.id
