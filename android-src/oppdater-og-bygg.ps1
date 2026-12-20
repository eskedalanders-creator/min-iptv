# Henter siste versjon av appen og Android-kildene fra GitHub, og bygger APK-en på nytt.
$ProgressPreference = 'SilentlyContinue'
$root = 'E:\Min-IPTV'
$aa = "$root\android-app"
$ref = $env:MINIPTV_REF; if (-not $ref) { $ref = 'main' }
$b = "https://raw.githubusercontent.com/eskedalanders-creator/min-iptv/$ref"
Start-Transcript -Path "$aa\oppdater.log" -Force | Out-Null
$ok = $true
try {
  foreach ($f in 'index.html','sw.js','manifest.webmanifest','yt.html') {
    Invoke-WebRequest "$b/$f" -OutFile "$root\$f.ny" -UseBasicParsing
    Move-Item "$root\$f.ny" "$root\$f" -Force
    Write-Host "Hentet $f"
  }
  foreach ($f in 'NativePlayerActivity.java','NativePlayerPlugin.java','HomeControlPlugin.java','MainActivity.java') {
    Invoke-WebRequest "$b/android-src/$f" -OutFile "$aa\cast\$f" -UseBasicParsing
    Write-Host "Hentet $f"
  }
  if (-not (Test-Path "$aa\build.ps1.bak")) { Copy-Item "$aa\build.ps1" "$aa\build.ps1.bak" -Force }
  Invoke-WebRequest "$b/android-src/build.ps1" -OutFile "$aa\build.ps1" -UseBasicParsing
  Write-Host "Hentet build.ps1"
} catch {
  Write-Host "FEIL under henting: $_" -ForegroundColor Red
  $ok = $false
}
Stop-Transcript | Out-Null
if ($ok) {
  & powershell -NoProfile -ExecutionPolicy Bypass -File "$aa\build.ps1"
}
"ferdig $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') ok=$ok" | Set-Content "$aa\oppdater-ferdig.txt"
