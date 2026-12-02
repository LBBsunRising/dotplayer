param(
    [ValidateSet('Test','Distribution')][string]$Mode = 'Test',
    [string]$OutputDirectory,
    [switch]$BundleVlc,
    [switch]$Offline
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$project = Join-Path $root 'dotplayer-kmp'
$properties = Get-Content -LiteralPath (Join-Path $project 'gradle.properties') -Raw
$version = [regex]::Match($properties, '(?m)^dotplayer.version=([0-9]+\.[0-9]+\.[0-9]+)\s*$').Groups[1].Value
if (!$version) { throw 'dotplayer.version must be an x.y.z version.' }
if (!$OutputDirectory) { $OutputDirectory = Join-Path $root "dist/dotplayer-$version-$($Mode.ToLowerInvariant())" }
$out = (New-Item -ItemType Directory -Path $OutputDirectory -Force).FullName
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
if (!$sdk) { throw 'Set ANDROID_HOME to the Android SDK directory.' }
$tools = Join-Path $sdk 'build-tools/36.1.0'
if ($Mode -eq 'Distribution') {
    if (!$env:DOTPLAYER_ANDROID_KEYSTORE -or !$env:DOTPLAYER_WINDOWS_CERT_THUMBPRINT) {
        throw 'Distribution mode needs the Android release key and Windows code-signing certificate.'
    }
    if (!$env:DOTPLAYER_WINDOWS_TIMESTAMP_URL) { throw 'Set DOTPLAYER_WINDOWS_TIMESTAMP_URL for Authenticode signing.' }
}
if ($BundleVlc) { & (Join-Path $PSScriptRoot 'prepare-windows-vlc.ps1') }

function Invoke-Checked([string]$program, [string[]]$arguments) {
    & $program @arguments
    if ($LASTEXITCODE -ne 0) { throw "$([IO.Path]::GetFileName($program)) exited with $LASTEXITCODE." }
}

$gradleArgs = @(
    ':catalog:test', ':shared:jvmTest', ':desktopApp:test',
    ':androidApp:lintDebug', ':androidApp:assembleRelease', ':androidApp:bundleRelease',
    ':desktopApp:createDistributable', ':desktopApp:packageExe', '--console=plain', '--no-daemon',
    '-Pkotlin.compiler.execution.strategy=in-process',
    "-Pdotplayer.bundleVlc=$($BundleVlc.IsPresent.ToString().ToLowerInvariant())"
)
if ($Mode -eq 'Test') { $gradleArgs += '-Pdotplayer.testSigning=true' }
if ($Offline) { $gradleArgs += '--offline' }
Push-Location -LiteralPath $project
try { Invoke-Checked '.\gradlew.bat' $gradleArgs }
finally { Pop-Location }

$stage = Join-Path $out ('.stage-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stage | Out-Null
$packages = @()
foreach ($abi in 'arm64-v8a','x86_64') {
    $built = Join-Path $project "androidApp/build/outputs/apk/release/androidApp-$abi-release.apk"
    $name = "dotplayer-$version-android-$abi.apk"
    $apk = Join-Path $stage $name
    Copy-Item -LiteralPath $built -Destination $apk
    Invoke-Checked (Join-Path $tools 'zipalign.exe') @('-c','-P','16','4',$apk)
    Invoke-Checked (Join-Path $tools 'apksigner.bat') @('verify','--min-sdk-version','24',$apk)
    Invoke-Checked 'python' @((Join-Path $PSScriptRoot 'check-android-elf.py'),$apk,$abi)
    $packages += $name
}
$bundle = "dotplayer-$version-android.aab"
Copy-Item -LiteralPath (Join-Path $project 'androidApp/build/outputs/bundle/release/androidApp-release.aab') -Destination (Join-Path $stage $bundle)
$aabCheck = & (Join-Path $env:JAVA_HOME 'bin/jarsigner.exe') '-J-Duser.language=en' -verify (Join-Path $stage $bundle)
if ($LASTEXITCODE -ne 0 -or !($aabCheck -match '^jar verified\.$')) { throw 'The AAB signature could not be verified.' }
$packages += $bundle

$desktop = Join-Path $project 'desktopApp/build/compose/binaries/main'
$installer = "dotplayer-$version-windows-x64.exe"
Copy-Item -LiteralPath (Join-Path $desktop "exe/dotplayer-$version.exe") -Destination (Join-Path $stage $installer)
$portable = Join-Path $desktop 'app/dotplayer'
if ($Mode -eq 'Distribution') {
    $signTool = Get-Command signtool.exe -ErrorAction SilentlyContinue
    $exe = if ($signTool) { $signTool.Source } else {
        Get-ChildItem -LiteralPath "${env:ProgramFiles(x86)}\Windows Kits\10\bin" -Filter signtool.exe -Recurse -File |
            Where-Object FullName -like '*\x64\signtool.exe' |
            Sort-Object FullName -Descending | Select-Object -First 1 -ExpandProperty FullName
    }
    if (!$exe) { throw 'Windows SDK SignTool is required for Authenticode signing.' }
    foreach ($path in @((Join-Path $stage $installer),(Join-Path $portable 'dotplayer.exe'))) {
        Invoke-Checked $exe @('sign','/sha1',$env:DOTPLAYER_WINDOWS_CERT_THUMBPRINT,'/fd','SHA256','/tr',$env:DOTPLAYER_WINDOWS_TIMESTAMP_URL,'/td','SHA256',$path)
        Invoke-Checked $exe @('verify','/pa',$path)
    }
}
$zip = "dotplayer-$version-windows-x64.zip"
[IO.Compression.ZipFile]::CreateFromDirectory($portable, (Join-Path $stage $zip), [IO.Compression.CompressionLevel]::Optimal, $true)
$packages += $installer, $zip

$checksums = foreach ($name in ($packages | Sort-Object)) {
    $hash = (Get-FileHash -LiteralPath (Join-Path $stage $name) -Algorithm SHA256).Hash.ToLowerInvariant()
    "$hash  $name"
}
$checksums | Set-Content -LiteralPath (Join-Path $stage 'SHA256SUMS.txt') -Encoding utf8NoBOM
foreach ($name in $packages + 'SHA256SUMS.txt') {
    Move-Item -LiteralPath (Join-Path $stage $name) -Destination (Join-Path $out $name) -Force
}
Remove-Item -LiteralPath $stage
Write-Output "Verified $Mode packages at $out"
