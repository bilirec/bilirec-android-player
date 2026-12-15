param(
    [string]$JavaHome = $env:JAVA_HOME,
    [string]$BuildTools = (Join-Path "$env:ANDROID_HOME" 'build-tools/35.0.0'),
    [string]$AndroidJar = (Join-Path "$env:ANDROID_HOME" 'platforms/android-35/android.jar'),
    [string]$SigningDirectory = (Join-Path $PSScriptRoot '../signing')
)
$ErrorActionPreference = 'Stop'
function Run([string]$Tool, [string[]]$ArgList) {
    & $Tool @ArgList
    if ($LASTEXITCODE -ne 0) { throw "$Tool exited with $LASTEXITCODE" }
}
$jdk = Join-Path $JavaHome 'bin'
$out = Join-Path $PSScriptRoot 'out'
$stage = Join-Path $out ([Guid]::NewGuid().ToString('N'))
$store = Join-Path $SigningDirectory 'localplayer-release.p12'
$password = Join-Path $SigningDirectory 'password.txt'
if (!(Test-Path -LiteralPath $store) -or !(Test-Path -LiteralPath $password)) {
    throw 'First build the app with the same signing directory.'
}
New-Item -ItemType Directory -Path "$stage/classes","$stage/dex" -Force | Out-Null
try {
    Run "$jdk/javac.exe" @('--release','8','-encoding','UTF-8','-cp',$AndroidJar,'-d',"$stage/classes","$PSScriptRoot/PlayerCheck.java")
    Run "$jdk/jar.exe" @('cf',"$stage/probe.jar",'-C',"$stage/classes",'.')
    Run "$jdk/java.exe" @('-cp',"$BuildTools/lib/d8.jar",'com.android.tools.r8.D8','--min-api','24','--lib',$AndroidJar,'--output',"$stage/dex","$stage/probe.jar")
    Run "$BuildTools/aapt2.exe" @('link','-I',$AndroidJar,'--manifest',"$PSScriptRoot/qa-manifest.xml",'-A',"$PSScriptRoot/assets",'-o',"$stage/unsigned.apk")
    Push-Location -LiteralPath "$stage/dex"
    try { Run "$BuildTools/aapt.exe" @('add',"$stage/unsigned.apk",'classes.dex') }
    finally { Pop-Location }
    Run "$BuildTools/zipalign.exe" @('-f','4',"$stage/unsigned.apk","$stage/aligned.apk")
    Run "$jdk/java.exe" @('-jar',"$BuildTools/lib/apksigner.jar",'sign','--ks',$store,'--ks-key-alias','localplayer','--ks-pass',"file:$password",'--v4-signing-enabled','false','--out',"$stage/check.apk","$stage/aligned.apk")
    Run "$jdk/java.exe" @('-jar',"$BuildTools/lib/apksigner.jar",'verify',"$stage/check.apk")
    Copy-Item -LiteralPath "$stage/check.apk" -Destination "$out/player-check.apk" -Force
    Write-Output "$out/player-check.apk"
} finally {
    $entry = Get-Item -LiteralPath $stage -Force
    if ($entry.Parent.FullName -ne [IO.Path]::GetFullPath($out) -or $entry.Name -notmatch '^[a-f0-9]{32}$' -or ($entry.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Unexpected scratch directory: $stage"
    }
    Remove-Item -LiteralPath $entry.FullName -Recurse -Force
}
