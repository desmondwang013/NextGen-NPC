# Copies the mods (the framework and each character mod) into the local Zomboid mods folder. Run from anywhere.
# Only files that changed are copied (2026-12-14): in debug mode the game watches its files, and every animation
# file written again, changed or not, reloaded her animations mid-game and left her walking on the spot.
$repo = Split-Path -Parent $PSScriptRoot
$copied = 0
$removed = 0
foreach ($mod in @('LLMNPC', 'LLMNPC_Amy')) {
$source = "$repo\game\$mod"
$target = "$env:USERPROFILE\Zomboid\mods\$mod"
New-Item -ItemType Directory -Force "$target\common" | Out-Null
# A file that left the mod in the repo leaves the installed copy too (2026-12-22: her files moved to her own mod,
# and a second copy left in the framework would have been loaded twice).
if (Test-Path "$target\42") {
    Get-ChildItem -Recurse -File "$target\42" | ForEach-Object {
        $rel = $_.FullName.Substring($target.Length)
        if (-not (Test-Path (Join-Path $source $rel))) { Remove-Item -Force $_.FullName; $removed++ }
    }
}
Get-ChildItem -Recurse -File $source | ForEach-Object {
    $rel = $_.FullName.Substring($source.Length)
    $dest = Join-Path $target $rel
    $same = $false
    if (Test-Path $dest) {
        $d = Get-Item $dest
        if ($d.Length -eq $_.Length) {
            $same = (Get-FileHash $dest -Algorithm MD5).Hash -eq (Get-FileHash $_.FullName -Algorithm MD5).Hash
        }
    }
    if (-not $same) {
        New-Item -ItemType Directory -Force (Split-Path -Parent $dest) | Out-Null
        Copy-Item -Force $_.FullName $dest
        $copied++
    }
}
}
"installed to $env:USERPROFILE\Zomboid\mods (LLMNPC, LLMNPC_Amy: $copied files changed, $removed removed)"
