# Prepare the two manually uploaded files in a new, version-specific directory.
# Source downloads are provided by GitHub from the release tag.
[CmdletBinding()]
param([string]$BuildTools)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$gradle = Get-Content -LiteralPath (Join-Path $root 'app/build.gradle') -Raw -Encoding UTF8
$versions = [regex]::Matches($gradle, '(?m)^\s*versionName\s+[''"](\d+\.\d+\.\d+)[''"]\s*$')
if ($versions.Count -ne 1) { throw 'Expected one three-part versionName in app/build.gradle.' }
$version = $versions[0].Groups[1].Value
$dist = Join-Path $root 'dist'
$name = "PaperFerry-v$version.apk"
$apk = Join-Path $dist $name
$target = Join-Path $dist "github-v$version"
if (Test-Path -LiteralPath $target) {
    throw "Review the existing output before preparing another release: $target"
}

& (Join-Path $PSScriptRoot 'verify_release.ps1') -Apk $apk -BuildTools $BuildTools
$hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
$record = (Get-Content -LiteralPath "$apk.sha256" -Raw -Encoding ascii).Trim()
if ($record -cne "$hash  $name") { throw 'APK changed during verification.' }
$null = New-Item -ItemType Directory -Path $target
$dest = Join-Path $target $name
Copy-Item -LiteralPath $apk -Destination $dest
if ((Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash -ne $hash) {
    throw 'APK copy mismatch. Do not upload this folder.'
}
Set-Content -LiteralPath (Join-Path $target 'SHA256SUMS.txt') -Value $record -Encoding ascii
Write-Output "Release files for v$version are ready in $target"
