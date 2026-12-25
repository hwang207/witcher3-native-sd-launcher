$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $Root

# Auto-detect JDK (prefer JAVA_HOME, fall back to javac.exe on PATH)
$JdkBin = $null
if ($env:JAVA_HOME) {
    $Candidate = Join-Path ($env:JAVA_HOME.TrimEnd('\', '/')) "bin"
    if (Test-Path (Join-Path $Candidate "javac.exe")) {
        $JdkBin = $Candidate
    }
}
if (-not $JdkBin) {
    $JavacCmd = Get-Command javac.exe -ErrorAction SilentlyContinue
    if ($JavacCmd) {
        $JdkBin = Split-Path -Parent $JavacCmd.Source
    }
}
if (-not $JdkBin) {
    throw "JDK not found. Install JDK 17+ and set JAVA_HOME or add javac.exe to PATH."
}

# Auto-detect Android SDK
$SdkCandidates = @()
if ($env:ANDROID_HOME) { $SdkCandidates += $env:ANDROID_HOME }
if ($env:ANDROID_SDK_ROOT) { $SdkCandidates += $env:ANDROID_SDK_ROOT }
if ($env:LOCALAPPDATA) { $SdkCandidates += (Join-Path $env:LOCALAPPDATA "Android\Sdk") }
$SdkRoot = $SdkCandidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
if (-not $SdkRoot) {
    throw "Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT."
}

# Auto-detect newest valid Android Build Tools
$BuildToolsRoot = Join-Path $SdkRoot "build-tools"
$BuildTools = $null
if (Test-Path $BuildToolsRoot) {
    $RequiredTools = @("aapt2.exe", "d8.bat", "zipalign.exe", "apksigner.bat")
    $BuildToolsCandidates = Get-ChildItem -Path $BuildToolsRoot -Directory | Where-Object {
        $Dir = $_.FullName
        $VersionPart = ($_.Name -split '-')[0]
        $ParsedVersion = $null
        $IsValidVersion = [version]::TryParse($VersionPart, [ref]$ParsedVersion)
        $HasAllTools = ($RequiredTools | Where-Object { -not (Test-Path (Join-Path $Dir $_)) }).Count -eq 0
        $IsValidVersion -and $HasAllTools
    } | Sort-Object -Property { [version]($_.Name -split '-')[0] } -Descending
    $FirstBt = $BuildToolsCandidates | Select-Object -First 1
    if ($FirstBt) { $BuildTools = $FirstBt.FullName }
}
if (-not $BuildTools) {
    throw "No compatible Android build-tools found under '$BuildToolsRoot' (requires aapt2.exe, d8.bat, zipalign.exe, apksigner.bat)."
}

# Auto-detect Android Platform (prefer android-34, otherwise newest >= 34)
$PreferredJar = Join-Path $SdkRoot "platforms\android-34\android.jar"
$AndroidJar = $null
if (Test-Path $PreferredJar) {
    $AndroidJar = $PreferredJar
} else {
    $PlatformsRoot = Join-Path $SdkRoot "platforms"
    if (Test-Path $PlatformsRoot) {
        $PlatformCandidates = Get-ChildItem -Path $PlatformsRoot -Directory | Where-Object {
            ($_.Name -match '^android-(\d+)$') -and ([int]$Matches[1] -ge 34) -and (Test-Path (Join-Path $_.FullName "android.jar"))
        } | Sort-Object -Property { [void]($_.Name -match '^android-(\d+)$'); [int]$Matches[1] } -Descending
        $FirstPlatform = $PlatformCandidates | Select-Object -First 1
        if ($FirstPlatform) { $AndroidJar = Join-Path $FirstPlatform.FullName "android.jar" }
    }
}
if (-not $AndroidJar) {
    throw "No compatible Android SDK platform (API 34+) found under '$SdkRoot\platforms'."
}

Write-Host "Using JDK:        $JdkBin"
Write-Host "Using BuildTools: $BuildTools"
Write-Host "Using AndroidJar: $AndroidJar"

$Javac = Join-Path $JdkBin "javac.exe"
$Java = Join-Path $JdkBin "java.exe"
$Keytool = Join-Path $JdkBin "keytool.exe"
$Aapt2 = Join-Path $BuildTools "aapt2.exe"
$D8 = Join-Path $BuildTools "d8.bat"
$ZipAlign = Join-Path $BuildTools "zipalign.exe"
$ApkSigner = Join-Path $BuildTools "apksigner.bat"

$BuildDir = Join-Path $Root "build"
$DistDir = Join-Path $Root "dist"
if (Test-Path $BuildDir) { Remove-Item -Recurse -Force $BuildDir }
New-Item -ItemType Directory -Force -Path $BuildDir, "$BuildDir\test-classes", "$BuildDir\classes", "$BuildDir\gen", "$BuildDir\dex", $DistDir | Out-Null

Write-Host "=== [1/6] Running JVM unit tests (PkgSetupTest) ==="
& $Javac --release 11 -encoding UTF-8 -d "$BuildDir\test-classes" `
    "src\dev\custom\witcher3nativesdlauncher\SwitchCrypto.java" `
    "src\dev\custom\witcher3nativesdlauncher\PkgSetup.java" `
    "src\dev\custom\witcher3nativesdlauncher\StoragePathResolver.java" `
    "test\PkgSetupTest.java"
if ($LASTEXITCODE -ne 0) { throw "Test compilation failed" }

& $Java -cp "$BuildDir\test-classes" PkgSetupTest
if ($LASTEXITCODE -ne 0) { throw "PkgSetupTest failed" }

Write-Host "=== [2/6] Compiling and linking resources (aapt2) ==="
$ResZip = Join-Path $BuildDir "res.zip"
& $Aapt2 compile --dir "$Root\res" -o $ResZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

$UnalignedApk = Join-Path $BuildDir "unaligned.apk"
& $Aapt2 link `
    -I $AndroidJar `
    --manifest "$Root\AndroidManifest.xml" `
    --min-sdk-version 30 `
    --target-sdk-version 34 `
    --java "$BuildDir\gen" `
    -o $UnalignedApk `
    $ResZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "=== [3/6] Compiling Android Java sources ==="
$JavaFiles = Get-ChildItem -Path "$Root\src", "$BuildDir\gen" -Recurse -Filter "*.java" | ForEach-Object { $_.FullName }
& $Javac --release 11 -encoding UTF-8 -cp $AndroidJar -d "$BuildDir\classes" $JavaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "=== [4/6] Dexing classes (d8) ==="
$ClassFiles = Get-ChildItem -Path "$BuildDir\classes" -Recurse -Filter "*.class" | ForEach-Object { $_.FullName }
& $D8 --min-api 30 --lib $AndroidJar --output "$BuildDir\dex" $ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "=== [5/6] Packaging and zipaligning APK ==="
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$Zip = [System.IO.Compression.ZipFile]::Open($UnalignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($Zip, "$BuildDir\dex\classes.dex", "classes.dex", [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$Zip.Dispose()

$AlignedApk = Join-Path $BuildDir "aligned.apk"
& $ZipAlign -f -p 4 $UnalignedApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "=== [6/6] Signing and verifying APK ==="
$Keystore = Join-Path $Root "debug.keystore"
if (-not (Test-Path $Keystore)) {
    & $Keytool -genkeypair -v -keystore $Keystore -storepass android -alias androiddebugkey -keypass android `
        -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=Witcher3SDLauncher,O=Custom,C=US"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
}

$FinalApk = Join-Path $DistDir "Witcher3NativeSDLauncher.apk"
& $ApkSigner sign --ks $Keystore --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey `
    --out $FinalApk $AlignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

& $ApkSigner verify --verbose $FinalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

$Item = Get-Item $FinalApk
Write-Host "SUCCESS: $($Item.FullName) ($($Item.Length) bytes)"
