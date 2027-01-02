-- People hostile to the player that other mods put in the world (2026-12-27). Reported with Last Ones Standing
-- 1993: raiders beat the player to death and she stood by, since her fight knew only the dead.
-- Each source says whether its mod is loaded and whether a given person is hostile to the player. The nearest
-- hostile one near him or her is named to her body (NpcBody.setFoe), which goes for it. With no source loaded
-- nothing here runs.
-- To add a mod: LLMNPC_Hostiles.add({ name = "...", on = function() return <mod loaded> end,
--     isHostile = function(person) return <true when this IsoPlayer is hostile to the player> end })
-- A source may add shot = function(target, shooter, weapon, damage): called when a shot of hers lands on one of that
-- mod's people, for a mod that works out bullet wounds itself.
require "LLMNPC_Bridge"

LLMNPC_Hostiles = LLMNPC_Hostiles or {}
local H = LLMNPC_Hostiles
local L = LLMNPC_Link

H.sources = H.sources or {}
H.TILES = 25          -- from him or from her
H.BODY_TILES = 60     -- how far out other mods' bodies are judged: one that shoots from afar is hers to fight in time
H.EVERY_TICKS = 20

function H.add(source)
    if type(source) == "table" and source.name and source.on and source.isHostile then H.sources[source.name] = source end
end

H.add({
    name = "LastOnesStanding1993",
    on = function() return type(LastOnesStanding) == "table" and type(LastOnesStanding.IsHostileNPC) == "function" end,
    -- Someone who has given up is left alone (2027-01-01: that mod keeps them hostile on its books while they
    -- stand with their hands up, and she went on hitting them).
    isHostile = function(person)
        local LOS = LastOnesStanding
        if LOS.IsHostileNPC(person) ~= true then return false end
        if type(LOS.Surrender) == "table" and type(LOS.Surrender.isHeld) == "function" and type(LOS.idOf) == "function" then
            local id = LOS.idOf(person)
            if id and LOS.Surrender.isHeld(id) then return false end
        end
        return true
    end,
    -- That mod gives a bullet its wound only for the player's own shots (measured 2026-12-27: 25 of her pistol rounds
    -- at arm's length took a third of a raider's health). Her shots go through the same rule of theirs.
    shot = function(target, shooter, weapon, damage)
        local LOS = LastOnesStanding
        if LOS.idOf(target) and type(LOS.PlayerBulletHit) == "function" then LOS.PlayerBulletHit(target, shooter, weapon, damage, nil) end
    end,
})

-- People who walk in a zombie's body (2027-01-01). She leaves every such body alone (LLMNPC_Others); a source with
-- isHostileBody says which of its mod's bodies are after the player, and those are marked for her as zombies again.
H.add({
    name = "ProjectALife",
    on = function()
        return type(ProjectALife) == "table" and type(ProjectALife.Interop) == "table" and type(ProjectALife.Relations) == "table"
            and type(ProjectALife.ActorRegistry) == "table"
    end,
    isHostile = function() return false end,
    isHostileBody = function(body, player)
        local uid = ProjectALife.Interop.uidOf(body)
        local actor = uid and ProjectALife.ActorRegistry.peek(uid)
        if type(actor) ~= "table" then return false end
        return ProjectALife.Relations.hostileToPlayer(actor, player) == true
    end,
})

H.add({
    name = "BeforeTheFall",
    on = function() return type(BTF) == "table" and type(BTF.Npc) == "table" and type(BTF.Npc.isNpcZombie) == "function" end,
    isHostile = function() return false end,
    isHostileBody = function(body, player)
        if not BTF.Npc.isNpcZombie(body) then return false end
        local id = BTF.Npc.getNpcId(body)
        local rec = id ~= nil and BTF.Npc.Registry and BTF.Npc.Registry.get and BTF.Npc.Registry.get(id) or nil
        if rec and BTF.Faction and BTF.Faction.hostileToPlayer then return BTF.Faction.hostileToPlayer(rec, player) == true end
        return BTF.SonLink ~= nil and BTF.SonLink.hostile(body) == true
    end,
})

local function active()
    local list = {}
    for _, source in pairs(H.sources) do
        local ok, on = pcall(source.on)
        if ok and on then list[#list + 1] = source end
    end
    return list
end

function H.isHostile(person, sources)
    for _, source in ipairs(sources or active()) do
        local ok, yes = pcall(source.isHostile, person)
        if ok and yes == true then return true end
    end
    return false
end

-- The nearest living hostile person within H.TILES of him or of her, or nil.
function H.nearest(npc, player, sources)
    local best, bestGap = nil, nil
    local people = npc:peopleNear(H.TILES)
    for i = 0, people:size() - 1 do
        local person = people:get(i)
        local gap = math.min(person:DistTo(player), person:DistTo(npc))
        if (bestGap == nil or gap < bestGap) and H.isHostile(person, sources) then
            best, bestGap = person, gap
        end
    end
    return best
end

-- Bandits (2027-01-01): every one of its people walks in a zombie's body. The ones its own brain calls hostile stay
-- zombies to her, and so does one whose brain cannot be read; the friendly ones and its companions she leaves alone.
H.add({
    name = "Bandits",
    on = function() return type(BanditBrain) == "table" and type(BanditBrain.Get) == "function" end,
    isHostile = function() return false end,
    isHostileBody = function(body)
        if not body:getVariableBoolean("Bandit") then return false end
        local brain = BanditBrain.Get(body)
        return type(brain) ~= "table" or brain.hostile == true or brain.hostileP == true
    end,
})

-- Marks each other-mod body near him or her as hostile or not (LLMNPC_Others.FOE), for her body's own checks.
function H.markBodies(npc, player, sources)
    local judges = {}
    for _, source in ipairs(sources) do
        if source.isHostileBody then judges[#judges + 1] = source end
    end
    if #judges == 0 then return end
    local zombies = getCell():getZombieList()
    for i = 0, zombies:size() - 1 do
        local z = zombies:get(i)
        if (z:DistTo(npc) <= H.BODY_TILES or z:DistTo(player) <= H.BODY_TILES) and LLMNPC_Others.marked(z) then
            local foe = false
            for _, source in ipairs(judges) do
                local ok, yes = pcall(source.isHostileBody, z, player)
                if ok and yes == true then foe = true break end
            end
            local md = z:getModData()
            if foe then md[LLMNPC_Others.FOE] = true elseif md[LLMNPC_Others.FOE] ~= nil then md[LLMNPC_Others.FOE] = nil end
        end
    end
end

local ticks, named = 0, false
local function tick()
    ticks = ticks + 1
    if ticks % H.EVERY_TICKS ~= 0 then return end
    local npc, player = L.npc(), getSpecificPlayer(0)
    if not npc or not player or not npc.setFoe then return end
    local sources = active()
    if #sources == 0 then
        if named then named = false npc:setFoe(nil) end
        return
    end
    pcall(H.markBodies, npc, player, sources)
    local person = (not player:isDead()) and H.nearest(npc, player, sources) or nil
    if person or named then npc:setFoe(person) end
    named = person ~= nil
end

Events.OnTick.Add(function() pcall(tick) end)

local function onHit(wielder, target, weapon, damage)
    if wielder == nil or wielder ~= L.npc() or target == nil or weapon == nil or not weapon:isRanged() or wielder:isDoShove() then return end
    if not instanceof(target, "IsoPlayer") or target:isDead() then return end
    for _, source in ipairs(active()) do
        if source.shot then pcall(source.shot, target, wielder, weapon, damage) end
    end
end

Events.OnWeaponHitCharacter.Add(function(wielder, target, weapon, damage) pcall(onHit, wielder, target, weapon, damage) end)
