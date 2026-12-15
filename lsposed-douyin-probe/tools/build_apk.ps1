#Requires -Version 7
<#
Builds the module APK on a plain Windows box: JDK 17 + downloaded build-tools/android.jar,
no Android Studio and no Gradle required.

    pwsh -File tools/build_apk.ps1
    pwsh -File tools/build_apk.ps1 -VersionName 1.0.1 -VersionCode 2
#>
[CmdletBinding()]
param(
    [string]$OutDir = '',
    [string]$VersionName = '1.0.0',
    [int]$VersionCode = 1,
    [string]$PackageName = 'com.yq.dyprobe'
)

$ErrorActionPreference = 'Stop'
$proj = Split-Path -Parent $PSScriptRoot
if (-not $OutDir) { $OutDir = Join-Path $proj 'dist' }
$build = Join-Path $proj '.build'
$sdk = Join-Path $build 'sdk'
$btRoot = Join-Path $build 'bt'

function Get-File([string]$Url, [string]$Path) {
    if ((Test-Path $Path) -and (Get-Item $Path).Length -gt 10000) { return }
    Write-Host "download $Url"
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Path) | Out-Null
    & curl.exe -sSL --max-time 900 -o $Path $Url
    if (-not (Test-Path $Path) -or (Get-Item $Path).Length -lt 10000) {
        throw "download failed: $Url"
    }
}

if (-not $env:JAVA_HOME) {
    $javac = Get-Command javac -ErrorAction SilentlyContinue
    if (-not $javac) { throw 'JDK 17 is required on PATH or in JAVA_HOME' }
    $env:JAVA_HOME = Split-Path -Parent (Split-Path -Parent $javac.Source)
}

Get-File 'https://dl.google.com/android/repository/build-tools_r34-windows.zip' (Join-Path $build 'build-tools.zip')
Get-File 'https://ghproxy.net/https://raw.githubusercontent.com/Sable/android-platforms/master/android-35/android.jar' (Join-Path $sdk 'android.jar')
Get-File 'https://repo1.maven.org/maven2/io/github/libxposed/api/102.0.0/api-102.0.0.aar' (Join-Path $build 'libxposed.aar')

Add-Type -AssemblyName System.IO.Compression.FileSystem
if (-not (Test-Path (Join-Path $btRoot 'android-14\aapt2.exe'))) {
    [IO.Compression.ZipFile]::ExtractToDirectory((Join-Path $build 'build-tools.zip'), $btRoot, $true)
}
if (-not (Test-Path (Join-Path $build 'libxposed\classes.jar'))) {
    [IO.Compression.ZipFile]::ExtractToDirectory((Join-Path $build 'libxposed.aar'), (Join-Path $build 'libxposed'), $true)
}

$bt = Join-Path $btRoot 'android-14'
$aapt2 = Join-Path $bt 'aapt2.exe'
$zipalign = Join-Path $bt 'zipalign.exe'
$apksigner = Join-Path $bt 'apksigner.bat'
$d8 = Join-Path $bt 'd8.bat'
$androidJar = Join-Path $sdk 'android.jar'
$apiJar = Join-Path $build 'libxposed\classes.jar'

foreach ($d in 'classes', 'dex', 'stubclasses', 'stubs\androidx\annotation') {
    $p = Join-Path $build $d
    if (Test-Path $p) { Remove-Item $p -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $p | Out-Null
}

# aapt2 needs the package attribute that AGP normally injects from `namespace`.
$manifest = (Get-Content (Join-Path $proj 'app\src\main\AndroidManifest.xml') -Raw) `
    -replace '<manifest xmlns:android="http://schemas.android.com/apk/res/android">',
             "<manifest xmlns:android=`"http://schemas.android.com/apk/res/android`" package=`"$PackageName`">"
Set-Content -Encoding utf8 (Join-Path $build 'AndroidManifest.xml') $manifest

# aapt2 on Windows cannot open paths with non-ASCII characters, so run it from the project
# directory with relative paths (works under D:\ai拉屎 as well as an ASCII path).
Push-Location $proj
try {
    & $aapt2 compile --dir 'app\src\main\res' -o '.build\compiled.zip'
    if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }
    & $aapt2 link -o '.build\base.apk' -I '.build\sdk\android.jar' `
        --manifest '.build\AndroidManifest.xml' -R '.build\compiled.zip' `
        --min-sdk-version 26 --target-sdk-version 34 `
        --version-code $VersionCode --version-name $VersionName --auto-add-overlay
    if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }
} finally {
    Pop-Location
}

# androidx.annotation is compile-only; two tiny stubs are enough for javac.
$stub = Join-Path $build 'stubs\androidx\annotation'
Set-Content -Encoding utf8 (Join-Path $stub 'NonNull.java') "package androidx.annotation;`npublic @interface NonNull {}`n"
Set-Content -Encoding utf8 (Join-Path $stub 'Nullable.java') "package androidx.annotation;`npublic @interface Nullable {}`n"
& javac -encoding UTF-8 -source 17 -target 17 -nowarn -d (Join-Path $build 'stubclasses') `
    @((Join-Path $stub 'NonNull.java'), (Join-Path $stub 'Nullable.java'))
if ($LASTEXITCODE -ne 0) { throw 'stub javac failed' }

$sources = @(Get-ChildItem (Join-Path $proj 'app\src\main\java') -Recurse -Filter *.java |
    Select-Object -ExpandProperty FullName)
& javac -encoding UTF-8 -source 17 -target 17 -nowarn `
    -cp "$androidJar;$apiJar;$(Join-Path $build 'stubclasses')" -d (Join-Path $build 'classes') $sources
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

$classes = @(Get-ChildItem (Join-Path $build 'classes') -Recurse -Filter *.class |
    Select-Object -ExpandProperty FullName)
& $d8 --release --min-api 26 --lib $androidJar --output (Join-Path $build 'dex') $classes
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

Copy-Item (Join-Path $build 'base.apk') (Join-Path $build 'unsigned.apk') -Force
$zip = [IO.Compression.ZipFile]::Open((Join-Path $build 'unsigned.apk'), 'Update')
function Add-Entry($archive, [string]$Name, [string]$Path) {
    $existing = $archive.GetEntry($Name)
    if ($existing) { $existing.Delete() }
    $entry = $archive.CreateEntry($Name, [IO.Compression.CompressionLevel]::Optimal)
    $stream = $entry.Open()
    $bytes = [IO.File]::ReadAllBytes($Path)
    $stream.Write($bytes, 0, $bytes.Length)
    $stream.Dispose()
}
Add-Entry $zip 'classes.dex' (Join-Path $build 'dex\classes.dex')
$meta = Join-Path $proj 'app\src\main\resources\META-INF'
foreach ($file in Get-ChildItem $meta -Recurse -File) {
    $rel = 'META-INF/' + $file.FullName.Substring($meta.Length + 1).Replace('\', '/')
    Add-Entry $zip $rel $file.FullName
}
$zip.Dispose()

& $zipalign -f -p 4 (Join-Path $build 'unsigned.apk') (Join-Path $build 'aligned.apk')
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$ks = Join-Path $build 'debug.keystore'
if (-not (Test-Path $ks)) {
    & keytool -genkeypair -keystore $ks -storepass android -keypass android -alias dyprobe `
        -keyalg RSA -keysize 2048 -validity 10000 `
        -dname 'CN=DouyinProbe, OU=Debug, O=Local, C=CN'
}

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null
$apk = Join-Path $OutDir "DouyinProbe-$VersionName-debug.apk"
& $apksigner sign --ks $ks --ks-pass pass:android --key-pass pass:android --ks-key-alias dyprobe `
    --min-sdk-version 26 --out $apk (Join-Path $build 'aligned.apk')
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
& $apksigner verify --verbose $apk | Select-Object -First 6

Write-Host "APK: $apk ($([math]::Round((Get-Item $apk).Length / 1KB, 1)) KB)"
