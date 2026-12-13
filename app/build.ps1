# NOTE: "Stop" would abort the script whenever a build tool (javac/aapt2)
# prints warnings to stderr (PS 5.1 wraps stderr into error records).
# Failures are detected via $LASTEXITCODE checks instead.
$ErrorActionPreference = "Continue"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Sdk = Join-Path (Split-Path -Parent $Root) ".build\sdk"
$Tools = Join-Path (Split-Path -Parent $Root) ".build\tools"
$Jdk = Join-Path $Tools "jdk-17.0.21.1+2"
$Bt = Join-Path $Sdk "build-tools\34.0.0"
$Platform = Join-Path $Sdk "platforms\android-34"
$AndroidJar = Join-Path $Platform "android.jar"

$env:JAVA_HOME = $Jdk
$env:PATH = "$Jdk\bin;$env:PATH"

# NOTE: aapt2.exe cannot handle non-ASCII (CJK) paths on Windows (error 2).
# So res / manifest / android.jar are mirrored into an ASCII temp dir for aapt2.
$Ascii = Join-Path ([System.IO.Path]::GetTempPath()) "decktop-app-build"
Remove-Item -Recurse -Force $Ascii -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path "$Ascii\flat", "$Ascii\gen" | Out-Null

$Src = Join-Path $Root "src\main\java"
$Res = Join-Path $Root "src\main\res"
$Manifest = Join-Path $Root "src\main\AndroidManifest.xml"
$Out = Join-Path $Root "build"
$Stage = Join-Path $Out "stage"
$FinalApk = Join-Path $Root "status-panel.apk"

Copy-Item -Recurse $Res "$Ascii\res"
Copy-Item $Manifest "$Ascii\AndroidManifest.xml"
Copy-Item $AndroidJar "$Ascii\android.jar"

if (Test-Path $Stage) { Remove-Item -Recurse -Force $Stage }
New-Item -ItemType Directory -Force -Path (Join-Path $Stage "classes"), (Join-Path $Stage "dex"), (Join-Path $Stage "gen") | Out-Null

Write-Host "== 1) aapt2 compile"
& (Join-Path $Bt "aapt2.exe") compile --dir "$Ascii\res" -o (Join-Path $Ascii "flat\res.zip")
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "== 2) aapt2 link"
& (Join-Path $Bt "aapt2.exe") link `
  -o (Join-Path $Ascii "flat\base.apk") `
  -I "$Ascii\android.jar" `
  --manifest "$Ascii\AndroidManifest.xml" `
  -R (Join-Path $Ascii "flat\res.zip") `
  --java (Join-Path $Ascii "gen") `
  --auto-add-overlay `
  --min-sdk-version 24 `
  --target-sdk-version 34
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "== 3) javac"
$sources = @()
Get-ChildItem -Recurse -Filter *.java $Src | ForEach-Object { $sources += $_.FullName }
Get-ChildItem -Recurse -Filter *.java (Join-Path $Ascii "gen") | ForEach-Object { $sources += $_.FullName }
$sourcesFile = Join-Path $Ascii "sources.txt"
# javac reads @file lists with the platform ANSI codepage (GBK), so write GBK.
[System.IO.File]::WriteAllLines($sourcesFile, $sources, [System.Text.Encoding]::GetEncoding(936))
& (Join-Path $Jdk "bin\javac.exe") -source 17 -target 17 -encoding UTF-8 -classpath $AndroidJar -d (Join-Path $Stage "classes") "@$sourcesFile"
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "== 4) d8"
$classes = @()
Get-ChildItem -Recurse -Filter *.class (Join-Path $Stage "classes") | ForEach-Object { $classes += $_.FullName }
& (Join-Path $Bt "d8.bat") --lib $AndroidJar --output (Join-Path $Stage "dex") $classes
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "== 5) package dex into apk"
Copy-Item (Join-Path $Ascii "flat\base.apk") (Join-Path $Ascii "flat\unsigned.apk") -Force
$dex = Join-Path $Stage "dex\classes.dex"
& (Join-Path $Jdk "bin\jar.exe") uf (Join-Path $Ascii "flat\unsigned.apk") -C (Join-Path $Stage "dex") classes.dex
if ($LASTEXITCODE -ne 0) { throw "jar add dex failed" }

Write-Host "== 6) zipalign"
& (Join-Path $Bt "zipalign.exe") -f -p 4 (Join-Path $Ascii "flat\unsigned.apk") (Join-Path $Ascii "flat\aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "== 7) sign"
# apksigner (JVM) also chokes on CJK paths -> sign inside the ASCII dir, then copy out.
$ks = Join-Path $Root "debug.keystore"
if (-not (Test-Path $ks)) {
  & (Join-Path $Jdk "bin\keytool.exe") -genkeypair -v -keystore $ks -alias status -keyalg RSA -keysize 2048 -validity 10000 -storepass android -keypass android -dname "CN=StatusApp, OU=Personal, O=Personal, L=NA, ST=NA, C=CN" 2>&1 | Out-Null
}
Copy-Item $ks "$Ascii\debug.keystore" -Force
& (Join-Path $Bt "apksigner.bat") sign --ks "$Ascii\debug.keystore" --ks-key-alias status --ks-pass pass:android --key-pass pass:android --out "$Ascii\flat\signed.apk" (Join-Path $Ascii "flat\aligned.apk")
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
Copy-Item "$Ascii\flat\signed.apk" $FinalApk -Force

Write-Host "== 8) verify"
& (Join-Path $Bt "apksigner.bat") verify --print-certs "$Ascii\flat\signed.apk"

Get-Item $FinalApk | Select-Object FullName, Length
Write-Host "BUILD_OK"
