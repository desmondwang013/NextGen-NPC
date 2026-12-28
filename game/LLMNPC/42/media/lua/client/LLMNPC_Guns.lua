-- Which rounds fit a gun, for her reload (NpcAmmo.java asks here).
--
-- The game gives a gun one kind of round, and that kind is always counted. A gun mod may let a gun take more kinds, or
-- replace the game's rounds with its own while a gun made before the mod keeps its old kind: then she carried rounds a
-- player could load and called the gun empty (2026-12-17).
--
-- A gun mod is plugged in as a source, from this file or from a mod of its own:
--   LLMNPC_Guns.add({
--       name = "my gun mod",
--       rounds = function(gun) return { "Mod.RoundA", "Mod.RoundB" } end,   -- item types that fit; nil for a gun it does not know
--       loaded = function(gun, kind, count, before) end,   -- optional: she loaded count of this kind into a gun
--                                                          -- that held before (a mod that keeps what a gun holds)
--       racked = function(gun) end,   -- optional: she finished working this gun's action (a mod that keeps its state)
--   })

LLMNPC_Guns = LLMNPC_Guns or {}
LLMNPC_Guns.sources = LLMNPC_Guns.sources or {}
local L = LLMNPC_Link

function LLMNPC_Guns.add(source)
    table.insert(LLMNPC_Guns.sources, source)
end

-- The kinds every source names for this gun, as "A;B;C" ("" when none has an answer).
function LLMNPC_RoundsFor(gun)
    local out, seen = {}, {}
    for _, source in ipairs(LLMNPC_Guns.sources) do
        local ok, kinds = pcall(source.rounds, gun)
        if ok and type(kinds) == "table" then
            for _, kind in ipairs(kinds) do
                if type(kind) == "string" and not seen[kind] then
                    seen[kind] = true
                    out[#out + 1] = kind
                end
            end
        elseif not ok and not source.failed then
            source.failed = true
            L.log("rounds: " .. tostring(source.name) .. " failed: " .. tostring(kinds))
        end
    end
    return table.concat(out, ";")
end

function LLMNPC_RoundLoaded(gun, kind, count, before)
    for _, source in ipairs(LLMNPC_Guns.sources) do
        if source.loaded then
            local ok, err = pcall(source.loaded, gun, kind, count or 0, before or 0)
            if not ok and not source.failedLoaded then
                source.failedLoaded = true
                L.log("rounds: " .. tostring(source.name) .. " failed on a loaded round: " .. tostring(err))
            end
        end
    end
end

function LLMNPC_GunRacked(gun)
    for _, source in ipairs(LLMNPC_Guns.sources) do
        if source.racked then
            local ok, err = pcall(source.racked, gun)
            if not ok and not source.failedRacked then
                source.failedRacked = true
                L.log("rounds: " .. tostring(source.name) .. " failed on a rack: " .. tostring(err))
            end
        end
    end
end

local function modOn(id)
    local mods = getActivatedMods()
    for i = 0, mods:size() - 1 do
        local name = tostring(mods:get(i))
        if name == id or string.sub(name, -(#id + 1)) == "\\" .. id then return true end
    end
    return false
end

-- Gunworks (workshop 3722064198, the framework under Guns of Marz and other gun packs): a gun belongs to a family of
-- rounds, any of which it takes, and the gun's own kind follows what was loaded last.
local function hookGunworks()
    if not modOn("SWMG") then return end
    local ok, Ammo = pcall(require, "WeaponSystems/Utils/Ammo")
    if not ok or type(Ammo) ~= "table" or type(Ammo.GetFamilyForItem) ~= "function"
        or type(Ammo.GetBulletTypesForFamily) ~= "function" then
        L.log("rounds: Gunworks is on, but its round families were not found: she loads only a gun's own kind")
        return
    end
    LLMNPC_Guns.add({
        name = "Gunworks",
        rounds = function(gun)
            -- a gun fed from a magazine has its family through the magazine it takes
            local family = Ammo.GetFamilyForItem(gun)
            if not family and gun.getMagazineType and gun:getMagazineType() and Ammo.ItemAmmoFamily then
                family = Ammo.ItemAmmoFamily[gun:getMagazineType()]
            end
            return family and Ammo.GetBulletTypesForFamily(family) or nil
        end,
        -- A gun the framework has loaded carries the list of what is in it (the last is fired next, and each shot
        -- takes its damage from it); hers are added to it, and anything the list has beyond what the gun held is
        -- dropped. The gun's own kind then follows what she loaded, as it does for a player.
        loaded = function(gun, kind, count, before)
            local list = gun:getModData().AmmoList
            if type(list) == "table" then
                for i = #list, before + 1, -1 do list[i] = nil end
                for _ = 1, count do list[#list + 1] = kind end
            end
            if type(Ammo.AmmoProfileSetter) == "function" then Ammo.AmmoProfileSetter(gun, kind) end
        end,
        -- Gunworks marks a gun's bolt open while its own rack action runs and refuses the trigger until that action
        -- shuts it. Her rack is her body's own, so the mark stayed and her pump shotgun never fired again
        -- (2026-12-27). Her stroke is over: the bolt is shut.
        racked = function(gun)
            local data = gun:getModData()
            if data.gunworksBoltOpen ~= nil then data.gunworksBoltOpen = nil end
        end,
    })
    -- A gun whose mark was left before this fix, or by anything else while she is not working its action: cleared
    -- as she holds it, so a gun that was stuck fires again.
    local ticks = 0
    Events.OnTick.Add(function()
        ticks = ticks + 1
        if ticks % 30 ~= 0 then return end
        local npc = L.npc and L.npc()
        local gun = npc and npc:getPrimaryHandItem()
        if gun and instanceof(gun, "HandWeapon") and gun:getModData().gunworksBoltOpen ~= nil
            and not npc:getVariableBoolean("isRacking") and not npc:getVariableBoolean("isLoading") then
            gun:getModData().gunworksBoltOpen = nil
        end
    end)
    L.log("rounds: Gunworks round families in use")
end

Events.OnGameStart.Add(hookGunworks)

-- After a shot from a gun that is racked by hand (a pump shotgun) the game queues its own rack action for whoever
-- fired. Her body racks for itself, so with the game's action she racked twice: the second threw a live shell out
-- (two shells a shot), and under Gunworks the game's action left the bolt marked open (2026-12-28). Hers alone now.
local function ownRack()
    local theirs = ISReloadWeaponAction and ISReloadWeaponAction.OnPlayerAttackFinished
    if type(theirs) ~= "function" then return end
    Events.OnPlayerAttackFinished.Remove(theirs)
    ISReloadWeaponAction.OnPlayerAttackFinished = function(playerObj, weapon)
        if playerObj and L.npc and playerObj == L.npc() then return end
        return theirs(playerObj, weapon)
    end
    Events.OnPlayerAttackFinished.Add(ISReloadWeaponAction.OnPlayerAttackFinished)
end

Events.OnGameStart.Add(ownRack)

-- Her chat bar opens with G, and Gunworks changes its bipod mode with G: every line to her changed the mode too, and
-- the player said so out loud, with no gun in hand (2026-12-26). While both are the same key, the bipod has it only
-- when the gun in hand has one. Another key for either, in the options, and this stays out of the way.
local function shareBipodKey()
    if not modOn("SWMG") then return end
    local ok, keys = pcall(require, "WeaponSystems/ISUI/GunworksKeybinds")
    local ok2, bipod = pcall(require, "WeaponSystems/Utils/BipodSystem")
    if not ok or not ok2 or type(keys) ~= "table" or type(keys.GetBoundKey) ~= "function"
        or type(bipod) ~= "table" or type(bipod.IsRegisterBipodDeployed) ~= "function" then
        L.log("keys: Gunworks is on, but its bipod key was not found")
        return
    end
    if keys.LLMNPC_shared then return end
    keys.LLMNPC_shared = true
    local before = keys.GetBoundKey
    keys.GetBoundKey = function(action, fallback)
        local key = before(action, fallback)
        if action ~= "Gunworks_BipodMode" or not LLMNPC_Options or key ~= LLMNPC_Options.chatKey() then return key end
        local player = getPlayer()
        local gun = player and player:getPrimaryHandItem()
        local ok3, has = pcall(function() return instanceof(gun, "HandWeapon") and bipod.IsRegisterBipodDeployed(gun) end)
        return ok3 and has and key or -1
    end
    L.log("keys: the bipod mode key is shared with her chat bar")
end

Events.OnGameStart.Add(shareBipodKey)
