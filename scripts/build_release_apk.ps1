[CmdletBinding()]
param(
    [switch]$InitKeystore,
    [string]$KeystorePath = "notebringer-release.jks",
    [string]$KeyAlias = "notebringer"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$RepoRoot = Split-Path -Parent $PSScriptRoot
Push-Location $RepoRoot
try {
    Write-Host "=== Notebringer Release APK Builder ===" -ForegroundColor Cyan

    # 1. Inspect configured or PATH JDK (AGP 8.9.1 / Gradle 8.11.1 requires JDK 17 or 21)
    $configuredJavaHome = $null
    $gradlePropsPath = Join-Path $RepoRoot "gradle.properties"
    if (Test-Path $gradlePropsPath) {
        $javaHomeLine = Get-Content $gradlePropsPath | Where-Object { $_ -match "^\s*org\.gradle\.java\.home\s*=" } | Select-Object -First 1
        if ($javaHomeLine) {
            $rawPath = ($javaHomeLine -split "=", 2)[1].Trim()
            $configuredJavaHome = $rawPath -replace "\\\\", "\"
        }
    }

    $javaExe = if ($configuredJavaHome -and (Test-Path (Join-Path $configuredJavaHome "bin\java.exe"))) {
        Join-Path $configuredJavaHome "bin\java.exe"
    } elseif (Get-Command "java" -ErrorAction SilentlyContinue) {
        "java"
    } else {
        throw "Java runtime not found. Install JDK 21 (or set org.gradle.java.home in gradle.properties)."
    }

    $javaVersionOutput = (& $javaExe -version 2>&1) | Out-String
    $majorMatch = [regex]::Match($javaVersionOutput, 'version "(\d+)')
    if (-not $majorMatch.Success) {
        throw "Unable to determine JDK version from output:`n$javaVersionOutput"
    }
    $javaMajor = [int]$majorMatch.Groups[1].Value
    if ($javaMajor -ne 17 -and $javaMajor -ne 21) {
        throw "Detected JDK $javaMajor ($javaExe). Gradle 8.11.1 / AGP 8.9.1 requires JDK 17 or JDK 21. Install JDK 21 or point org.gradle.java.home in gradle.properties to Android Studio's JBR."
    }
    Write-Host "JDK check OK (JDK $javaMajor via $javaExe)" -ForegroundColor Green

    # 2. Check ANDROID_HOME or local.properties sdk.dir
    $localPropsPath = Join-Path $RepoRoot "local.properties"
    $sdkDir = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } elseif ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT } else { $null }
    if (-not $sdkDir -and (Test-Path $localPropsPath)) {
        $sdkLine = Get-Content $localPropsPath | Where-Object { $_ -match "^\s*sdk\.dir\s*=" } | Select-Object -First 1
        if ($sdkLine) {
            $sdkDir = (($sdkLine -split "=", 2)[1].Trim()) -replace "\\\\", "\"
        }
    }
    if (-not $sdkDir -or -not (Test-Path $sdkDir)) {
        throw "Android SDK not found. Set ANDROID_HOME or create local.properties with sdk.dir=C:\\path\\to\\Android\\Sdk."
    }
    if (-not (Test-Path $localPropsPath)) {
        $escapedSdk = $sdkDir.Replace("\", "\\")
        Set-Content -Path $localPropsPath -Value "sdk.dir=$escapedSdk" -Encoding ASCII
        Write-Host "Created local.properties pointing to $sdkDir" -ForegroundColor Yellow
    }
    Write-Host "Android SDK OK ($sdkDir)" -ForegroundColor Green

    # 3. Optional one-time release keystore provisioning
    $keystoreFullPath = if ([System.IO.Path]::IsPathRooted($KeystorePath)) { $KeystorePath } else { Join-Path $RepoRoot $KeystorePath }
    $keystorePropsFile = Join-Path $RepoRoot "keystore.properties"
    if ($InitKeystore) {
        $keytoolExe = if ($configuredJavaHome -and (Test-Path (Join-Path $configuredJavaHome "bin\keytool.exe"))) {
            Join-Path $configuredJavaHome "bin\keytool.exe"
        } elseif (Get-Command "keytool" -ErrorAction SilentlyContinue) {
            "keytool"
        } else {
            throw "keytool not found on PATH or inside org.gradle.java.home."
        }

        if (Test-Path $keystoreFullPath) {
            throw "Keystore already exists at $keystoreFullPath. Remove or pass a different -KeystorePath to avoid overwriting."
        }

        $securePass = Read-Host "Enter keystore & key password (minimum 6 characters)" -AsSecureString
        $bstr = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($securePass)
        try {
            $plainPass = [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
        } finally {
            [System.Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
        }
        if ([string]::IsNullOrWhiteSpace($plainPass) -or $plainPass.Length -lt 6) {
            throw "Password must be at least 6 characters."
        }

        & $keytoolExe -genkeypair -v `
            -keystore $keystoreFullPath `
            -keyalg RSA -keysize 2048 -validity 10000 `
            -alias $KeyAlias `
            -storepass $plainPass -keypass $plainPass `
            -dname "CN=Notebringer User, O=Notebringer, C=US"
        if ($LASTEXITCODE -ne 0) {
            throw "keytool failed with exit code $LASTEXITCODE"
        }

        $relStore = if ($KeystorePath -match ":") { $keystoreFullPath.Replace("\", "/") } else { $KeystorePath.Replace("\", "/") }
        @(
            "storeFile=$relStore"
            "storePassword=$plainPass"
            "keyAlias=$KeyAlias"
            "keyPassword=$plainPass"
        ) | Set-Content -Path $keystorePropsFile -Encoding ASCII
        Write-Host "Generated $keystoreFullPath and keystore.properties" -ForegroundColor Green
    }

    # 4. Ensure Gradle wrapper exists
    $gradlewBat = Join-Path $RepoRoot "gradlew.bat"
    if (-not (Test-Path $gradlewBat)) {
        if (Get-Command "gradle" -ErrorAction SilentlyContinue) {
            Write-Host "Bootstrapping Gradle 8.11.1 wrapper..." -ForegroundColor Yellow
            & gradle wrapper --gradle-version 8.11.1
            if ($LASTEXITCODE -ne 0) {
                throw "Failed to generate Gradle wrapper."
            }
        } else {
            throw "gradlew.bat is missing and no global 'gradle' binary was found. Open c:\Notebringer once in Android Studio to generate gradlew.bat, or install Gradle 8.11.1."
        }
    }

    # 5. Run unit tests + assemble release APKs
    Write-Host "Running unit tests and assembling release APKs..." -ForegroundColor Cyan
    & $gradlewBat :app:testDebugUnitTest :app:assembleRelease
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build failed with exit code $LASTEXITCODE"
    }

    $apkDir = Join-Path $RepoRoot "app\build\outputs\apk\release"
    if (Test-Path $apkDir) {
        Write-Host "`nGenerated Release APKs:" -ForegroundColor Green
        Get-ChildItem -Path $apkDir -Filter "*.apk" | Sort-Object Name | ForEach-Object {
            $sizeMb = [math]::Round($_.Length / 1MB, 2)
            Write-Host (" - {0} ({1:N2} MB)" -f $_.FullName, $sizeMb)
        }
    } else {
        Write-Warning "Build succeeded, but APK directory $apkDir was not found."
    }
} finally {
    Pop-Location
}
