$dirs = @('app\build\intermediates\merged_native_libs','app\build\intermediates\stripped_native_libs','app\build\intermediates\packaged_debug_native_libs')
foreach ($d in $dirs) {
  if (Test-Path $d) {
    Get-ChildItem $d -Recurse -Filter *.so | ForEach-Object { "$($_.FullName)  $($_.Length)  $($_.LastWriteTime)" }
  } else { "MISSING: $d" }
}
