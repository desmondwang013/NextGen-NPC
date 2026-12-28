# Update log

What changed in each Workshop update, with the exact fix. The Workshop change notes say the same in fewer words.

## 2026-12-27, update 6
- Updated: Amy fights hostile survivors from Last Ones Standing 1993 (raiders, and people or groups that turned on the player). Her fight knew only zombies, so she stood by while they attacked the player. New `LLMNPC_Hostiles.lua` holds one entry per supported mod: whether the mod is loaded, and whether a person is hostile to the player (here `LastOnesStanding.IsHostileNPC`). The nearest hostile person within 25 tiles of him or her is named to her body (`NpcBody.setFoe`), which goes for that person with a loaded gun from range, else up close (`steerFoe`). Zombies right on her and running for her life still come first. That mod wounds by bullet only for the player's own shots, so her shots that land go through its `PlayerBulletHit`. Neutral and friendly survivors are left alone.

## 2026-12-27, update 5
- Fixed: "Show advanced settings" followed by Accept switched off the tick boxes of every mod (issue #2). The button rebuilds the Mods options page, and the game creates the new tick boxes empty. `redrawModsPage()` in `LLMNPC_Options.lua` now calls `toUI()` on every mod option after the rebuild, so the boxes show their saved values before anything can be saved.
- Fixed: in long sessions she could stop answering for a minute or two (issue #1). `MiniLM` emptied its whole vector cache once it passed 4,000 entries, and the next library search embedded every entry again on the brain thread. The cache now holds 20,000 entries and drops only the least recently used one. `Search.score` no longer embeds an entry that is not cached: it is queued for the background thread and scored by its words until then (`similarityIfReady`).

## 2026-12-27, update 4
- Fixed: removed the ZombieBuddy signature. ZombieBuddy checks a signature against the author's Steam profile page and blocks the mod when that page cannot be reached. `build_mod.ps1` now signs only when `LLMNPC_SIGN` is 1.

## 2026-12-27, update 3
- Fixed: stability and privacy improvements.
- Fixed: sorting puts an item with the exact same items first (their count outweighs any count of similar items), and she reports what she still carries when a place fills up.

## 2026-12-27, update 2
- Updated: `common/ChangeLog.txt` in both mods, shown in the main menu by the Mod Alert System mod.

## 2026-12-27, update 1
- Fixed: she finds the tools and ingredients a job needs anywhere at home, on every floor and inside bags. The search covered only her own floor near her.
- Updated: loot sorting (`haul` with `to: "SORT"`). Each item goes to the container that already holds the most of the same item, then of the same kind, then to the usual furniture for that kind.

## 2026-12-26
- First release.
