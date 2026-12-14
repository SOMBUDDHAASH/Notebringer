<#
.SYNOPSIS
Downloads and extracts a pinned KaTeX 0.16.x distribution into app/src/main/assets/katex/.
#>
param(
    [string]$Version = "0.16.47"
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$destDir = Join-Path $repoRoot "app\src\main\assets\katex"
$fontsDest = Join-Path $destDir "fonts"
New-Item -ItemType Directory -Path $fontsDest -Force | Out-Null

$tarballUrl = "https://registry.npmjs.org/katex/-/katex-$Version.tgz"
$tmpDir = Join-Path $env:TEMP ("katex_fetch_" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Path $tmpDir | Out-Null

try {
    $tgzPath = Join-Path $tmpDir "katex-$Version.tgz"
    Write-Host "Downloading KaTeX $Version from $tarballUrl..."
    Invoke-WebRequest -Uri $tarballUrl -OutFile $tgzPath -UseBasicParsing
    tar -xzf $tgzPath -C $tmpDir

    Copy-Item (Join-Path $tmpDir "package\dist\katex.min.js") (Join-Path $destDir "katex.min.js") -Force
    Copy-Item (Join-Path $tmpDir "package\dist\katex.min.css") (Join-Path $destDir "katex.min.css") -Force
    Copy-Item (Join-Path $tmpDir "package\dist\fonts\*.woff2") $fontsDest -Force

    Write-Host "KaTeX $Version assets updated in $destDir"
}
finally {
    if (Test-Path $tmpDir) {
        Remove-Item $tmpDir -Recurse -Force
    }
}
