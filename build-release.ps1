param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$BuildTools,
    [string]$AndroidJar,
    [string]$SigningDirectory = (Join-Path $PSScriptRoot 'signing'),
    [string]$Destination = (Join-Path $PSScriptRoot 'release'),
    [switch]$ArmOnly
)
$ErrorActionPreference = 'Stop'

if (-not $BuildTools -and $env:ANDROID_HOME) {
    $BuildTools = Join-Path $env:ANDROID_HOME 'build-tools/35.0.0'
}
if (-not $AndroidJar -and $env:ANDROID_HOME) {
    $AndroidJar = Join-Path $env:ANDROID_HOME 'platforms/android-35/android.jar'
}
if (-not $JavaHome -or -not $BuildTools -or -not $AndroidJar) {
    throw 'Set JAVA_HOME and ANDROID_HOME or pass -JavaHome, -BuildTools and -AndroidJar.'
}
$java = Join-Path $JavaHome 'bin/java.exe'
$javac = Join-Path $JavaHome 'bin/javac.exe'
$jar = Join-Path $JavaHome 'bin/jar.exe'
$keytool = Join-Path $JavaHome 'bin/keytool.exe'
$aapt2 = Join-Path $BuildTools 'aapt2.exe'
$aapt = Join-Path $BuildTools 'aapt.exe'
$align = Join-Path $BuildTools 'zipalign.exe'
$signer = Join-Path $BuildTools 'lib/apksigner.jar'
$dexer = Join-Path $BuildTools 'lib/d8.jar'

function Invoke-Checked([string]$Command, [string[]]$Arguments) {
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$Command exited with code $LASTEXITCODE" }
}

$source = Join-Path $PSScriptRoot 'app/src/main'
$manifest = [xml](Get-Content -LiteralPath "$source/AndroidManifest.xml" -Raw -Encoding UTF8)
$version = $manifest.DocumentElement.GetAttribute('versionName', 'http://schemas.android.com/apk/res/android')
$code = $manifest.DocumentElement.GetAttribute('versionCode', 'http://schemas.android.com/apk/res/android')
if ($version -ne '1.1' -or $code -ne '2') { throw 'This release stream uses versionName 1.1 and versionCode 2.' }
$buildRoot = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot 'build'))
$stageId = [Guid]::NewGuid().ToString('N')
$stage = Join-Path $buildRoot $stageId
try {
$classes = Join-Path $stage 'classes'
$generated = Join-Path $stage 'generated'
$dex = Join-Path $stage 'dex'
New-Item -Type Directory -Path $classes,$generated,$dex,$Destination -Force | Out-Null
# Never silently mint a new signing identity for an upgrade.
$store = Join-Path $SigningDirectory 'localplayer-release.p12'
$secretFile = Join-Path $SigningDirectory 'password.txt'
if (-not (Test-Path -LiteralPath $store -PathType Leaf) -or -not (Test-Path -LiteralPath $secretFile -PathType Leaf)) {
    throw 'Original localplayer-release.p12 and password.txt required. Use build-unsigned.py for an unsigned build.'
}
$expectedCertificate = '2df554b1963f3dfb5002b113cecfad8dd02677467567a2a5116614a873d2099b'
$der = Join-Path $stage 'original.der'
Invoke-Checked $keytool @('-exportcert','-storetype','PKCS12','-keystore',$store,
    '-storepass:file',$secretFile,'-alias','localplayer','-file',$der)
if ((Get-FileHash -LiteralPath $der -Algorithm SHA256).Hash -ne $expectedCertificate) {
    throw 'Wrong certificate for this app. No APK signed.'
}

$flat = Join-Path $stage 'resources.zip'
$base = Join-Path $stage 'base.apk'
$aligned = Join-Path $stage 'aligned.apk'
$signed = Join-Path $stage 'signed.apk'
$classJar = Join-Path $stage 'classes.jar'

$nativeFiles = @()
$softwareRoot = Join-Path $PSScriptRoot 'app/software-libs'
$softwareAbis = @('arm64-v8a','armeabi-v7a')
if (-not $ArmOnly) { $softwareAbis += @('x86_64','x86') }
foreach ($abi in $softwareAbis) {
    $inputs = @(Get-ChildItem -LiteralPath (Join-Path $softwareRoot $abi) -Filter '*.so' -File)
    foreach ($required in @('libreplaysoftvideo.so','libreplayffmpeg.so','libreplayremux.so')) {
        if ($inputs.Name -notcontains $required) {
            throw "Missing $required for ${abi}. See app/software-decoder/README.md for build instructions."
        }
    }
    $libraryDir = Join-Path $dex "lib/$abi"
    [IO.Directory]::CreateDirectory($libraryDir) | Out-Null
    foreach ($library in $inputs) {
        $name = "lib/$abi/" + $library.Name
        if ($nativeFiles -contains $name -or !$library.Length) { throw "Invalid or duplicate library $name" }
        Copy-Item -LiteralPath $library.FullName -Destination $libraryDir
        $nativeFiles += $name
    }
}

$assetRoot = (Get-Item -LiteralPath "$source/assets").FullName
$flatAssets = Join-Path $stage 'flat-assets'
[IO.Directory]::CreateDirectory($flatAssets) | Out-Null
Get-ChildItem -LiteralPath $assetRoot -File | Copy-Item -Destination $flatAssets
# Some Windows aapt2 versions put backslashes into nested ZIP entry names.
# Pass nested assets as explicit ZIP paths, just as we do for native libraries.
$nestedAssets = @(Get-ChildItem -LiteralPath $assetRoot -Recurse -File |
    Where-Object { $_.DirectoryName -ne $assetRoot } |
    ForEach-Object { 'assets/' + $_.FullName.Substring($assetRoot.Length+1).Replace([IO.Path]::DirectorySeparatorChar,[char]'/') })
Invoke-Checked $aapt2 @('compile','--dir',"$source/res",'-o',$flat)
Invoke-Checked $aapt2 @('link','-I',$AndroidJar,'--manifest',"$source/AndroidManifest.xml",
    '--custom-package','io.github.bilirec.localplayer','--java',$generated,'-A',$flatAssets,$flat,'-o',$base)
if ($nestedAssets.Count) {
    Push-Location $source
    try {
        Invoke-Checked $aapt (@('add',$base) + $nestedAssets)
    }
    finally { Pop-Location }
}
$sources = @(Get-ChildItem -Path "$source/java",$generated -Filter '*.java' -Recurse | ForEach-Object FullName)
Invoke-Checked $javac (@('--release','8','-encoding','UTF-8',
    '-classpath',$AndroidJar,'-d',$classes) + $sources)
Invoke-Checked $jar @('cf',$classJar,'-C',$classes,'.')
Invoke-Checked $java (@('-cp',$dexer,'com.android.tools.r8.D8','--release','--min-api','24',
    '--lib',$AndroidJar,'--output',$dex,$classJar))
Push-Location $dex
try { Invoke-Checked $aapt (@('add',$base,'classes.dex') + $nativeFiles) }
finally { Pop-Location }
Invoke-Checked $align @('-f','4',$base,$aligned)
Remove-Item -LiteralPath $base

Invoke-Checked $java @('-jar',$signer,'sign','--ks',$store,'--ks-key-alias','localplayer',
    '--ks-pass',"file:$secretFile",'--v4-signing-enabled','false','--out',$signed,$aligned)
Remove-Item -LiteralPath $aligned
Invoke-Checked $align @('-c','4',$signed)
Invoke-Checked $java @('-jar',$signer,'verify','--verbose','--print-certs',$signed)
$flavor = if ($ArmOnly) { '-ARM' } else { '' }
$targetFile = Join-Path $Destination "Bilirec-player-$version$flavor.apk"
if (Test-Path -LiteralPath $targetFile) {
    Copy-Item -LiteralPath $signed -Destination $targetFile -Force
} else {
    Move-Item -LiteralPath $signed -Destination $targetFile
}
Get-FileHash -LiteralPath $targetFile -Algorithm SHA256
} finally {
    if (Test-Path -LiteralPath $stage) {
        $created = Get-Item -Force -LiteralPath $stage
        if (!$created.PSIsContainer -or $created.FullName -ne $stage -or $created.Parent.FullName -ne $buildRoot -or
            $created.Name -ne $stageId -or ($created.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
            throw "Unexpected build scratch directory: $stage"
        }
        Remove-Item -LiteralPath $created.FullName -Recurse -Force
    }
}
