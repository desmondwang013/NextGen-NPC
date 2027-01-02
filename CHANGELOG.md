# Update log

What changed in each Workshop update, with the exact fix. The Workshop change notes say the same in fewer words.

## Next update
- Fixed: her blows hurt the player when another mod leaves co-op PvP on (Last Ones Standing does, for its hostile people): a swing at a zombie beside him landed on him too. The game asks the `WeaponHitCharacter` hook before any damage, and any registered listener means "no hit", so a Lua listener cannot answer for one pair only. The answer is now given in `PlayerOnlyEvents.exit` for her and a real player (`NpcBody.passesBy`); other mods' people stay hers to fight.
- Fixed: she killed the people of Before The Fall. They walk in zombie bodies marked with `BTF_NpcId`; `OtherNpcs` and `LLMNPC_Others` now count such a body as someone else's person, whatever the mark's value. The ones that mod calls hostile to the player (`BTF.Faction.hostileToPlayer`, `BTF.SonLink.hostile`) are marked `LLMNPCFoe` by `LLMNPC_Hostiles.markBodies` and are zombies to her again, so she still defends herself and the player.
- Fixed: she went on hitting people of Last Ones Standing who had given up. That mod keeps a surrendered raider hostile on its books (`IsHostileNPC`) while the hands are up; the source in `LLMNPC_Hostiles` now also asks `LOS.Surrender.isHeld` and leaves such a person alone. Once the surrender ends she fights that person again.
- Fixed: she killed the people of Project A-Life. Their zombie bodies (variable `ALifeActor`, marks `ProjectALifeOwned` / `ProjectALifeActor`) now count as someone else's person; the ones that mod calls hostile to the player (`ProjectALife.Relations.hostileToPlayer`) are marked `LLMNPCFoe` and stay hers to fight.
- Fixed: she killed friendly people of the Bandits mod (companions included). A body with the variable `Bandit` now counts as someone else's person; the ones whose brain says `hostile` or `hostileP` (`BanditBrain.Get`), or whose brain cannot be read, are marked `LLMNPCFoe` and she fights them as before. Other mods' bodies are now judged out to 60 tiles (`LLMNPC_Hostiles.BODY_TILES`), so one that shoots from afar is hers to fight in time.
- Fixed: the player's own dot on the map disappeared while she stood beside him. Her square and name were drawn over it; `LLMNPC_Home.drawHer` now leaves her mark out while it would cover his dot (28 pixels on the world map, 10 on the minimap) and draws it once the two are apart.
- Fixed: with a mod that lets the player choose where to begin, she always waited in the town the game first put him in. Her house is chosen at game start; `LLMNPC_Story.pickedAgain` now chooses it again, and moves the map mark, when the player is moved 60 tiles or more between two ticks within 3 game hours of the first choice and before her start is set up (no herd, no body). Saves from before this update keep their house.

## 2027-01-01, update 10
Five fixes by patreekp (pull request #9).
- Fixed: sent home to sleep from the yard, she lay down on the lawn. The bed search looked only on her own floor and a little way around; `NpcCare` now also looks for a bed on the floors above and below and for a sofa indoors, and takes the ground only when there is none.
- Fixed: seated in the player's car while he drives, she got out to walk somewhere far. When he is the driver and the first step of her plan is a walk of more than 50 tiles (`Brain.DRIVEN_TILES`), that step is dropped also when the plan answers his own words: he drives them there.
- Fixed: she remarked on how the player is, or on his driving, from far away. Remarks on his condition now need him within 12 tiles, and remarks on his driving need her in or beside his car (`Notice.LOOK_TILES`, `Notice.IN_HIS_CAR_TILES`).
- Fixed: woken after going to bed by herself, she walked off to find the player. `Executor.goBack` keeps her where she is when he is more than 20 tiles away (`WOKE_NEAR_TILES`); her standing order to follow becomes a wait.
- Fixed: she took no cigarettes out of packs and cartons. `LLMNPC_Pack_Amy.lua` now counts packs and cartons as smokes and opens them.

## 2026-12-31, update 9
- Fixed: she attacked a corpse the player was dragging. The game stands a dragged corpse up as a zombie that exists only to be held (`isReanimatedForGrappleOnly`); `OtherNpcs.is` and `LLMNPC_Others.is` now count it as a body that is not hers to fight.
- Fixed: the camera could glance at her while zombies were on the player. `NpcCamera.glance` is refused when a zombie stands within 7 tiles of the player (`NpcCamera.danger`), and a glance already under way returns to the player at once.
- Fixed: she hit the car when a Stay With Me companion sat in it. That mod seats a stand-in zombie; it carries the same mark as a dragged corpse, and `OtherNpcs` and `LLMNPC_Others` now also know it by its own marks (`SWMSeatPuppet`, `swmSeatPuppet`).
- Fixed: a new world remembered people and events of an old one. What she says about her own life was kept in one file for every save (`Lua/llmnpc/life/<name>.txt`), and world facts got into it. It is now kept with each world (`llmnpc/life-<name>.txt` in the save folder, `Life.useWorld`, called from `Brain.adoptWorldCopy`). A world she already lived in takes the old file's lines once, so nothing is lost there; a new world starts with her card only. The old file is left untouched.
- Fixed: experience display mods showed her gains as the player's. The game announces her experience with the same Lua event as the player's (`AddXP`); for her it now reaches the base game's own listener only (`NpcBody.triggerForHer`).
- Fixed: the chat history stopped updating once it held 200 messages. The list was redrawn only when its length changed (`LLMNPC_Chat:historyItems`); it now also looks at the newest line.

## 2026-12-28, update 8
- Fixed: a job the player asked for ended without a word (issue #8). A finished step reached her as `step_done`, which does not start a turn; only a finished search did (`search_done`). Steps of a plan made in answer to the player are now marked (`Contract.Step.asked`, set in `Brain`, kept by `Executor.setPlan` when a check-in repeats the running step), and when a job among them ends with no further job queued, `Brain.report` reports it the way it reports a search.
- Fixed: she could not take out food the player had put in the oven (issue #5). `cook` only knew raw food she carried or had left on the heat herself. With nothing raw on her, `NpcJobs.adoptOnHeat` now takes over the food on the nearest working stove or lit fire as if she had left it there: she switches an unlit oven on, waits by it, takes each piece out when done, and switches off. The step's description says so.
- Fixed: a permanently locked window was described as "only a crowbar would open it" (issue #4). `Surroundings.windowState` now says "fixed shut" for a pane the game will not let anyone force (`isNotValidForForcing`), and `Narrator.canDo` tells her it cannot be opened or pried.
- Fixed: a bag lying on the floor could not be searched (issue #6). Such a bag is now listed with `loot_container` beside `pick_up`; `Handles.whyNot` accepts a target marked with the step's own action; the body searches it where it lies (`inside:1`), and `haul` takes things out of it. A pick-up that is too heavy now gives the weights ("Golf Club weighs 2.0 and you carry 15.5 of the 14.0 you can"), and `drop` with `heavy` under the limit gives her load and says to drop things by name. A reply that was already on its way when its step failed no longer repeats that step (`Brain.dropsLate`).
- Fixed: a blocked walk named its target by the engine's key (issue #7). `ModuleCall` now carries her handle, and the note reads `move_to(B14)`.

## 2026-12-28, update 7
- Fixed: she could not follow through a window the player had smashed when the map marks that window permanently locked (issue #3). `NpcBody.nextWindow` and `tryWindowShortcut` skipped such a window before looking at whether it is open or smashed; they now skip it only while it is still shut.
- Fixed: pump shotguns. After each shot the game queues its own rack action (`ISReloadWeaponAction.OnPlayerAttackFinished`) for whoever fired, and her body racks for itself, so she racked twice: the second rack threw a live shell out (two shells a shot). Under Gunworks (Guns of Marz) the game's action also left the gun marked `gunworksBoltOpen`, and every later pull of the trigger was a dry one. `LLMNPC_Guns.lua` now keeps the game's action away from her, tells a gun mod when her rack or reload is over (`racked` hook), and clears a mark left on a gun she holds.
- Fixed: she kept wanting to treat a healthy Companion Dog. The dog mod's health rows include ones it marks good (the cover a dewormer dose leaves) and carry the hours left in brackets, so a well dog read as hurt and each hour as a new hurt. `LLMNPC_DogVet` now leaves both out.
- Updated: Spanish menus and scripted lines (the game's ES, AR, ES_CL and ES_MX languages share one text). She answers in Spanish from the first line when the game is in Spanish.
- Updated: setup guide: llama.cpp notes from a player's report, and what "unsigned" in ZombieBuddy's window means.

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
