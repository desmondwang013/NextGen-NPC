-- Sleeping with him (2026-12-11). His sleep ends the day in one dark screen, so when he falls asleep with her
-- near, she sleeps the same moment, put straight where she sleeps (NpcCare.sleepWithHim): his bed only if her
-- pack's sharesBed(npc, player) hook says so (Amy: after her level 4 event; the other half of a double bed, the
-- floor beside a single), else another bed in the house, else the floor. She stays asleep while he sleeps and wakes
-- a while after him, so he sees where she slept; her brain is then told where and how she woke.
-- His bed is the real bed he last slept in (kept in the save): she keeps out of it on her own naps too, until shared.
-- A pack can also hold his sleep for a moment of its own: beforeSleep(npc, player, bed, proceed) returning true
-- means the pack has it, and calls proceed() when he may sleep (Amy's level 4 event), or Bed.release() if the
-- moment is called off.
-- The game's sleep (ISWorldObjectContextMenu.onSleepWalkToComplete) is wrapped; it still decides whether he can.

require "LLMNPC_Packs"

LLMNPC_Bed = LLMNPC_Bed or {}
local Bed = LLMNPC_Bed

Bed.NEAR_TILES = 40      -- she goes to bed with him only from about the house

local function log(text) print("[LLMNPC] bed: " .. text) end

local function her()
    local npc = LLMNPC_Packs.her
    if not npc or npc:isDead() then return nil end
    if not (LLMNPC_Story and LLMNPC_Story.recruited and LLMNPC_Story.recruited()) then return nil end
    return npc
end

function Bed.atHome(character)
    return LLMNPC_Home ~= nil and LLMNPC_Home.at(character) ~= nil
end

function Bed.shares(npc, player)
    return LLMNPC_Packs.call("sharesBed", npc, player) == true
end

-- The real bed he last slept in: remembered in the save, found again when its square is loaded.
function Bed.remember(bed)
    if not (bed and NpcBody.isRealBed(bed)) then return end
    local sq = bed:getSquare()
    local data = ModData.getOrCreate("LLMNPC")
    data.hisBed = { x = sq:getX(), y = sq:getY(), z = sq:getZ() }
    Bed.his = bed
end

function Bed.hisBed()
    local at = ModData.getOrCreate("LLMNPC").hisBed
    if not at then return nil end
    local sq = Bed.his and Bed.his:getSquare()
    if sq and sq:getX() == at.x and sq:getY() == at.y and sq:getZ() == at.z and sq:getObjects():contains(Bed.his) then
        return Bed.his
    end
    Bed.his = nil
    sq = getCell():getGridSquare(at.x, at.y, at.z)
    if not sq then return nil end
    local objects = sq:getObjects()
    for i = 0, objects:size() - 1 do
        if NpcBody.isRealBed(objects:get(i)) then
            Bed.his = objects:get(i)
            return Bed.his
        end
    end
    return nil
end

-- He fell asleep (in a bed, or not): she sleeps now too, if she is near and up.
function Bed.sleepWithHim(player, bed)
    local npc = her()
    if not npc or not player:isAsleep() then return end
    if math.abs(npc:getX() - player:getX()) > Bed.NEAR_TILES or math.abs(npc:getY() - player:getY()) > Bed.NEAR_TILES
        or math.abs(npc:getZ() - player:getZ()) > 2 then return end
    Bed.remember(bed)
    local share = Bed.shares(npc, player)
    npc:setHisBed(Bed.hisBed(), share)
    if npc:sleepWithHim(player) then
        log("he sleeps; so does she" .. (share and " (they share his bed)" or ""))
    end
end

-- The game's own reasons he can't sleep now (ISWorldObjectContextMenu.onSleepWalkToComplete): a moment of hers
-- only plays when he then can.
function Bed.canSleep(player)
    local st = player:getStats()
    if st:getNumVisibleZombies() > 0 or st:getNumChasingZombies() > 0 or st:getNumVeryCloseZombies() > 0 then return false end
    if player:getSleepingTabletEffect() < 2000 then
        local moodles = player:getMoodles()
        if moodles:getMoodleLevel(MoodleType.PAIN) >= 2 and st:get(CharacterStat.FATIGUE) <= 0.85 then return false end
        if moodles:getMoodleLevel(MoodleType.PANIC) >= 1 then return false end
    end
    return player:getVariableBoolean("ExerciseEnded") ~= false
end

-- While a pack holds his sleep for its moment, her own "sleep" waits (she lay down mid-question, 2026-12-10).
function Bed.release()
    Bed.holding = false
end

function Bed.onSleep(playerNum, bed)
    local player = getSpecificPlayer(playerNum)
    local function proceed()
        Bed.holding = false
        Bed.original(playerNum, bed)
        if player:isAsleep() then
            local ok, err = pcall(Bed.sleepWithHim, player, bed)
            if not ok then log("sleep with him failed: " .. tostring(err)) end
        end
    end
    local npc = her()
    if npc and playerNum == 0 and Bed.canSleep(player) and LLMNPC_Packs.call("beforeSleep", npc, player, bed, proceed) == true then
        Bed.holding = true
        log("his sleep is held for her moment")
        return
    end
    proceed()
end

-- Her side of his bed, kept up to date (her own naps keep out of it until shared), and the morning after: once she
-- wakes from a night with him, her brain hears where she slept and how she woke (NpcCare.takeMorning). Woken by
-- him shaking her, she answers now; woken by his talk (already answered) or by herself, a remark.
Bed.checkedAt = 0
function Bed.tick()
    local now = getTimestampMs()
    if now - Bed.checkedAt < 500 then return end
    Bed.checkedAt = now
    local npc = her()
    if not npc then return end
    local player = LLMNPC_Base.player()
    if Bed.everyFew == nil or now - Bed.everyFew > 5000 then
        Bed.everyFew = now
        npc:setHisBed(Bed.hisBed(), player ~= nil and Bed.shares(npc, player))
    end
    local morning = npc:takeMorning()
    if morning == nil or morning == "" then return end
    local why, words = morning:match("^([^|]*)|(.*)$")
    if not words then return end
    log("morning: " .. words)
    LLMNPC_Packs.tell(words .. ". React the way you would, waking up there", why == "shaken" or why == "after_him")
end

local function hook()
    if Bed.hooked or not ISWorldObjectContextMenu or not ISWorldObjectContextMenu.onSleepWalkToComplete then return end
    Bed.hooked = true
    Bed.original = ISWorldObjectContextMenu.onSleepWalkToComplete
    ISWorldObjectContextMenu.onSleepWalkToComplete = function(playerNum, bed) return Bed.onSleep(playerNum, bed) end
    Events.OnTick.Add(function() pcall(Bed.tick) end)
end
hook()
Events.OnGameStart.Add(hook)
