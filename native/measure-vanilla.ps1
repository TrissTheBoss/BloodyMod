param(
    [Parameter(Mandatory = $true)][string]$PresentMon,
    [Parameter(Mandatory = $true)][int]$ClientProcessId
)

$ErrorActionPreference = 'Stop'
$capture = (Resolve-Path -LiteralPath $PresentMon).Path
$null = Get-Process -Id $ClientProcessId
$output = Join-Path $PSScriptRoot ('../build/benchmark/' + [Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $output | Out-Null
$output = (Resolve-Path -LiteralPath $output).Path
$culture = [Globalization.CultureInfo]::InvariantCulture

foreach ($trial in 1..3) {
    $csv = Join-Path $output "vanilla-$trial.csv"
    $previousPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        $messages = @(& $capture --process_id $ClientProcessId --session_name "BloodyMod-$PID" --delay 10 --timed 15 `
            --terminate_after_timed --no_console_stats --no_track_display --no_track_gpu --no_track_input `
            --set_circular_buffer_size 32768 --v1_metrics --output_file $csv 2>&1 | ForEach-Object { "$_" })
        $captureExit = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previousPreference
    }
    $messages | ForEach-Object { Write-Host $_ }
    if ($captureExit -ne 0) { throw "PresentMon exited with $captureExit" }
    if ($messages -match 'events were lost|overflowed present events|lost trace buffers') {
        throw "PresentMon lost events during trial $trial"
    }
    $rows = @(Import-Csv -LiteralPath $csv)
    if (@($rows.SwapChainAddress | Sort-Object -Unique).Count -ne 1) {
        throw "Expected one active swapchain in $csv"
    }
    $times = @($rows | ForEach-Object { [double]::Parse($_.msBetweenPresents, $culture) } |
        Where-Object { $_ -gt 0 } | Sort-Object)
    if ($times.Count -lt 100) { throw "Expected at least 100 presents in $csv" }
    $mid = [int][Math]::Floor($times.Count / 2)
    $median = if ($times.Count % 2 -eq 1) { $times[$mid] } else { ($times[$mid - 1] + $times[$mid]) / 2 }
    $p95 = $times[[int][Math]::Ceiling($times.Count * 0.95) - 1]
    [pscustomobject]@{
        Trial = $trial
        Samples = $times.Count
        MedianMs = [Math]::Round($median, 3)
        P95Ms = [Math]::Round($p95, 3)
        Csv = $csv
    }
}
