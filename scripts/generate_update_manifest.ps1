<#
.SYNOPSIS
    Generates quartztube.json for the QuartzTube in-app updater (AppVersionChecker).
.DESCRIPTION
    Reads versionCode and versionName from smarttubetv/build.gradle (or uses overrides), emits the exact
    JSON schema parsed by SharedModules/appupdatechecker2 (including per-ABI downloadUrlList_* arrays so
    32-bit/64-bit TVs automatically download their smaller split APK), and writes quartztube.json
    ready to upload alongside the release APKs to the GitHub Release tagged "latest".
.EXAMPLE
    .\scripts\generate_update_manifest.ps1 -Changelog @("QuartzEngine: 30 Hz dual-frame burst, Kalman VSync, 78 MB playback PSS")
#>
param(
    [string]$Repo = "golecmateo/QuartzTube",
    [string]$ReleaseTag = "latest",
    [string]$VersionName = "",
    [int]$VersionCode = 0,
    [string[]]$Changelog = @("QuartzTube update"),
    [string]$OutFile = "quartztube.json"
)

$ErrorActionPreference = "Stop"
$gradleFile = Join-Path $PSScriptRoot "..\smarttubetv\build.gradle"
$gradleText = Get-Content -Raw -Path $gradleFile

if ([string]::IsNullOrWhiteSpace($VersionName)) {
    if ($gradleText -match 'versionName\s+"([^"]+)"') { $VersionName = $Matches[1] }
    else { throw "Could not extract versionName from $gradleFile" }
}
if ($VersionCode -le 0) {
    if ($gradleText -match 'versionCode\s+(\d+)') { $VersionCode = [int]$Matches[1] }
    else { throw "Could not extract versionCode from $gradleFile" }
}

$base = "https://github.com/$Repo/releases/download/$ReleaseTag"
$universalUrl = "$base/QuartzTube_${VersionName}_universal.apk"

$manifest = [ordered]@{
    package = [ordered]@{
        downloadUrl                   = $universalUrl
        downloadUrlList               = @($universalUrl)
        "downloadUrlList_armeabi-v7a" = @("$base/QuartzTube_${VersionName}_armeabi-v7a.apk")
        "downloadUrlList_arm64-v8a"   = @("$base/QuartzTube_${VersionName}_arm64-v8a.apk")
        "downloadUrlList_x86"         = @("$base/QuartzTube_${VersionName}_x86.apk")
    }
    $VersionName = [ordered]@{
        versionCode = $VersionCode
        changelog   = $Changelog
    }
}

$json = $manifest | ConvertTo-Json -Depth 5
[System.IO.File]::WriteAllText((Join-Path (Get-Location) $OutFile), $json + "`n", [System.Text.UTF8Encoding]::new($false))
Write-Host "Wrote $OutFile (versionName=$VersionName, versionCode=$VersionCode, tag=$ReleaseTag)"
