# Builds the two Steam Workshop upload folders from the repo: the framework and Amy's character mod.
# Run from anywhere, after build_mod.ps1. Nothing is uploaded: the upload itself is done in the game
# (main menu > Workshop > Create and update items), where the visibility is chosen.
#
#   %USERPROFILE%\Zomboid\Workshop\NextGenNPC_Framework\   -> one Workshop item, the prerequisite
#   %USERPROFILE%\Zomboid\Workshop\NextGenNPC_Amy\         -> a second item, which requires the first
#
# In the copies only, the "(private test)" marks are taken out of mod.info. preview.png and workshop.txt in
# scripts\workshop\<item>\ are copied in as they are: edit them there, not in the Workshop folder.
# The game also loads mods from Zomboid\Workshop, so these folders are a second copy of both mods beside the
# installed ones in Zomboid\mods. Run this right before an upload, and afterwards run it with -Clear: a copy left
# there goes stale at the next build and may be the one the game loads.
# After the first upload the game writes an id= line into the folder's workshop.txt: copy that line back into
# scripts\workshop\<item>\workshop.txt, or the next upload makes a new item instead of updating the old one.
param([switch]$Clear)
$repo = Split-Path -Parent $PSScriptRoot
$items = @(
    @{ Folder = 'NextGenNPC_Framework'; Mod = 'LLMNPC' },
    @{ Folder = 'NextGenNPC_Amy'; Mod = 'LLMNPC_Amy' }
)
foreach ($item in $items) {
    $root = "$env:USERPROFILE\Zomboid\Workshop\$($item.Folder)"
    $mod = "$root\Contents\mods\$($item.Mod)"
    if (Test-Path "$root\Contents") { Remove-Item -Recurse -Force "$root\Contents" }
    if ($Clear) { "$($item.Folder): mod files removed (workshop.txt with its id is kept)"; continue }
    New-Item -ItemType Directory -Force "$mod\common" | Out-Null
    # Steam leaves empty folders out of an upload, and Build 42 wants a common folder beside 42.
    Set-Content -Path "$mod\common\readme.txt" -Value 'Nothing here: this mod has only Build 42 files.' -Encoding ascii
    Copy-Item -Recurse -Force "$repo\game\$($item.Mod)\42" "$mod\42"
    # ChangeLog.txt in common: the Mod Alert System mod shows its newest entry in the main menu.
    if (Test-Path "$repo\game\$($item.Mod)\common") { Copy-Item -Recurse -Force "$repo\game\$($item.Mod)\common\*" "$mod\common" }
    $info = "$mod\42\mod.info"
    $text = (Get-Content $info) | ForEach-Object { ($_ -replace ' \(private test\)', '') -replace ' Private test build\. Not for upload\.', '' }
    Set-Content -Path $info -Value $text -Encoding ascii
    $from = "$repo\scripts\workshop\$($item.Folder)"
    Copy-Item -Force "$from\preview.png" "$root\preview.png"
    Copy-Item -Force "$from\preview.png" "$mod\42\poster.png"
    Add-Content -Path $info -Value 'poster=poster.png' -Encoding ascii
    # An id the game wrote after an earlier upload is kept, so the same item is updated.
    $kept = if (Test-Path "$root\workshop.txt") { Get-Content "$root\workshop.txt" | Where-Object { $_ -match '^id=' } } else { $null }
    $lines = Get-Content "$from\workshop.txt" -Encoding UTF8   # the description holds Chinese text
    if ($kept -and -not ($lines | Where-Object { $_ -match '^id=' })) { $lines = @($lines[0]) + $kept + $lines[1..($lines.Length - 1)] }
    [IO.File]::WriteAllLines("$root\workshop.txt", [string[]]$lines, (New-Object Text.UTF8Encoding $false))
    $size = [math]::Round(((Get-ChildItem -Recurse -File $root | Measure-Object Length -Sum).Sum / 1MB), 1)
    "$($item.Folder): $size MB at $root"
}
