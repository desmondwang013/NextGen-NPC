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
if ($LASTEXITCODE -ne 0 -or -not (Test-Path "$dest\llmnpc.jar")) { 'jar not made'; exit 1 }
"built $dest\llmnpc.jar"
# Signed for ZombieBuddy (llmnpc.jar.zbs beside the jar) when this computer has a signing key and a Steam ID:
# %USERPROFILE%\.signing\ed25519-private.der and steamid64.txt (scripts/ZbsSign.java makes the key). Without them
# the jar is unsigned, and no old signature is left beside it (a signature of another jar blocks the mod).
$signing = "$env:USERPROFILE\.signing"
Remove-Item -Force "$dest\llmnpc.jar.zbs" -ErrorAction SilentlyContinue
# Off unless LLMNPC_SIGN is 1 (2026-12-27): ZombieBuddy checks a signature against the author's Steam profile,
# and where that page cannot be reached (mainland China, or Steam being down) it blocks a signed mod outright,
# while an unsigned one can simply be allowed.
if ($env:LLMNPC_SIGN -eq '1' -and (Test-Path "$signing\ed25519-private.der") -and (Test-Path "$signing\steamid64.txt")) {
    & "$jdk\java.exe" "$PSScriptRoot\ZbsSign.java" "$signing\ed25519-private.der" (Get-Content "$signing\steamid64.txt" -Raw).Trim() "$dest\llmnpc.jar" | Select-Object -First 1
    # A jar without its signature beside it must not go out: ZombieBuddy would show it as unsigned.
    if (-not (Test-Path "$dest\llmnpc.jar.zbs")) { 'signing failed: no llmnpc.jar.zbs'; exit 1 }
}
