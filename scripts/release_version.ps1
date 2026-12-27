# Shared by the Windows build, package and signature checks. Do not infer releases from Git HEAD.
$ErrorActionPreference = 'Stop'
$gradle = Get-Content -LiteralPath (Join-Path (Split-Path $PSScriptRoot -Parent) 'app/build.gradle') -Raw -Encoding UTF8
$names = [regex]::Matches($gradle, '(?m)^\s*versionName\s+[''"](\d+\.\d+\.\d+)[''"]\s*$')
$codes = [regex]::Matches($gradle, '(?m)^\s*versionCode\s+([1-9][0-9]*)\s*$')
if ($names.Count -ne 1 -or $codes.Count -ne 1) { throw 'Expected one versionName and one versionCode.' }
[pscustomobject]@{ Name = $names[0].Groups[1].Value; Code = [int]$codes[0].Groups[1].Value }
