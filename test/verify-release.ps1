# Run after assembleTvRelease with Android SDK build-tools installed.
$ErrorActionPreference = 'Stop'
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
$tools = Join-Path $sdk 'build-tools/36.0.0'
$root = Split-Path -Parent $PSScriptRoot
foreach ($variant in 'tv') {
    $apk = Join-Path $root "app/build/outputs/apk/$variant/release/app-$variant-release.apk"
    & "$tools/apksigner.bat" verify $apk
    if ($LASTEXITCODE -ne 0) { throw "Invalid signature for $variant" }
    $manifest = & "$tools/aapt.exe" dump xmltree $apk AndroidManifest.xml
    if ($LASTEXITCODE -ne 0) { throw "Invalid manifest for $variant" }
    $permissions = @($manifest | Select-String 'E: uses-permission')
    if ($permissions.Count -ne 1 -or !($manifest -match '"android\.permission\.INTERNET"')) {
        throw "Unexpected permissions in $variant"
    }
    foreach ($attribute in 'usesCleartextTraffic','allowBackup') {
        if (!($manifest -match ("android:" + $attribute + '\(.*\)=\(type 0x12\)0x0$'))) {
            throw "Missing restriction $attribute in $variant"
        }
    }
    if ($manifest -match 'android:debuggable.*0xffffffff' -or $manifest -match 'E: (service|provider|receiver) ') {
        throw "Unexpected component or debug flag in $variant"
    }
    Write-Output "$variant signed, INTERNET only, no cleartext or backups"
}
