param([string]$Archive)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$versions = Get-Content -LiteralPath (Join-Path $root 'dotplayer-kmp/gradle/libs.versions.toml') -Raw
$version = [regex]::Match($versions, '(?m)^windows-vlc = "([0-9.]+)"').Groups[1].Value
$sha = [regex]::Match($versions, '(?m)^windows-vlc-sha256 = "([0-9a-f]{64})"').Groups[1].Value
if (!$version -or !$sha) { throw 'Windows libVLC version or checksum is missing.' }
$runtime = Join-Path $root 'dotplayer-kmp/desktopApp/app-resources/windows-x64/libvlc'
if (Test-Path -LiteralPath (Join-Path $runtime 'libvlc.dll') -PathType Leaf) {
    Write-Output 'Using the existing local libVLC runtime.'
    return
}
$stage = Join-Path ([IO.Path]::GetTempPath()) ('dotplayer-vlc-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $stage | Out-Null
if (!$Archive) {
    $Archive = Join-Path $stage "vlc-$version-win64.zip"
    Invoke-WebRequest -Uri "https://download.videolan.org/pub/videolan/vlc/$version/win64/vlc-$version-win64.zip" -OutFile $Archive
}
if ((Get-FileHash -LiteralPath $Archive -Algorithm SHA256).Hash -ine $sha) {
    throw 'The VLC ZIP checksum differs from the configured VideoLAN checksum.'
}
[IO.Compression.ZipFile]::ExtractToDirectory($Archive, $stage)
$source = Join-Path $stage "vlc-$version"
New-Item -ItemType Directory -Path $runtime -Force | Out-Null
foreach ($item in 'libvlc.dll','libvlccore.dll','plugins','COPYING.txt','README.txt','THANKS.txt') {
    Copy-Item -LiteralPath (Join-Path $source $item) -Destination $runtime -Recurse
}
Write-Output "Prepared verified libVLC $version for Windows x64."
