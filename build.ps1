# Build the Xposed module APK without Gradle:
#   javac -> d8 -> aapt2 link -> zip -> zipalign -> apksigner
#
# Usage:  powershell -NoProfile -ExecutionPolicy Bypass -File build.ps1
# Output: build\ekwingx.apk

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$tools = Join-Path $root 'tools'
$sdk = Join-Path $tools 'android-sdk'
$apijar = Join-Path $tools 'api-82.jar'
$build = Join-Path $root 'build'

$platform = Join-Path $sdk 'platforms\android-34\android.jar'
$bt = Join-Path $sdk 'build-tools\34.0.0'
$aapt2 = Join-Path $bt 'aapt2.exe'
$d8 = Join-Path $bt 'd8.bat'
$zipalign = Join-Path $bt 'zipalign.exe'
$apksigner = Join-Path $bt 'apksigner.bat'

foreach ($p in @($platform, $apijar, $aapt2, $d8, $zipalign, $apksigner)) {
    if (-not (Test-Path $p)) { throw "missing: $p" }
}

New-Item -ItemType Directory -Force $build | Out-Null
$classes = Join-Path $build 'classes'
$dexdir = Join-Path $build 'dex'
Remove-Item -Recurse -Force $classes, $dexdir -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force $classes | Out-Null
New-Item -ItemType Directory -Force $dexdir | Out-Null

# 1) javac
$srcs = @(Get-ChildItem (Join-Path $root 'src') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
Write-Host "[1/6] javac ($($srcs.Count) files)"
& javac --release 8 -encoding UTF-8 -cp "$apijar;$platform" -d $classes @srcs
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

# 2) d8
# 直接喂 .class，不用 jar：javac 25 生成的合成访问器经 jar 中转时 R8 容易 NPE。
# api-82.jar 必须同时作为 --lib；另外模块里不能用匿名内部类（this$0 会让 R8 崩）。
Write-Host '[2/6] d8'
$classFiles = @(Get-ChildItem $classes -Recurse -Filter *.class | ForEach-Object { $_.FullName })
Write-Host "     classes: $($classFiles.Count)"
$d8Args = @('--lib', $platform, '--lib', $apijar, '--min-api', '21', '--output', $dexdir) + $classFiles
& $d8 @d8Args
Write-Host "     d8 exit=$LASTEXITCODE"
$dexFile = Join-Path $dexdir 'classes.dex'
if (-not (Test-Path $dexFile)) { throw "d8 produced no classes.dex" }

# 3) aapt2 link
Write-Host '[3/6] aapt2 link'
$base = Join-Path $build 'base.apk'
Remove-Item -Force $base -ErrorAction SilentlyContinue

$resDir = Join-Path $root 'res'
$resZip = Join-Path $build 'res.zip'
$resArgs = @()
if (Test-Path $resDir) {
    Remove-Item -Force $resZip -ErrorAction SilentlyContinue
    & $aapt2 compile --dir $resDir -o $resZip
    if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }
    $resArgs = @('-R', $resZip, '--auto-add-overlay')
    Write-Host "     compiled resources: $resDir"
}

& $aapt2 link -o $base --manifest (Join-Path $root 'AndroidManifest.xml') `
    -I $platform --min-sdk-version 21 --target-sdk-version 31 @resArgs
if (-not (Test-Path $base)) { throw 'aapt2 failed' }

# 4) add classes.dex + assets/xposed_init
Write-Host '[4/6] package'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open($base, 'Update')
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $dexFile, 'classes.dex') | Out-Null
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, (Join-Path $root 'assets\xposed_init'), 'assets/xposed_init') | Out-Null
} finally { $zip.Dispose() }

# 5) zipalign
Write-Host '[5/6] zipalign'
$aligned = Join-Path $build 'aligned.apk'
Remove-Item -Force $aligned -ErrorAction SilentlyContinue
& $zipalign -f 4 $base $aligned
if (-not (Test-Path $aligned)) { throw 'zipalign failed' }

# 6) sign (create a debug keystore on first run)
Write-Host '[6/6] apksigner'
$ks = Join-Path $tools 'debug.keystore'
if (-not (Test-Path $ks)) {
    & keytool -genkeypair -keystore $ks -alias ekwingx -keyalg RSA -keysize 2048 `
        -validity 10000 -storepass ekwingx -keypass ekwingx `
        -dname 'CN=ekwingx, O=local' 2>&1 | Out-Null
}
$out = Join-Path $build 'ekwingx.apk'
Remove-Item -Force $out -ErrorAction SilentlyContinue
& $apksigner sign --ks $ks --ks-pass pass:ekwingx --key-pass pass:ekwingx --out $out $aligned
if (-not (Test-Path $out)) { throw 'apksigner failed' }

Write-Host "OK -> $out"
