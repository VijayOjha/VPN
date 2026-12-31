$ErrorActionPreference = 'Stop'
try {
    $wc = New-Object System.Net.WebClient
    $wc.Headers.Add('User-Agent', 'Mozilla/5.0 (compatible; line-length measurement)')
    $csv = $wc.DownloadString('https://www.vpngate.net/api/iphone/')
} catch {
    Write-Host "NETWORK_FAIL: $_"
    exit 1
}

$rows = $csv -split "`r`n|`n|`r" | Where-Object { $_ -notmatch '^\*' -and $_ -notmatch '^#' -and $_.Trim() -ne '' }
Write-Host ("Data rows: " + $rows.Count)

$globalMax = 0
$globalMaxRow = -1
$globalMaxLine = ''
$rowIdx = 0

foreach ($row in $rows) {
    $fields = $row -split ','
    $b64 = $fields[-1]
    if ($b64 -notmatch '^[A-Za-z0-9+/=]+$') { $rowIdx++; continue }
    try {
        $bytes = [Convert]::FromBase64String($b64)
    } catch { $rowIdx++; continue }
    $config = [System.Text.Encoding]::UTF8.GetString($bytes)
    $lines = $config -split "`r`n|`n|`r"
    $lineCount = $lines.Count
    $maxLine = 0
    $maxLineText = ''
    foreach ($l in $lines) {
        if ($l.Length -gt $maxLine) { $maxLine = $l.Length; $maxLineText = $l }
    }
    if ($maxLine -gt $globalMax) {
        $globalMax = $maxLine
        $globalMaxRow = $rowIdx
        $globalMaxLine = $maxLineText
    }
    if ($rowIdx -lt 3) {
        Write-Host ("Row $rowIdx : lines=$lineCount  maxLineLen=$maxLine  firstLineLen=$($lines[0].Length)  totalChars=$($config.Length)")
    }
    $rowIdx++
}

Write-Host ("GLOBAL max line length: $globalMax  (row $globalMaxRow)")
if ($globalMaxLine) {
    $preview = $globalMaxLine
    if ($preview.Length -gt 200) { $preview = $preview.Substring(0, 200) + '...' }
    Write-Host ("Longest line preview: " + $preview)
}

# Show first 12 lines of row 0 config for context
$fields0 = $rows[0] -split ','
$b640 = $fields0[-1]
$bytes0 = [Convert]::FromBase64String($b640)
$config0 = [System.Text.Encoding]::UTF8.GetString($bytes0)
$lines0 = $config0 -split "`r`n|`n|`r"
Write-Host "Row 0 config, first 12 lines:"
for ($j = 0; $j -lt [Math]::Min(12, $lines0.Count); $j++) {
    $t = $lines0[$j]
    if ($t.Length -gt 120) { $t = $t.Substring(0, 120) + '...' }
    Write-Host ("  L$($j+1) len=$($lines0[$j].Length): $t")
}