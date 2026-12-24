param(
    [string]$VersionName = "2.0.0",
    [int]$VersionCode = 200,
    [int]$MinRequiredVersionCode = 200,
    [bool]$ForceUpdateWhenOnline = $false,
    [string]$Changelog = "• Giao diện chia tab theo mục kiểu v2rayNG (hỗ trợ tạo mục riêng & Subscription)`n• Lõi Xray-core v26.x tích hợp Spoof SNI (decoy222) + Happy Eyeballs + chuyển server nóng ổn định`n• Tích hợp tự động kiểm tra, tải và xác thực SHA-256 bản cập nhật ngay trong app"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$androidDir = Join-Path $root "android"
$releaseDir = Join-Path $root "release"
New-Item -ItemType Directory -Force $releaseDir | Out-Null

# Locate JDK 17 & Gradle if present
$jdkCandidate = "C:\Users\D A N G\AppData\Local\Programs\jdk-17"
if (Test-Path "$jdkCandidate\bin\javac.exe") {
    $env:JAVA_HOME = $jdkCandidate
    $env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
}
$gradleBat = "C:\Users\D A N G\AppData\Local\Programs\gradle-8.11.1\bin\gradle.bat"
if (-not (Test-Path $gradleBat)) { $gradleBat = "gradle" }

Push-Location $androidDir
try {
    & $gradleBat assembleRelease --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Gradle build failed with code $LASTEXITCODE" }
} finally {
    Pop-Location
}

$builtApk = Join-Path $androidDir "app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $builtApk)) { throw "Missing built APK at $builtApk" }

$apkName = "DangVPN-v$VersionName-arm64.apk"
$apkPath = Join-Path $releaseDir $apkName
Copy-Item $builtApk $apkPath -Force

$apkHash = (Get-FileHash $apkPath -Algorithm SHA256).Hash.ToLowerInvariant()
$apkSize = (Get-Item $apkPath).Length
$downloadUrl = "https://github.com/trandang2507/DangVPN/releases/download/v$VersionName/$apkName"

$manifest = [ordered]@{
    latestVersionCode      = $VersionCode
    latestVersionName      = $VersionName
    minRequiredVersionCode = $MinRequiredVersionCode
    forceUpdateWhenOnline  = $ForceUpdateWhenOnline
    changelog              = $Changelog
    apkUrl                 = $downloadUrl
    sha256                 = $apkHash
    sizeBytes              = $apkSize
    fallbackUrl            = "https://github.com/trandang2507/DangVPN/releases/tag/v$VersionName"
}

$rootJson = Join-Path $root "version.json"
$jsonText = $manifest | ConvertTo-Json -Depth 4
[System.IO.File]::WriteAllText($rootJson, $jsonText, (New-Object System.Text.UTF8Encoding($false)))

Write-Output "Built:   $apkPath"
Write-Output "SHA-256: $apkHash"
Write-Output "Size:    $apkSize bytes"
Write-Output "Updated: $rootJson"
