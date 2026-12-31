$path = 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\app\src\main\res\drawable\bg_world_map.xml'
$regions = @(
    @(60, 45, 28, 22),
    @(85, 105, 14, 26),
    @(170, 42, 16, 12),
    @(175, 85, 16, 24),
    @(250, 50, 34, 20),
    @(295, 115, 14, 9)
)
$sb = [System.Text.StringBuilder]::new()
[void]$sb.AppendLine('<?xml version="1.0" encoding="utf-8"?>')
[void]$sb.AppendLine('<!--')
[void]$sb.AppendLine('    Subtle dotted world map for the upper section of the home screen.')
[void]$sb.AppendLine('    Dots are clipped to rough continent regions so the pattern reads')
[void]$sb.AppendLine('    as a map without inventing any data. Purely decorative.')
[void]$sb.AppendLine('-->')
[void]$sb.AppendLine('<vector xmlns:android="http://schemas.android.com/apk/res/android"')
[void]$sb.AppendLine('    android:width="360dp"')
[void]$sb.AppendLine('    android:height="160dp"')
[void]$sb.AppendLine('    android:viewportWidth="360"')
[void]$sb.AppendLine('    android:viewportHeight="160">')
[void]$sb.AppendLine('    <path')
[void]$sb.AppendLine('        android:fillColor="@color/map_dot"')
[void]$sb.AppendLine('        android:pathData="')
$r = 1.3
$count = 0
for ($y = 6; $y -le 154; $y += 6) {
    for ($x = 6; $x -le 354; $x += 6) {
        $inside = $false
        foreach ($reg in $regions) {
            $dx = $x - $reg[0]
            $dy = $y - $reg[1]
            if ((($dx * $dx) / ($reg[2] * $reg[2]) + ($dy * $dy) / ($reg[3] * $reg[3])) -le 1) { $inside = $true; break }
        }
        if (-not $inside) { continue }
        $jx = (($x * 7919 + $y * 104729) % 7) - 3
        $jy = (($x * 15485863 + $y * 3281) % 5) - 2
        $px = $x + $jx
        $py = $y + $jy
        [void]$sb.Append("M$($px - $r),$py a$r,$r 0 1,1 $(2 * $r),0 a$r,$r 0 1,1 $(-2 * $r),0 ")
        $count++
    }
}
[void]$sb.AppendLine('" />')
[void]$sb.AppendLine('</vector>')
Set-Content -LiteralPath $path -Value $sb.ToString()
Write-Output "world map dots: $count"