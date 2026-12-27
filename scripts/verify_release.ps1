[CmdletBinding()]
param(
    [string]$Apk,
    [string]$BuildTools,
    [switch]$SkipSidecar
)
$ErrorActionPreference='Stop'
$version = & "$PSScriptRoot/release_version.ps1"
if (!$Apk) { $Apk = "dist/PaperFerry-v$($version.Name).apk" }
if (!$BuildTools) {
    $sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
    if (!$sdk) { throw 'Pass -BuildTools or set ANDROID_HOME.' }
    $BuildTools=Join-Path $sdk 'build-tools/34.0.0'
}
$target=(Get-Item -LiteralPath $Apk).FullName
$BuildTools=(Resolve-Path -LiteralPath $BuildTools).Path
$aapt=Join-Path $BuildTools 'aapt.exe'
$signer=Join-Path $BuildTools 'apksigner.bat'
$align=Join-Path $BuildTools 'zipalign.exe'
$leaf=Split-Path $target -Leaf
# Older Windows aapt/zipalign builds cannot decode a non-ASCII path in argv.
# Keep the actual APK in place and pass the short file name from its parent.
Push-Location -LiteralPath (Split-Path $target -Parent)
try {
$manifest=& $aapt dump badging $leaf
if ($LASTEXITCODE) { throw 'aapt failed.' }
if ($manifest -match 'application-debuggable') { throw 'Public package is debuggable.' }
foreach ($required in @(
    "package: name='lab.ns2.browser' versionCode='$($version.Code)' versionName='$($version.Name)'",
    "sdkVersion:'26'",
    "targetSdkVersion:'35'",
    "application-label:'PaperFerry'",
    "launchable-activity: name='lab.ns2.MainActivity'"
)) {
    $line=$manifest | Where-Object { $_.StartsWith($required) }
    if (!$line) { throw "Missing $required" }
    Write-Output $line
}
$declared=& $aapt dump permissions $leaf
if ($LASTEXITCODE) { throw 'Unable to inspect APK permissions.' }
$actual=@($declared | ForEach-Object {
    if ($_ -match "^uses-permission[^:]*: name='([^']+)'") { $Matches[1] }
})
$wanted=@('INTERNET','ACCESS_NETWORK_STATE','WAKE_LOCK','FOREGROUND_SERVICE',
    'FOREGROUND_SERVICE_SPECIAL_USE','POST_NOTIFICATIONS') | ForEach-Object { "android.permission.$_" }
if ($actual.Count -ne $wanted.Count -or (Compare-Object -ReferenceObject $wanted -DifferenceObject $actual -CaseSensitive)) {
    throw 'APK permissions do not match the reviewed manifest.'
}
Write-Output "PASS APK permissions $($actual -join ', ')"
$cert=& $signer verify --verbose --print-certs $leaf
if ($LASTEXITCODE) { throw 'Signature verification failed.' }
$cert | Where-Object { $_ -match 'Verified using|Number of signers|certificate SHA-256' } | Write-Output
$expected='31304bd2ca1d8220c02157b2ec09d6219eeba5eedc7aaeb83a03ffad4f648a89'
if (!($cert -contains 'Verified using v2 scheme (APK Signature Scheme v2): true')) {
    throw 'The expected v2 signature was not verified.'
}
if (!($cert -contains "Signer #1 certificate SHA-256 digest: $expected") -or !($cert -contains 'Number of signers: 1')) {
    throw 'The signer is different from the established release identity.'
}
& $align -c -p 4 $leaf
if ($LASTEXITCODE) { throw 'APK alignment failed.' }
Write-Output 'PASS signature and alignment'
} finally { Pop-Location }
$digest=(Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant()
if (!$SkipSidecar) {
    $record=(Get-Content -LiteralPath "$target.sha256" -Raw -Encoding ascii).Trim()
    if ($record -cne "$digest  $(Split-Path $target -Leaf)") { throw 'Sidecar mismatch.' }
    Write-Output 'PASS APK SHA-256 sidecar'
}
Write-Output "SHA-256 $digest"
