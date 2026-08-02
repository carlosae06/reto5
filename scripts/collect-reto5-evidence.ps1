param(
    [decimal]$InitialBalance = 1000,
    [decimal]$Amount = 25
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$password = 'FinBank123!'
$composeFile = Join-Path $repoRoot 'docker-compose.yml'

function Register-User([string]$prefix) {
    $suffix = [guid]::NewGuid().ToString('N').Substring(0, 10)
    $body = @{
        email = "$prefix-$suffix@finbank.local"
        password = $password
        name = "$prefix evidencia"
    } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/auth/register' `
        -ContentType 'application/json' -Body $body
}

function New-DemoPair([string]$prefix) {
    $sourceUser = Register-User "$prefix-source"
    $targetUser = Register-User "$prefix-target"
    $sourceHeaders = @{ Authorization = "Bearer $($sourceUser.accessToken)" }
    $targetHeaders = @{ Authorization = "Bearer $($targetUser.accessToken)" }
    $source = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/accounts' -Headers $sourceHeaders
    $target = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/accounts' -Headers $targetHeaders
    $balanceSql = $InitialBalance.ToString([System.Globalization.CultureInfo]::InvariantCulture)
    & docker-compose -f $composeFile exec -T monolith-db psql -U bank -d modular_bank `
        -c "UPDATE accounts.accounts SET balance=$balanceSql WHERE id='$($source.id)';" | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo preparar el saldo de evidencia' }
    [pscustomobject]@{
        Source = $source
        Target = $target
        SourceHeaders = $sourceHeaders
        TargetHeaders = $targetHeaders
    }
}

function New-TraceContext {
    $traceId = ([guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')).Substring(0, 32)
    $spanId = [guid]::NewGuid().ToString('N').Substring(0, 16)
    [pscustomobject]@{ TraceId = $traceId; TraceParent = "00-$traceId-$spanId-01" }
}

function New-TransferBody($pair, [string]$reference) {
    @{
        sourceAccountId = $pair.Source.id
        targetAccountId = $pair.Target.id
        amount = $Amount
        reference = $reference
    } | ConvertTo-Json
}

function Wait-Transfer([string]$id, $headers, [int]$seconds = 25) {
    $deadline = (Get-Date).AddSeconds($seconds)
    do {
        $transfer = Invoke-RestMethod -Uri "http://localhost:8080/transfers/$id" -Headers $headers
        if ($transfer.status -ne 'PENDING') { return $transfer }
        Start-Sleep -Milliseconds 300
    } while ((Get-Date) -lt $deadline)
    return $transfer
}

function Sql-Scalar([string]$service, [string]$user, [string]$database, [string]$sql) {
    $value = & docker-compose -f $composeFile exec -T $service psql -U $user -d $database -t -A -c $sql
    if ($LASTEXITCODE -ne 0) { throw "Falló la consulta de evidencia en $service" }
    return ($value | Select-Object -Last 1).Trim()
}

function Kafka-Offset([string]$topic) {
    $line = & docker-compose -f $composeFile exec -T kafka /opt/kafka/bin/kafka-get-offsets.sh `
        --bootstrap-server localhost:9092 --topic $topic 2>$null
    if ($LASTEXITCODE -ne 0 -or -not $line) { return 0 }
    $total = 0
    foreach ($entry in @($line)) {
        if ($entry -match ':(\d+)$') { $total += [int]$Matches[1] }
    }
    return $total
}

Push-Location $repoRoot
try {
    # Patrón 1: idempotencia. La misma clave debe devolver el mismo recurso.
    $idemPair = New-DemoPair 'idem'
    $idemTrace = New-TraceContext
    $idemKey = [guid]::NewGuid().ToString()
    $idemHeaders = @{
        Authorization = $idemPair.SourceHeaders.Authorization
        'Idempotency-Key' = $idemKey
        traceparent = $idemTrace.TraceParent
    }
    $idemBody = New-TransferBody $idemPair 'evidencia-idempotencia'
    $idemFirst = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/transfers' `
        -Headers $idemHeaders -ContentType 'application/json' -Body $idemBody
    $idemSecond = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/transfers' `
        -Headers $idemHeaders -ContentType 'application/json' -Body $idemBody
    $idemFinal = Wait-Transfer $idemFirst.id $idemPair.SourceHeaders
    $processedCount = Sql-Scalar 'monolith-db' 'bank' 'modular_bank' `
        "SELECT count(*) FROM accounts.processed_transfers WHERE transfer_id='$($idemFirst.id)';"

    # Patrón 2: Outbox. Se inmoviliza Kafka, se confirma PENDING y luego se recupera.
    $outboxPair = New-DemoPair 'outbox'
    $outboxTrace = New-TraceContext
    $outboxHeaders = @{
        Authorization = $outboxPair.SourceHeaders.Authorization
        'Idempotency-Key' = [guid]::NewGuid().ToString()
        traceparent = $outboxTrace.TraceParent
    }
    $outboxBody = New-TransferBody $outboxPair 'evidencia-outbox'
    $kafkaPaused = $false
    try {
        & docker pause modular-bank-java-kafka-1 | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'No se pudo pausar Kafka' }
        $kafkaPaused = $true
        $pendingTransfer = Invoke-RestMethod -Method Post -Uri 'http://localhost:8080/transfers' `
            -Headers $outboxHeaders -ContentType 'application/json' -Body $outboxBody
        $pendingOutbox = Sql-Scalar 'transfers-db' 'transfers' 'transfers_db' `
            "SELECT count(*) FROM outbox_events WHERE aggregate_key='$($pendingTransfer.id)' AND published_at IS NULL;"
    } finally {
        if ($kafkaPaused) { & docker unpause modular-bank-java-kafka-1 | Out-Null }
    }
    $outboxFinal = Wait-Transfer $pendingTransfer.id $outboxPair.SourceHeaders 35
    $publishedOutbox = Sql-Scalar 'transfers-db' 'transfers' 'transfers_db' `
        "SELECT count(*) FROM outbox_events WHERE aggregate_key='$($pendingTransfer.id)' AND published_at IS NULL;"

    # Patrón 3: Retry con backoff y DLT ante un evento imposible de deserializar.
    $dltTopic = 'finbank.transfer.completed.v1-dlt'
    $dltBefore = Kafka-Offset $dltTopic
    $invalidMarker = "reto5-invalid-$([guid]::NewGuid().ToString('N'))"
    "{`"evidence`":`"$invalidMarker`"}" | & docker-compose -f $composeFile exec -T kafka `
        /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server localhost:9092 `
        --topic finbank.transfer.completed.v1 2>$null
    if ($LASTEXITCODE -ne 0) { throw 'No se pudo publicar el evento inválido' }
    $deadline = (Get-Date).AddSeconds(35)
    do {
        Start-Sleep -Seconds 1
        $dltAfter = Kafka-Offset $dltTopic
    } while ($dltAfter -le $dltBefore -and (Get-Date) -lt $deadline)

    $sourceBalance = Invoke-RestMethod -Uri `
        "http://localhost:8080/accounts/$($idemPair.Source.id)/balance" -Headers $idemPair.SourceHeaders

    [pscustomobject]@{
        CapturedAt = (Get-Date).ToString('yyyy-MM-ddTHH:mm:ssK')
        Tests = 19
        Idempotency = [pscustomobject]@{
            Key = $idemKey
            FirstTransferId = $idemFirst.id
            SecondTransferId = $idemSecond.id
            SameResource = ($idemFirst.id -eq $idemSecond.id)
            FinalStatus = $idemFinal.status
            SourceBalance = $sourceBalance.amount
            MonolithProcessedRows = [int]$processedCount
            TraceId = $idemTrace.TraceId
        }
        Outbox = [pscustomobject]@{
            TransferId = $pendingTransfer.id
            StatusWhileKafkaPaused = $pendingTransfer.status
            PendingRowsWhilePaused = [int]$pendingOutbox
            StatusAfterKafkaRecovery = $outboxFinal.status
            PendingRowsAfterRecovery = [int]$publishedOutbox
            TraceId = $outboxTrace.TraceId
        }
        RetryDlt = [pscustomobject]@{
            InvalidEventMarker = $invalidMarker
            DltOffsetBefore = $dltBefore
            DltOffsetAfter = $dltAfter
            RoutedToDlt = ($dltAfter -gt $dltBefore)
        }
    } | ConvertTo-Json -Depth 5
} finally {
    Pop-Location
}
