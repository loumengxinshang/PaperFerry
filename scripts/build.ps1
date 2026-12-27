[CmdletBinding()]
param([switch]$Check,[switch]$Offline,[switch]$VerifyUpgrade,[string]$GradlePath,[string]$TestHome)
$ErrorActionPreference='Stop'
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    if (!$GradlePath) { $GradlePath=(Resolve-Path .\gradlew.bat).Path }
    $tasks=@('--console=plain',':app:assembleRelease','--rerun-tasks','--no-build-cache')
    if ($VerifyUpgrade) {
        if (!$env:ANDROID_USER_HOME -or !(Test-Path -LiteralPath (Join-Path $env:ANDROID_USER_HOME 'debug.keystore'))) {throw 'Maintainer identity missing'}
        $tasks+='-PuseLocalIdentity=true'
    }
    if ($Offline) { $tasks+='--offline' }
    if ($Check) { $tasks+=@(':app:lintRelease',':app:smokeJvm') }
    if ($TestHome) { $tasks+="-PlabTestHome=$TestHome" }
    & $GradlePath @tasks
    if ($LASTEXITCODE) {throw "Gradle failed ($LASTEXITCODE)"}
    if (!$VerifyUpgrade) { Write-Output 'Unsigned community build in app/build/outputs/apk/release/';return }
    $apk=Get-Item .\app\build\outputs\apk\release\app-release.apk
    & "$PSScriptRoot/verify_release.ps1" -Apk $apk.FullName -SkipSidecar
    New-Item -ItemType Directory -Path dist -Force | Out-Null
    $version = & "$PSScriptRoot/release_version.ps1"
    $dest=Join-Path (Resolve-Path dist) "PaperFerry-v$($version.Name).apk"
    if ((Test-Path -LiteralPath $dest) -or (Test-Path -LiteralPath "$dest.sha256")) {
        throw 'Release output already exists. Use a clean checkout to avoid replacing an archived build.'
    }
    Copy-Item -LiteralPath $apk.FullName -Destination $dest
    $hash=(Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $(Split-Path $dest -Leaf)" | Set-Content -Encoding ascii -LiteralPath "$dest.sha256"
    Write-Output $hash
} finally {Pop-Location}
