$t = [System.IO.File]::ReadAllText('c:\Users\vjojh\Documents\Sandbox\Hide_VPN\ui_dump.xml')
$lines = foreach ($needle in @('CONNECT', 'Tap to choose a server', 'SERVER', 'Disconnected')) {
    $i = $t.IndexOf('text="' + $needle + '"')
    if ($i -ge 0) {
        $b = $t.IndexOf('bounds="', $i)
        $seg = $t.Substring($b, 40)
        $m = [regex]::Match($seg, 'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')
        if ($m.Success) {
            $x1 = [int]$m.Groups[1].Value; $y1 = [int]$m.Groups[2].Value
            $x2 = [int]$m.Groups[3].Value; $y2 = [int]$m.Groups[4].Value
            $cx = ($x1 + $x2) / 2; $cy = ($y1 + $y2) / 2
            "$needle bounds=[$x1,$y1][$x2,$y2] center=$cx,$cy"
        } else {
            "$needle bounds=NOT_FOUND"
        }
    } else {
        "$needle text=NOT_FOUND"
    }
}
$lines | Out-File -FilePath 'c:\Users\vjojh\Documents\Sandbox\Hide_VPN\bounds_out.txt' -Encoding utf8