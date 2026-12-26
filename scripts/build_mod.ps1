# Compiles game/java into the framework's jar. Say where things are once, in scripts\local.ps1 (not in the repo):
#   $jdk  = 'C:\path\to\jdk-25\bin'
#   $game = 'C:\path\to\steamapps\common\ProjectZomboid'     (with ZombieBuddy.jar beside projectzomboid.jar)
param([string]$Jdk = $env:LLMNPC_JDK, [string]$Game = $env:LLMNPC_GAME)
$repo = Split-Path -Parent $PSScriptRoot
if ((-not $Jdk -or -not $Game) -and (Test-Path "$PSScriptRoot\local.ps1")) { . "$PSScriptRoot\local.ps1" }
if (-not $Jdk -or -not $Game) { 'Set $jdk and $game in scripts\local.ps1 first'; exit 1 }
$out = "$env:TEMP\llmnpc_build_public"
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force $out | Out-Null
$sources = Get-ChildItem "$repo\game\java\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
& "$Jdk\javac.exe" -nowarn -cp "$Game\projectzomboid.jar;$Game\ZombieBuddy.jar" -d $out $sources
if ($LASTEXITCODE -ne 0) { 'compile failed'; exit 1 }
Copy-Item -Recurse -Force "$repo\game\java\resources\*" $out
$dest = "$repo\game\LLMNPC\42\media\java"
New-Item -ItemType Directory -Force $dest | Out-Null
& "$Jdk\jar.exe" --create --file "$dest\llmnpc.jar" -C $out .
"built $dest\llmnpc.jar"
