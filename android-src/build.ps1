$ErrorActionPreference = 'Continue'
$ProgressPreference = 'SilentlyContinue'
$root = $PSScriptRoot
Set-Location $root
Start-Transcript -Path "$root\build.log" -Force | Out-Null
try {
  $tools = "$root\tools"; New-Item -ItemType Directory -Force $tools | Out-Null
  $env:Path += ";C:\Program Files\nodejs;$env:APPDATA\npm"
  Write-Host "== Node =="; node -v; npm -v

  # --- JDK 17 ---
  if (-not (Test-Path "$tools\jdk\bin\java.exe")) {
    Write-Host "== Laster ned JDK 17 =="
    Invoke-WebRequest "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse" -OutFile "$tools\jdk.zip"
    Expand-Archive "$tools\jdk.zip" "$tools\jdk_tmp" -Force
    $d = Get-ChildItem "$tools\jdk_tmp" | Select-Object -First 1
    Move-Item $d.FullName "$tools\jdk" -Force
    Remove-Item "$tools\jdk_tmp","$tools\jdk.zip" -Recurse -Force
  }
  $env:JAVA_HOME = "$tools\jdk"; $env:Path = "$env:JAVA_HOME\bin;$env:Path"
  java -version

  # --- Android SDK ---
  $sdk = "$tools\android-sdk"; $env:ANDROID_HOME = $sdk; $env:ANDROID_SDK_ROOT = $sdk
  if (-not (Test-Path "$sdk\cmdline-tools\latest\bin\sdkmanager.bat")) {
    Write-Host "== Laster ned Android command-line tools =="
    Invoke-WebRequest "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" -OutFile "$tools\cmd.zip"
    Expand-Archive "$tools\cmd.zip" "$tools\cmd_tmp" -Force
    New-Item -ItemType Directory -Force "$sdk\cmdline-tools" | Out-Null
    Move-Item "$tools\cmd_tmp\cmdline-tools" "$sdk\cmdline-tools\latest" -Force
    Remove-Item "$tools\cmd_tmp","$tools\cmd.zip" -Recurse -Force
  }
  $sm = "$sdk\cmdline-tools\latest\bin\sdkmanager.bat"
  Write-Host "== Android-lisenser og pakker (kan ta noen minutter) =="
  $yes = ("y`n" * 30)
  $yes | & $sm --licenses | Out-Null
  & $sm "platform-tools" "platforms;android-34" "build-tools;34.0.0"
  if ($LASTEXITCODE -ne 0) { throw "sdkmanager feilet" }

  # --- npm-pakker ---
  Write-Host "== npm install =="
  npm install --no-audit --no-fund
  if ($LASTEXITCODE -ne 0) { throw "npm install feilet" }

  # --- www ---
  Write-Host "== Setter sammen app-filene =="
  if (Test-Path "$root\www") { Remove-Item "$root\www" -Recurse -Force }
  New-Item -ItemType Directory -Force "$root\www\lib\fonts" | Out-Null
  foreach($f in "index.html","manifest.webmanifest","bg.svg","icon.svg","icon-192.png","icon-512.png"){ Copy-Item "$root\..\$f" "$root\www\$f" -Force }
  if (Test-Path "$root\hc-default.json") { Copy-Item "$root\hc-default.json" "$root\www\hc-default.json" -Force; Write-Host "Home Control-adresse (lokal fil) tatt med" }
  if (Test-Path "$root\seed.json") { Copy-Item "$root\seed.json" "$root\www\seed.json" -Force; Write-Host "Innlogging (seed.json) tatt med" }
  Copy-Item "$root\node_modules\hls.js\dist\hls.min.js" "$root\www\lib\hls.min.js"
  Copy-Item "$root\node_modules\mpegts.js\dist\mpegts.js" "$root\www\lib\mpegts.js"
  $fo = "$root\node_modules\@fontsource\bebas-neue"
  Copy-Item "$fo\files\bebas-neue-latin-400-normal.woff2" "$root\www\lib\fonts\" -ErrorAction SilentlyContinue
  Copy-Item "$fo\files\bebas-neue-latin-ext-400-normal.woff2" "$root\www\lib\fonts\" -ErrorAction SilentlyContinue
  $css = (Get-Content "$fo\400.css" -Raw) -replace '\./files/','fonts/'
  Set-Content "$root\www\lib\bebas.css" $css -Encoding UTF8
  $h = Get-Content "$root\www\index.html" -Raw -Encoding UTF8
  $h = $h.Replace('https://cdn.jsdelivr.net/npm/@fontsource/bebas-neue@5.0.8/400.css','lib/bebas.css')
  $h = $h.Replace('https://cdn.jsdelivr.net/npm/hls.js@1/dist/hls.min.js','lib/hls.min.js')
  $h = $h.Replace('https://cdn.jsdelivr.net/npm/mpegts.js@1/dist/mpegts.min.js','lib/mpegts.js')
  [IO.File]::WriteAllText("$root\www\index.html",$h,(New-Object Text.UTF8Encoding $false))

  # --- Android-prosjekt ---
  if (-not (Test-Path "$root\android")) {
    Write-Host "== Lager Android-prosjekt =="
    npx cap add android
    if ($LASTEXITCODE -ne 0) { throw "cap add android feilet" }
  }
  npx cap sync android
  if ($LASTEXITCODE -ne 0) { throw "cap sync feilet" }

  # --- Chromecast (egen innebygd plugin) ---
  $jd = "$root\android\app\src\main\java\no\minitv\app"
  if (Test-Path "$root\cast") { Copy-Item "$root\cast\*.java" $jd -Force; Write-Host "Cast-plugin kopiert" }
  $bg = "$root\android\app\build.gradle"; $g = Get-Content $bg -Raw -Encoding UTF8
  if ($g -notmatch 'play-services-cast-framework') {
    $g = $g.Replace("implementation project(':capacitor-android')", "implementation project(':capacitor-android')`n    implementation 'com.google.android.gms:play-services-cast-framework:21.3.0'`n    implementation 'androidx.mediarouter:mediarouter:1.6.0'")
    [IO.File]::WriteAllText($bg,$g,(New-Object Text.UTF8Encoding $false))
  }

  $vg = "$root\android\variables.gradle"; $v = Get-Content $vg -Raw -Encoding UTF8
  if ($v -match 'minSdkVersion = 22') { $v = $v.Replace('minSdkVersion = 22','minSdkVersion = 23'); [IO.File]::WriteAllText($vg,$v,(New-Object Text.UTF8Encoding $false)) }
  # --- Android Auto (lyd) ---
  $rx = "$root\android\app\src\main\res\xml"; New-Item -ItemType Directory -Force $rx | Out-Null
  if (Test-Path "$root\cast\automotive_app_desc.xml") { Copy-Item "$root\cast\automotive_app_desc.xml" "$rx\automotive_app_desc.xml" -Force }
  $g = Get-Content $bg -Raw -Encoding UTF8
  if ($g -notmatch 'androidx.car.app:app:') {
    $g = $g.Replace("implementation project(':capacitor-android')", "implementation project(':capacitor-android')`n    implementation 'androidx.car.app:app:1.4.0'`n    implementation 'androidx.car.app:app-projected:1.4.0'")
    [IO.File]::WriteAllText($bg,$g,(New-Object Text.UTF8Encoding $false))
  }
  if ($g -notmatch 'media3-session') {
    $g = $g.Replace("implementation project(':capacitor-android')", "implementation project(':capacitor-android')`n    implementation 'androidx.media3:media3-exoplayer:1.4.1'`n    implementation 'androidx.media3:media3-exoplayer-hls:1.4.1'`n    implementation 'androidx.media3:media3-session:1.4.1'")
    [IO.File]::WriteAllText($bg,$g,(New-Object Text.UTF8Encoding $false))
  }

  # --- Manifest: http-strømmer + Android TV ---
  $mf = "$root\android\app\src\main\AndroidManifest.xml"
  $m = Get-Content $mf -Raw -Encoding UTF8
  if ($m -notmatch 'usesCleartextTraffic') { $m = $m.Replace('<application','<application android:usesCleartextTraffic="true"') }
  if ($m -notmatch 'LEANBACK_LAUNCHER') {
    $m = $m.Replace('<category android:name="android.intent.category.LAUNCHER" />','<category android:name="android.intent.category.LAUNCHER" /><category android:name="android.intent.category.LEANBACK_LAUNCHER" />')
    $m = $m.Replace('<application','<uses-feature android:name="android.software.leanback" android:required="false" /><uses-feature android:name="android.hardware.touchscreen" android:required="false" /><application')
    $m = $m.Replace('<application android:usesCleartextTraffic','<application android:banner="@mipmap/ic_launcher" android:usesCleartextTraffic')
  }
  if ($m -notmatch 'AutoMediaService') {
    $m = $m.Replace('</application>','<service android:name=".AutoMediaService" android:exported="true" android:foregroundServiceType="mediaPlayback"><intent-filter><action android:name="androidx.media3.session.MediaLibraryService" /><action android:name="android.media.browse.MediaBrowserService" /></intent-filter></service><meta-data android:name="com.google.android.gms.car.application" android:resource="@xml/automotive_app_desc" /></application>')
    $m = $m.Replace('<uses-permission android:name="android.permission.INTERNET" />','<uses-permission android:name="android.permission.INTERNET" /><uses-permission android:name="android.permission.FOREGROUND_SERVICE" /><uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" /><uses-permission android:name="android.permission.POST_NOTIFICATIONS" /><uses-permission android:name="android.permission.WAKE_LOCK" />')
  }
  if ($m -notmatch 'TvCarService') {
    $m = $m.Replace('</application>','<service android:name=".TvCarService" android:exported="true"><intent-filter><action android:name="androidx.car.app.CarAppService" /><category android:name="androidx.car.app.category.NAVIGATION" /></intent-filter></service><meta-data android:name="androidx.car.app.minCarApiLevel" android:value="1" /></application>')
    $m = $m.Replace('<uses-permission android:name="android.permission.INTERNET" />','<uses-permission android:name="android.permission.INTERNET" /><uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" /><uses-permission android:name="android.permission.ACCESS_COARSE_LOCATION" /><uses-permission android:name="androidx.car.app.NAVIGATION_TEMPLATES" /><uses-permission android:name="androidx.car.app.ACCESS_SURFACE" /><uses-permission android:name="com.google.android.gms.permission.CAR_SPEED" />')
  }
  # Bilde-appen får eget navn i Android Auto, så den skilles fra lyd-appen
  $m = $m.Replace('<service android:name=".TvCarService" android:exported="true">','<service android:name=".TvCarService" android:exported="true" android:label="Eskedals TV (bilde)" android:icon="@mipmap/ic_launcher">')
  # v2: hovedappen (Min IPTV) er bare lyd i Android Auto – bildet ligger i egen app «Eskedals Univers»
  $m = $m.Replace('android:label="Eskedals TV (bilde)"','android:label="Eskedals Univers"')
  $m = $m.Replace('<service android:name=".TvCarService" android:exported="true"','<service android:name=".TvCarService" android:enabled="false" android:exported="true"')
  # v366: innebygd spiller for direkte-TV (TV-bokser)
  if ($m -notmatch 'NativePlayerActivity') { $m = $m.Replace('</application>','<activity android:name=".NativePlayerActivity" android:exported="false" android:theme="@android:style/Theme.Black.NoTitleBar.Fullscreen" android:launchMode="singleTop" android:configChanges="orientation|keyboardHidden|keyboard|screenSize|smallestScreenSize|screenLayout|uiMode|navigation" /></application>') }
  if ($m -notmatch 'OPTIONS_PROVIDER_CLASS_NAME') { $m = $m.Replace('</application>','<meta-data android:name="com.google.android.gms.cast.framework.OPTIONS_PROVIDER_CLASS_NAME" android:value="no.minitv.app.CastOptionsProvider" /></application>') }
  [IO.File]::WriteAllText($mf,$m,(New-Object Text.UTF8Encoding $false))

  # --- Bygg ---
  Write-Host "== Bygger APK (første gang tar det flere minutter) =="
  Push-Location "$root\android"
  "sdk.dir=$($sdk -replace '\\','/')" | Set-Content "local.properties" -Encoding ASCII
  cmd /c "gradlew.bat assembleDebug --no-daemon > ..\gradle.log 2>&1"
  if ($LASTEXITCODE -ne 0) { throw "Gradle-bygget feilet" }
  Pop-Location
  $apk = "$root\android\app\build\outputs\apk\debug\app-debug.apk"
  Copy-Item $apk "$root\Min-IPTV.apk" -Force
  Write-Host "`nFERDIG: $root\Min-IPTV.apk"

  # --- Egen bilde-app for Android Auto (eget pakkenavn, så Android Auto viser den som egen app) ---
  Write-Host "== Bygger Eskedals Univers (bil) =="
  $sx = "$root\android\app\src\main\res\values\strings.xml"
  $ad = "$rx\automotive_app_desc.xml"
  $bk = @{}; foreach($f in @($mf,$bg,$sx,$ad)){ $bk[$f] = [IO.File]::ReadAllText($f) }
  try {
    $m2 = $bk[$mf]
    $m2 = $m2.Replace('<service android:name=".AutoMediaService" android:exported="true"','<service android:name=".AutoMediaService" android:enabled="false" android:exported="true"')
    $m2 = $m2.Replace('<service android:name=".TvCarService" android:enabled="false"','<service android:name=".TvCarService" android:enabled="true"')
    [IO.File]::WriteAllText($mf,$m2,(New-Object Text.UTF8Encoding $false))
    [IO.File]::WriteAllText($bg,$bk[$bg].Replace('applicationId "no.minitv.app"','applicationId "no.minitv.bilde"'),(New-Object Text.UTF8Encoding $false))
    $s2 = [regex]::Replace($bk[$sx],'(<string name="app_name">)[^<]*(</string>)','${1}Eskedals Univers${2}')
    $s2 = [regex]::Replace($s2,'(<string name="title_activity_main">)[^<]*(</string>)','${1}Eskedals Univers${2}')
    [IO.File]::WriteAllText($sx,$s2,(New-Object Text.UTF8Encoding $false))
    [IO.File]::WriteAllText($ad,'<?xml version="1.0" encoding="utf-8"?><automotiveApp><uses name="template" /></automotiveApp>',(New-Object Text.UTF8Encoding $false))
    Push-Location "$root\android"
    cmd /c "gradlew.bat assembleDebug --no-daemon > ..\gradle-bilde.log 2>&1"
    $ok = ($LASTEXITCODE -eq 0)
    Pop-Location
    if ($ok) { Copy-Item $apk "$root\Eskedals-Univers-bil.apk" -Force; Write-Host "FERDIG: $root\Eskedals-Univers-bil.apk" } else { Write-Host "FEIL: bilde-appen ble ikke bygget (se gradle-bilde.log)" -ForegroundColor Red }
  } finally {
    foreach($f in $bk.Keys){ [IO.File]::WriteAllText($f,$bk[$f],(New-Object Text.UTF8Encoding $false)) }
  }
  # --- Installer på telefonen hvis den er koblet til med USB-feilsøking ---
  $adb = "$sdk\platform-tools\adb.exe"
  if (Test-Path $adb) {
    $dev = (& $adb devices) -join "`n"
    if ($dev -match "`tdevice") {
      Write-Host "== Installerer på telefonen =="
      & $adb install -r "$root\Min-IPTV.apk"
      if (Test-Path "$root\Eskedals-Univers-bil.apk") { & $adb install -r "$root\Eskedals-Univers-bil.apk" }
      Write-Host "INSTALLERT"
    } else { Write-Host "Telefonen er ikke koblet til – hopper over installering" }
  }
} catch {
  Write-Host "FEIL: $_" -ForegroundColor Red
}
Stop-Transcript | Out-Null
