param(
    [decimal]$InitialBalance = 1000,
    [decimal]$Amount = 25
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$suffix = [guid]::NewGuid().ToString('N').Substring(0, 8)
$password = 'FinBank123!'

function Register-User([string]$email, [string]$name) {
    $body = @{ email = $email; password = $password; name = $name } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/auth/register' -ContentType 'application/json' -Body $body
}

Push-Location $repoRoot
try {
    $alice = Register-User "alice-$suffix@finbank.local" 'Alice Demo'
    $bob = Register-User "bob-$suffix@finbank.local" 'Bob Demo'
    $aliceHeaders = @{ Authorization = "Bearer $($alice.accessToken)" }
    $bobHeaders = @{ Authorization = "Bearer $($bob.accessToken)" }
    $source = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/accounts' -Headers $aliceHeaders
    $target = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/accounts' -Headers $bobHeaders

    $balanceSql = $InitialBalance.ToString([System.Globalization.CultureInfo]::InvariantCulture)
    docker-compose -f docker-compose.yml exec -T monolith-db psql -U bank -d modular_bank `
        -c "UPDATE accounts.accounts SET balance=$balanceSql WHERE id='$($source.id)';" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo preparar el saldo de demostración' }

    $traceId = ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')).Substring(0, 32)
    $spanId = [guid]::NewGuid().ToString('N').Substring(0, 16)
    $aliceHeaders['Idempotency-Key'] = [guid]::NewGuid().ToString()
    $aliceHeaders['traceparent'] = "00-$traceId-$spanId-01"
    $request = @{
        sourceAccountId = $source.id
        targetAccountId = $target.id
        amount = $Amount
        reference = 'demostracion-reto-5'
    } | ConvertTo-Json
    $transfer = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/transfers' `
        -Headers $aliceHeaders -ContentType 'application/json' -Body $request
    $sourceBalance = Invoke-RestMethod -Uri "http://localhost:8080/accounts/$($source.id)/balance" -Headers $aliceHeaders
    $targetBalance = Invoke-RestMethod -Uri "http://localhost:8080/accounts/$($target.id)/balance" -Headers $bobHeaders
    $deadline = (Get-Date).AddSeconds(10)
    do {
        $notifications = @(Invoke-RestMethod -Uri 'http://localhost:8080/notifications' -Headers $aliceHeaders)
        if ($notifications.Count -gt 0) { break }
        Start-Sleep -Milliseconds 250
    } while ((Get-Date) -lt $deadline)

    [pscustomobject]@{
        TransferId = $transfer.id
        Status = $transfer.status
        SourceBalance = $sourceBalance.amount
        TargetBalance = $targetBalance.amount
        Notifications = $notifications.Count
        TraceId = $traceId
        Tempo = "http://localhost:3000/explore?left=%7B%22datasource%22:%22tempo%22%7D"
    } | Format-List
} finally {
    Pop-Location
}
