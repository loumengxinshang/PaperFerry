# Prepare the two manually uploaded files in a new, version-specific directory.
# Source downloads are provided by GitHub from the release tag.
[CmdletBinding()]
param([string]$BuildTools, [string]$Tag)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$version = (& "$PSScriptRoot/release_version.ps1").Name
if (!$Tag) { $Tag = "v$version" }
if ($Tag -cnotmatch ('^v' + [regex]::Escape($version) + '(-rc\.[1-9][0-9]*)?\z')) { throw 'Tag does not match versionName.' }
$dist = Join-Path $root 'dist'
$name = "PaperFerry-v$version.apk"
$apk = Join-Path $dist $name
$target = Join-Path $dist "github-$Tag"
if (Test-Path -LiteralPath $target) {
    throw "Review the existing output before preparing another release: $target"
}

& (Join-Path $PSScriptRoot 'verify_release.ps1') -Apk $apk -BuildTools $BuildTools
$hash = (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash.ToLowerInvariant()
$record = (Get-Content -LiteralPath "$apk.sha256" -Raw -Encoding ascii).Trim()
if ($record -cne "$hash  $name") { throw 'APK changed during verification.' }
$null = New-Item -ItemType Directory -Path $target
$publicName = "PaperFerry-$Tag.apk"
$dest = Join-Path $target $publicName
Copy-Item -LiteralPath $apk -Destination $dest
if ((Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash -ne $hash) {
    throw 'APK copy mismatch. Do not upload this folder.'
}
Set-Content -LiteralPath (Join-Path $target 'SHA256SUMS.txt') -Value "$hash  $publicName" -Encoding ascii
Write-Output "Release files for $Tag are ready in $target"
