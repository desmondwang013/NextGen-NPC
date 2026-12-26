-- Foraging for her (NpcJobs, 2026-11-15): one find where she stands, by the game's own forage tables,
-- the way forageServer builds and hands out a find (generatePool / buildItems / onPickup), without the
-- player's search mode, icons or screen. Called from Java; returns "found:Name/Name", "none" (nothing she
-- can take here this time), "out" (the zone is foraged out) or "nozone" (not a forage zone).

local function count(def)
    if not def.minCount or not def.maxCount or def.minCount == def.maxCount then return def.minCount or 1 end
    return ZombRand(def.minCount, def.maxCount) + 1
end

function LLMNPC_ForageRoll(npc, x, y)
    if not npc or not forageSystem then return "none" end
    local zone = forageSystem.getForageZoneAt(math.floor(x), math.floor(y))
    if not zone then return "nozone" end
    forageSystem.checkRefillZone(zone)
    if math.floor(zone.itemsLeft or 0) <= 0 then return "out" end
    local zoneDef = forageSystem.zoneDefs[zone.name]
    if not zoneDef then return "nozone" end
    -- A few rolls, as the player's search spots several things and picks up what he may.
    for _ = 1, 4 do
        local itemType = forageSystem.pickRandomItemType(zone.name)
        local def = itemType and forageSystem.itemDefs[itemType]
        if def and forageSystem.isForageable(npc, def, zoneDef) then
            local items = ArrayList.new()
            for _ = 1, count(def) do
                local item = instanceItem(itemType)
                if item then items:add(item) end
            end
            if items:isEmpty() then return "none" end
            for _, spawnFunc in ipairs(def.spawnFuncs or {}) do
                items = spawnFunc(npc, npc:getInventory(), def, items) or items
            end
            forageSystem.addOrDropItems(npc, npc:getInventory(), items)
            forageSystem.doFatiguePenalty(npc)
            forageSystem.doEndurancePenalty(npc)
            forageSystem.takeItem(zone)
            forageSystem.giveXP(npc, def, 10)
            local names = {}
            for i = 0, items:size() - 1 do names[#names + 1] = items:get(i):getDisplayName() end
            return "found:" .. table.concat(names, "/")
        end
    end
    return "none"
end
