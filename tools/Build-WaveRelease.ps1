[CmdletBinding()]
param(
    [switch]$InitializeSigningKey,
    [switch]$Offline,
    [string]$SdkDir,
    [string]$OutputDirectory
)

$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
if (!$SdkDir) { $SdkDir = $env:ANDROID_HOME }
if (!$SdkDir) { $SdkDir = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (!$OutputDirectory) { $OutputDirectory = Join-Path (Split-Path -Parent $project) 'Wave-Mobile' }

$buildTools = Get-ChildItem -LiteralPath (Join-Path $SdkDir 'build-tools') -Directory |
    Where-Object { $_.Name -match '^\d+\.\d+\.\d+$' } |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
if (!$buildTools) { throw 'Android SDK Build Tools were not found. Pass -SdkDir if needed.' }
$apksigner = Join-Path $buildTools.FullName 'apksigner.bat'
$zipalign = Join-Path $buildTools.FullName 'zipalign.exe'
$aapt = Join-Path $buildTools.FullName 'aapt.exe'

$signingDirectory = Join-Path $env:USERPROFILE '.android\wave-release'
$keyFile = Join-Path $signingDirectory 'wave-release.p12'
$passwordFile = Join-Path $signingDirectory 'store-password.dpapi'
$package = 'app.waveplayer.offline'
$keyAlias = 'wave-release'
if (!(Test-Path -LiteralPath $signingDirectory) -and !$InitializeSigningKey) {
    throw 'Wave signing key not found. Restore it or explicitly initialize the key for the first release.'
}

$gradleArgs = @(':app:assembleRelease', '--console=plain')
if ($Offline) { $gradleArgs += '--offline' }
Push-Location -LiteralPath $project
try {
    & '.\gradlew.bat' @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw 'Release build failed.' }
} finally {
    Pop-Location
}

$buildOutput = Join-Path $project 'app\build\outputs\apk\release'
$metadata = Get-Content -Raw -LiteralPath (Join-Path $buildOutput 'output-metadata.json') | ConvertFrom-Json
if ($metadata.applicationId -ne $package -or @($metadata.elements).Count -ne 1) {
    throw 'The release package or output count is unexpected.'
}
$unsigned = Join-Path $buildOutput $metadata.elements[0].outputFile
$version = $metadata.elements[0].versionName
$filename = "Wave-$version-Android-ARM64.apk"
$destination = Join-Path $OutputDirectory $filename
if (Test-Path -LiteralPath $destination) { throw "Release APK already exists: $destination" }

if (!(Test-Path -LiteralPath $signingDirectory)) {
    $keyParent = Split-Path -Parent $signingDirectory
    $newDirectory = Join-Path $keyParent ("wave-release-new-" + [Guid]::NewGuid().ToString('N'))
    New-Item -Path $newDirectory -ItemType Directory -Force | Out-Null
    try {
        $random = [byte[]]::new(32)
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($random) } finally { $rng.Dispose() }
        $env:WAVE_APK_SIGNING_PASSWORD = [Convert]::ToBase64String($random)
        $password = ConvertTo-SecureString $env:WAVE_APK_SIGNING_PASSWORD -AsPlainText -Force
        $password | ConvertFrom-SecureString | Set-Content -LiteralPath (Join-Path $newDirectory 'store-password.dpapi') -Encoding ASCII

        $keyArgs = @(
            '-genkeypair', '-keystore', (Join-Path $newDirectory 'wave-release.p12'), '-storetype', 'PKCS12',
            '-storepass:env', 'WAVE_APK_SIGNING_PASSWORD', '-alias', $keyAlias, '-keyalg', 'RSA', '-keysize', '3072',
            '-validity', '10000', '-dname', 'CN=Wave Android Release'
        )
        & keytool @keyArgs
        if ($LASTEXITCODE -ne 0) { throw 'Wave signing key generation failed.' }

        if (Test-Path -LiteralPath $signingDirectory) { throw 'A signing key was initialized by another process.' }
        [IO.Directory]::Move($newDirectory, $signingDirectory)
    } finally {
        Remove-Item Env:\WAVE_APK_SIGNING_PASSWORD -ErrorAction SilentlyContinue
        if (Test-Path -LiteralPath $newDirectory) {
            Remove-Item -LiteralPath (Join-Path $newDirectory 'wave-release.p12'), (Join-Path $newDirectory 'store-password.dpapi') -ErrorAction SilentlyContinue
            [IO.Directory]::Delete($newDirectory)
        }
    }
}

if (!(Test-Path -LiteralPath $keyFile -PathType Leaf) -or !(Test-Path -LiteralPath $passwordFile -PathType Leaf)) {
    throw 'The Wave signing key folder is incomplete. Restore the original signing files.'
}

New-Item -Path $OutputDirectory -ItemType Directory -Force | Out-Null
$stageId = [Guid]::NewGuid().ToString('N')
$aligned = Join-Path $OutputDirectory ".$stageId-aligned.apk"
$signed = Join-Path $OutputDirectory ".$stageId-signed.apk"
try {
    & $zipalign -P 16 -f 4 $unsigned $aligned
    if ($LASTEXITCODE -ne 0) { throw 'APK alignment failed.' }

    $password = (Get-Content -Raw -LiteralPath $passwordFile).Trim() | ConvertTo-SecureString
    $env:WAVE_APK_SIGNING_PASSWORD = [System.Net.NetworkCredential]::new('', $password).Password
    try {
        $signArgs = @('sign', '--ks', $keyFile, '--ks-key-alias', $keyAlias, '--ks-pass', 'env:WAVE_APK_SIGNING_PASSWORD',
            '--v4-signing-enabled', 'false', '--out', $signed, $aligned)
        & $apksigner @signArgs
        if ($LASTEXITCODE -ne 0) { throw 'APK signing failed.' }
    } finally {
        Remove-Item Env:\WAVE_APK_SIGNING_PASSWORD -ErrorAction SilentlyContinue
    }

    & $apksigner verify --print-certs $signed
    if ($LASTEXITCODE -ne 0) { throw 'APK signature verification failed.' }
    & $zipalign -c -P 16 4 $signed
    if ($LASTEXITCODE -ne 0) { throw 'Signed APK alignment verification failed.' }
    $badging = & $aapt dump badging $signed
    if ($LASTEXITCODE -ne 0 -or @($badging -match "^package: name='$package'").Count -ne 1 -or
        @($badging -match '^application-debuggable').Count -ne 0) {
        throw 'The signed APK has an unexpected app ID or debugging flag.'
    }

    [IO.File]::Move($signed, $destination)
    Get-FileHash -LiteralPath $destination -Algorithm SHA256
} finally {
    Remove-Item -LiteralPath $aligned,$signed -ErrorAction SilentlyContinue
}
