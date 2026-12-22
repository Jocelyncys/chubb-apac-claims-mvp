[CmdletBinding()]
param(
    [uri]$BaseUrl = 'http://127.0.0.1:4200',
    [ValidateRange(1, 300)]
    [int]$WaitSeconds = 60
)

$ErrorActionPreference = 'Stop'
$api = $BaseUrl.AbsoluteUri.TrimEnd('/') + '/api'

function Read-ClaimsApi([string]$Path) {
    $correlation = [guid]::NewGuid().ToString()
    $response = Invoke-WebRequest -Uri "$api$Path" -UseBasicParsing -TimeoutSec 5 -Headers @{
        'X-Demo-Actor' = 'staff-apac'
        'X-Correlation-Id' = $correlation
    }
    if ([string]$response.Headers['X-Correlation-Id'] -ne $correlation) {
        throw "Correlation header mismatch on $Path."
    }
    # Windows PowerShell 5.1 emits a JSON array as one object; assigning first unrolls it into items.
    $data = $response.Content | ConvertFrom-Json
    $data
}

$deadline = [DateTime]::UtcNow.AddSeconds($WaitSeconds)
do {
    try {
        $claims = @(Read-ClaimsApi '/claims')
        $closed = $claims | Where-Object status -In 'SETTLED', 'REJECTED' | Select-Object -First 1
        if (-not $closed) { throw 'The queue does not contain a decided demo claim yet.' }

        $detail = Read-ClaimsApi "/claims/$($closed.id)"
        $last = $detail.timeline | Select-Object -Last 1
        if ($last.eventType -ne 'claim.decided' -or $last.version -ne $detail.claim.version -or
                $last.status -ne $detail.claim.status) {
            throw "Decision projection for $($closed.id) has not caught up."
        }

        $expected = @{}
        $openClaims = @($claims | Where-Object status -NotIn 'SETTLED', 'REJECTED', 'WITHDRAWN')
        foreach ($group in ($openClaims | Group-Object market, currency)) {
            $amount = [decimal]0
            foreach ($claim in $group.Group) { $amount += [decimal]$claim.estimatedAmount }
            $expected[$group.Name] = @{ Count = $group.Count; Amount = $amount }
        }
        $exposure = @(Read-ClaimsApi '/exposure')
        foreach ($row in $exposure) {
            $bucket = "$($row.market), $($row.currency)"
            $group = $expected[$bucket]
            if ($null -eq $group -or $row.openCount -ne $group.Count -or [decimal]$row.amount -ne $group.Amount) {
                throw "Open exposure for $bucket has not caught up."
            }
            $expected.Remove($bucket)
        }
        if ($expected.Count -ne 0) { throw 'The exposure projection is missing open currency buckets.' }

        Write-Output "PASS: API and correlation headers, decision timeline, and $($exposure.Count) exposure buckets match $($claims.Count) claims."
        return
    } catch {
        $lastError = $_
        if ([DateTime]::UtcNow -lt $deadline) { Start-Sleep -Seconds 1 }
    }
} while ([DateTime]::UtcNow -lt $deadline)

throw "Smoke check failed at $BaseUrl after $WaitSeconds seconds. $lastError"
