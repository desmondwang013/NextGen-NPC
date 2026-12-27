-- Phase 2 spawn test: is a plain IsoPlayer with setNpc(true) a workable body?
-- Commands come from Lua/llmnpc/cmd.txt as "<number> <command> [args]", and a
-- report goes to Lua/llmnpc/report.txt. Everything is logged with an [LLMNPC] tag.

local CMD_FILE = "llmnpc/cmd.txt"
local REPORT_FILE = "llmnpc/report.txt"
local POLL_TICKS = 15
local REPORT_TICKS = 15

local npc, plain = nil, nil
local lastCmd, ticks = 0, 0
local reportLines = {}

local function log(text)
    print("[LLMNPC] " .. tostring(text))
end

local function try(fn, ...)
    local ok, value = pcall(fn, ...)
    if ok then return value end
    return "ERR:" .. tostring(value)
end

local function spawn(dx, dy)
    local player = getPlayer()
    local desc = SurvivorFactory.CreateSurvivor(SurvivorType.Neutral, true)
    SurvivorFactory.randomName(desc)
    desc:dressInNamedOutfit("Survivalist")  -- real items, as character creation does
    local x = math.floor(player:getX()) + (dx or 2)
    local y = math.floor(player:getY()) + (dy or 0)
    local z = math.floor(player:getZ())
    npc = NpcBody.spawn(desc, x, y, z)
    log("spawned at " .. x .. "," .. y .. "," .. z .. " isNpc=" .. tostring(npc:isNpc())
        .. " isLocalPlayer=" .. tostring(npc:isLocalPlayer()) .. " class=" .. tostring(npc:getClass()))
end

local commands = {}

function commands.spawn(a) spawn(tonumber(a[1]), tonumber(a[2])) end

function commands.go(a)
    npc:walkTo(npc:getX() + tonumber(a[1]), npc:getY() + tonumber(a[2]), npc:getZ())
end

function commands.follow() npc:followCharacter(getPlayer()) end
function commands.stop() npc:halt() end
function commands.run(a) npc:setWantRun(a[1] == "1") end
-- Over her own head: Say() routes by username and lands on the player.
function commands.say(a) npc:addLineChatElement(table.concat(a, " ")) end
-- Forced: without it the game ignores this unless the player has a debug role.
function commands.ghost(a) getPlayer():setGhostMode(a[1] ~= "0", true) end

-- Sets the hour for clearer tests, with no debug mode needed.
-- Tests only: clicks the container on square x,y in the player's loot window, "openbox x y", the
-- way his click does (it goes through the button's own handler). He must stand next to it.
function commands.openbox(a)
    local x, y = tonumber(a[1]), tonumber(a[2])
    local page = getPlayerLoot(0)
    page:refreshBackpacks()
    for _, button in ipairs(page.backpacks) do
        local object = button.inventory and button.inventory:getParent()
        local square = object and object.getSquare and object:getSquare()
        if square and square:getX() == x and square:getY() == y then
            page:onBackpackClick(button)
            log("openbox: clicked " .. tostring(button.inventory:getType()) .. " at " .. x .. "," .. y)
            return
        end
    end
    log("openbox: no container of his loot window at " .. x .. "," .. y)
end

-- Tests only: starts a fire on a square, "fire x y [floor]", to make a burned building to ask about.
function commands.fire(a)
    local square = getCell():getGridSquare(tonumber(a[1]), tonumber(a[2]), tonumber(a[3]) or 0)
    if not square then log("fire: no square") return end
    IsoFireManager.StartFire(getCell(), square, true, 100)
    log("fire started at " .. a[1] .. "," .. a[2])
end

function commands.time(a)
    getGameTime():setTimeOfDay(tonumber(a[1]) or 12)
    log("time set to " .. tostring(getGameTime():getTimeOfDay()))
end

-- Runs a line of Lua (testing only): "lua print(getPlayer():getX())".
function commands.lua(a)
    local code = table.concat(a or {}, " ")
    local chunk, err = loadstring(code)
    if not chunk then log("lua: " .. tostring(err)) return end
    local ok, result = pcall(chunk)
    log("lua: " .. tostring(ok) .. " " .. tostring(result))
end

-- "reload" reloads this file; "reload Chat" reloads LLMNPC_Chat.lua, and so on.
function commands.reload(a)
    local file = a and a[1] and ("media/lua/client/LLMNPC_" .. a[1] .. ".lua") or "media/lua/client/LLMNPC_Spike.lua"
    log("reload " .. file .. ": " .. tostring(reloadLuaFile(file)))
end

-- A bare IsoPlayer as in the first test, to see whether it renders.
function commands.plain(a)
    local player = getPlayer()
    local desc = SurvivorFactory.CreateSurvivor(SurvivorType.Neutral, true)
    desc:dressInNamedOutfit("Survivalist")
    local x = math.floor(player:getX()) + (tonumber(a[1]) or 2)
    local y = math.floor(player:getY()) + (tonumber(a[2]) or 0)
    plain = IsoPlayer.new(getCell(), desc, x, y, math.floor(player:getZ()))
    plain:setNpc(true)
    plain:setSceneCulled(false)
    plain:setBlockMovement(false)
    log("plain at " .. x .. "," .. y)
end

function commands.plaininfo()
    log(string.format("plain alpha=%.2f target=%.2f seen=%s culled=%s", plain:getAlpha(0),
        plain:getTargetAlpha(0), tostring(plain.isVisibleToPlayer and plain.isVisibleToPlayer[0]),
        tostring(plain:isSceneCulled())))
end

-- Direct test: does the alpha call alone make a bare IsoPlayer appear?
function commands.plainalpha()
    plain:setAlphaAndTarget(1.0)
    log("plain alpha set")
end

function commands.items()
    log("worn items: " .. npc:getWornItems():size() .. ", inventory: " .. npc:getInventory():getItems():size())
end

function commands.zombies(a)
    local n = tonumber(a[1]) or 1
    local gap = tonumber(a[2]) or 8
    addZombiesInOutfit(math.floor(npc:getX()) + gap, math.floor(npc:getY()), math.floor(npc:getZ()),
        n, "Naked", 0)
    log("spawned " .. n .. " zombies " .. gap .. " tiles east of the NPC")
end

-- Forces nearby zombies onto her, skipping the spotting roll. Sight tests must
-- not use this: it would hide whether they noticed her on their own.
function commands.aggro(a)
    local reach = tonumber(a[1]) or 8
    local list = getCell():getZombieList()
    local aimed = 0
    for i = 0, list:size() - 1 do
        local zombie = list:get(i)
        if zombie:DistTo(npc) <= reach then
            zombie:spotted(npc, true)
            zombie:setTarget(npc)
            -- "aggro <reach> path": also sent walking to her, so ones on another floor take
            -- the stairs (a target alone left them standing below her).
            if a[2] == "path" then zombie:pathToCharacter(npc) end
            aimed = aimed + 1
        end
    end
    log("aggro: aimed " .. aimed .. " zombies at the NPC")
end

function commands.goto(a)
    npc:walkTo(tonumber(a[1]), tonumber(a[2]), tonumber(a[3]) or npc:getZ())
end

function commands.spawnat(a)
    local player = getPlayer()
    spawn(tonumber(a[1]) - math.floor(player:getX()), tonumber(a[2]) - math.floor(player:getY()))
end

-- Tests only: zombies near her, "x,y,z state target" each, to see where spawns went.
function commands.where(a)
    local reach = tonumber(a[1]) or 20
    local list, out = getCell():getZombieList(), {}
    for i = 0, list:size() - 1 do
        local z = list:get(i)
        if npc and z:DistTo(npc) <= reach then
            local target = z:getTarget()
            out[#out + 1] = string.format("%.1f,%.1f,%.2f %s ->%s", z:getX(), z:getY(), z:getZ(),
                tostring(z:getCurrentStateName()), target == npc and "her" or (target and "other" or "none"))
        end
    end
    log("where (her " .. string.format("%.1f,%.1f,%.2f", npc:getX(), npc:getY(), npc:getZ()) .. "): "
        .. table.concat(out, " | "))
end

-- Tests only: puts a weapon in her hands, e.g. "arm Base.HuntingKnife".
-- Who she is and what she has, to check her saved character comes back.
function commands.charinfo()
    if not npc then return end
    local desc = npc:getDescriptor()
    local perks = {}
    for _, name in ipairs({"Strength", "Fitness", "Aiming", "Blunt", "Nimble"}) do
        perks[#perks + 1] = name .. "=" .. npc:getPerkLevel(Perks[name])
            .. "/" .. string.format("%.0f", npc:getXp():getXP(Perks[name]))
    end
    local md = npc:getModData()
    local traits = npc:getCharacterTraits():getKnownTraits()
    log(string.format("charinfo: user=%s name=%s %s female=%s %s items=%d worn=%d hand=%s "
            .. "traits=%d mark=%s tas=%s health=%.0f",
        tostring(npc:getUsername()), tostring(desc:getForename()), tostring(desc:getSurname()),
        tostring(desc:isFemale()), table.concat(perks, " "), npc:getInventory():getItems():size(),
        npc:getWornItems():size(), tostring(npc:getPrimaryHandItem() and npc:getPrimaryHandItem():getFullType()),
        traits and traits:size() or -1, tostring(md.llmnpcMark), tostring(md.tasSpectra ~= nil),
        npc:getHealth() * 100))
    log(string.format("charinfo: weight=%.1f/%.1f heavyLoad=%d endurance=%d pain=%d",
        npc:getInventoryWeight(), npc:getMaxWeight(), npc:getMoodles():getMoodleLevel(MoodleType.HEAVY_LOAD),
        npc:getMoodles():getMoodleLevel(MoodleType.ENDURANCE), npc:getMoodles():getMoodleLevel(MoodleType.PAIN)))
end

-- Test: sets the rounds in her gun ("ammo 0" empties it, chamber too), to force a reload.
function commands.ammo(a)
    if not npc then return end
    local gun = npc:getPrimaryHandItem()
    if not gun or not instanceof(gun, "HandWeapon") or not gun:isRanged() then return end
    local n = tonumber(a[1]) or 0
    gun:setCurrentAmmoCount(n)
    gun:setRoundChambered(n > 0)
    log("ammo: gun now " .. n)
end

-- Test: jams her gun, to see her rack it clear.
function commands.jam()
    if not npc then return end
    local gun = npc:getPrimaryHandItem()
    if gun and instanceof(gun, "HandWeapon") and gun:isRanged() then
        gun:setJammed(true)
        log("jam: her gun is jammed")
    end
end

-- Her gun's ammo as the reload code sees it, against what she really carries.
function commands.ammoinfo()
    if not npc then return end
    local gun = npc:getPrimaryHandItem()
    if not gun or not instanceof(gun, "HandWeapon") or not gun:isRanged() then log("ammoinfo: no gun") return end
    local key = gun:getAmmoType() and gun:getAmmoType():getItemKey()
    local inv = npc:getInventory()
    local carried = {}
    local items = inv:getItems()
    for i = 0, items:size() - 1 do
        local item = items:get(i)
        if item:getDisplayCategory() == "Ammo" or item:getDisplayCategory() == "Magazine" then
            carried[item:getFullType()] = (carried[item:getFullType()] or 0) + 1
        end
    end
    local list = {}
    for k, v in pairs(carried) do list[#list + 1] = k .. "x" .. v end
    log(string.format("ammoinfo: key=%s countTypeRecurse=%s countType=%s inGun=%d magazine=%s clip=%s carried=%s",
        tostring(key), tostring(key and inv:getCountTypeRecurse(key)), tostring(key and inv:getCountType(key)),
        gun:getCurrentAmmoCount(), tostring(gun:getMagazineType()), tostring(gun:isContainsClip()),
        table.concat(list, " ")))
end

-- Changes her so a reload can show the change survived, then saves her character.
function commands.mark()
    if not npc then return end
    npc:getInventory():AddItem("Base.Apple")
    npc:getXp():AddXP(Perks.Aiming, 40)
    npc:getModData().llmnpcMark = "marked-" .. tostring(getTimestamp())
    log("mark: " .. npc:getModData().llmnpcMark .. " saved=" .. tostring(npc:saveCharacter()))
end

-- Takes away the guns and rounds earlier tests gave her: her inventory is saved now, and
-- repeated arming left her carrying hundreds of items.
local function takeTestGuns()
    return npc:removeTestGuns()  -- in Java: Lua cannot pass the engine a search function
end

function commands.arm(a)
    if not npc then return end
    log("arm: took " .. takeTestGuns() .. " old weapons and rounds")
    local item = npc:getInventory():AddItem(a[1] or "Base.BaseballBat")
    npc:setPrimaryHandItem(item)
    npc:setSecondaryHandItem(item:isTwoHandWeapon() and item or nil)
    if item:isRanged() then   -- a gun comes loaded: full magazine in, a round chambered
        item:setContainsClip(true)
        item:setCurrentAmmoCount(item:getMaxAmmo())
        item:setRoundChambered(true)
        item:setJammed(false)
        local ammo = item:getAmmoType()   -- and two magazines' worth of spare rounds
        if ammo then npc:getInventory():AddItems(ammo:getItemKey(), item:getMaxAmmo() * 2) end
        npc:getInventory():AddItem("Base.BaseballBat")   -- and a bat in her bag, as a player carries one
    end
    log("arm " .. tostring(item:getFullType()) .. " reach " .. tostring(item:getMaxRange()))
end

-- Tests only: stair squares on the ground floor near the player, nearest first.
function commands.findstairs(a)
    local reach, player = tonumber(a[1]) or 60, getPlayer()
    local px, py = math.floor(player:getX()), math.floor(player:getY())
    local found = {}
    for x = px - reach, px + reach do
        for y = py - reach, py + reach do
            local sq = getCell():getGridSquare(x, y, 0)
            if sq and sq:HasStairs() then
                table.insert(found, {x = x, y = y, d = math.abs(x - px) + math.abs(y - py)})
            end
        end
    end
    table.sort(found, function(p, q) return p.d < q.d end)
    local out = {}
    for i = 1, math.min(12, #found) do out[i] = found[i].x .. "," .. found[i].y end
    log("findstairs " .. #found .. ": " .. table.concat(out, " "))
end

-- Tests only: upstairs rooms near the player ("findupper [reach] [floor]"): one free square
-- per room, with the room's size, nearest first, for scenes with a height difference.
function commands.findupper(a)
    local reach, z, player = tonumber(a[1]) or 60, tonumber(a[2]) or 1, getPlayer()
    local px, py = math.floor(player:getX()), math.floor(player:getY())
    local rooms, list = {}, {}
    for x = px - reach, px + reach do
        for y = py - reach, py + reach do
            local sq = getCell():getGridSquare(x, y, z)
            local room = sq and sq:getRoom()
            if room and sq:isFree(false) then
                local key = tostring(room)
                local d = math.abs(x - px) + math.abs(y - py)
                local r = rooms[key]
                if not r then
                    r = {name = room:getName(), x = x, y = y, d = d, size = 0}
                    rooms[key] = r
                    table.insert(list, r)
                end
                r.size = r.size + 1
                if d < r.d then r.x, r.y, r.d = x, y, d end
            end
        end
    end
    table.sort(list, function(p, q) return p.d < q.d end)
    local out = {}
    for i = 1, math.min(12, #list) do
        local r = list[i]
        out[i] = r.name .. "@" .. r.x .. "," .. r.y .. "(" .. r.size .. ")"
    end
    log("findupper z" .. z .. " " .. #list .. ": " .. table.concat(out, " "))
end

-- Tests only: indoor squares near the player, with their room's name, nearest rooms first.
function commands.findroom(a)
    local reach, player = tonumber(a[1]) or 40, getPlayer()
    local px, py = math.floor(player:getX()), math.floor(player:getY())
    local rooms, out = {}, {}
    for x = px - reach, px + reach do
        for y = py - reach, py + reach do
            local sq = getCell():getGridSquare(x, y, 0)
            local room = sq and sq:getRoom()
            if room and sq:isFree(false) then
                local name = room:getName()
                local d = math.abs(x - px) + math.abs(y - py)
                local key = tostring(room)
                if not rooms[key] or rooms[key].d > d then
                    rooms[key] = {name = name, x = x, y = y, d = d,
                                  size = room:getSquares() and room:getSquares():size() or 0}
                end
            end
        end
    end
    local list = {}
    for _, r in pairs(rooms) do table.insert(list, r) end
    table.sort(list, function(p, q) return p.d < q.d end)
    for i = 1, math.min(10, #list) do
        local r = list[i]
        out[i] = r.name .. "@" .. r.x .. "," .. r.y .. "(" .. r.size .. ")"
    end
    log("findroom " .. #list .. ": " .. table.concat(out, " "))
end

-- Tests only: her wounds healed and health full, so each scene starts the same.
function commands.restore(a)
    if npc then
        npc:getBodyDamage():RestoreToFullHealth()
        log("restore: her health " .. tostring(npc:getHealth()))
    end
end

-- "zombiesat x y [count] [floor]"; the floor defaults to the player's.
function commands.zombiesat(a)
    return addZombiesInOutfit(tonumber(a[1]), tonumber(a[2]), tonumber(a[4]) or math.floor(getPlayer():getZ()),
        tonumber(a[3]) or 1, "Naked", 0)
end

-- Any test teleport makes the player god first: hopping towns with god mode off got the author's test
-- character killed (2026-11-08). Only "god 0" turns it off again.
local function protectPlayer()
    local player = getPlayer()
    if player and not player:isGodMod() then
        NpcBody.protectForTests(player, true)
        log("teleport: player made god for the test")
    end
end

-- Tests only: the player and her together to a spot, "tpboth x y [floor]"; she lands a tile east.
local function place(who, x, y, z)
    who:setX(x)
    who:setY(y)
    who:setZ(z)
    who:setLastX(x)
    who:setLastY(y)
    who:setLastZ(z)
    who:setCurrent(getCell():getGridSquare(math.floor(x), math.floor(y), math.floor(z)))
end

function commands.tpboth(a)
    protectPlayer()
    local x, y, z = tonumber(a[1]) + 0.5, tonumber(a[2]) + 0.5, tonumber(a[3]) or 0
    place(getPlayer(), x, y, z)
    if npc then
        npc:getPathFindBehavior2():cancel()
        npc:setPath2(nil)
        place(npc, x + 1, y, z)
        npc:unstick()   -- beside him may be a chair: no walk starts from inside furniture
    end
    log("tpboth " .. x .. "," .. y .. "," .. z)
end

-- Tests only: zombies that stand where they are, for a group that has stopped coming.
local idle = {}
function commands.idleat(a)
    local list = commands.zombiesat(a)
    for i = 0, (list and list:size() or 0) - 1 do
        local zombie = list:get(i)
        zombie:setUseless(true)
        table.insert(idle, zombie)
    end
    log("idleat: " .. #idle .. " standing still")
end

-- Tests only: lets the still zombies move again.
function commands.wake(a)
    for _, zombie in ipairs(idle) do
        if not zombie:isDead() then zombie:setUseless(false) end
    end
    log("wake: " .. #idle)
    idle = {}
end

-- Tests only: a zombie on the ground at a spot. A crawler, because a knocked-down
-- zombie gets straight back up.
function commands.downat(a)
    local list = commands.zombiesat(a)
    for i = 0, (list and list:size() or 0) - 1 do
        local zombie = list:get(i)
        zombie:setBecomeCrawler(true)
        zombie:knockDown(true)
    end
    log("downat: " .. (list and list:size() or 0))
end

-- Lists doors, windows, fences and wall-blocked square pairs near the player,
-- so a test can pick real spots instead of guessing coordinates.
function commands.scan(a)
    local reach = tonumber(a[1]) or 30
    local cell, player = getCell(), getPlayer()
    local px, py, z = math.floor(player:getX()), math.floor(player:getY()), math.floor(player:getZ())
    local out = {"player " .. px .. " " .. py .. " " .. z}
    local pairsFound = 0
    for x = px - reach, px + reach do
        for y = py - reach, py + reach do
            local square = cell:getGridSquare(x, y, z)
            if square then
                local objects = square:getObjects()
                for i = 0, objects:size() - 1 do
                    local object = objects:get(i)
                    if instanceof(object, "IsoDoor") then
                        out[#out + 1] = "door " .. x .. " " .. y .. " north=" .. tostring(object:getNorth())
                            .. " open=" .. tostring(object:IsOpen()) .. " locked=" .. tostring(object:isLocked())
                    elseif instanceof(object, "IsoWindow") then
                        out[#out + 1] = "window " .. x .. " " .. y .. " open=" .. tostring(object:IsOpen())
                    end
                end
                if square:getHoppable(true) or square:getHoppable(false) then
                    out[#out + 1] = "fence " .. x .. " " .. y
                end
                if square:isSolid() or square:isSolidTrans() then
                    out[#out + 1] = "solid " .. x .. " " .. y .. " indoors=" .. tostring(square:getRoom() ~= nil)
                end
                local far = cell:getGridSquare(x + 5, y, z)
                if pairsFound < 40 and far and square:isFree(false) and far:isFree(false)
                    and not square:isCouldSee(0) and not far:isCouldSee(0)
                    and tostring(LosUtil.lineClear(cell, x, y, z, x + 5, y, z, false)) == "Blocked" then
                    pairsFound = pairsFound + 1
                    out[#out + 1] = "blocked " .. x .. " " .. y .. " to " .. (x + 5) .. " " .. y
                        .. " indoors=" .. tostring(square:getRoom() ~= nil) .. "/" .. tostring(far:getRoom() ~= nil)
                end
            end
        end
    end
    local writer = getFileWriter("llmnpc/scan.txt", true, false)
    for _, text in ipairs(out) do writer:write(text .. "\n") end
    writer:close()
    log("scan wrote " .. #out .. " lines")
end

-- Locks the door on a square, to test what she does when a path dead-ends.
function commands.lock(a)
    local square = getCell():getGridSquare(tonumber(a[1]), tonumber(a[2]), math.floor(getPlayer():getZ()))
    local objects = square:getObjects()
    for i = 0, objects:size() - 1 do
        local object = objects:get(i)
        if instanceof(object, "IsoDoor") then
            if object:IsOpen() then object:ToggleDoor(getPlayer()) end
            object:setLocked(true)
            object:setLockedByKey(true)
            log("locked door, open=" .. tostring(object:IsOpen()))
        end
    end
end

-- Every player-class body within reach, to spot lost or duplicated NPCs after a
-- load. Walks squares because Lua cannot read the cell's object set.
function commands.who(a)
    local reach = tonumber(a[1]) or 60
    local cell, player = getCell(), getPlayer()
    local px, py, z = math.floor(player:getX()), math.floor(player:getY()), math.floor(player:getZ())
    local found = 0
    for x = px - reach, px + reach do
        for y = py - reach, py + reach do
            local square = cell:getGridSquare(x, y, z)
            local list = square and square:getMovingObjects()
            for i = 0, (list and list:size() or 0) - 1 do
                local object = list:get(i)
                if instanceof(object, "IsoPlayer") and not instanceof(object, "IsoAnimal") then
                    found = found + 1
                    log(string.format("body %s at %.1f,%.1f real=%s", tostring(object:getClass()), object:getX(),
                        object:getY(), tostring(object == getSpecificPlayer(0))))
                end
            end
        end
    end
    log("who: " .. found .. " bodies")
end

-- Removes zombies near the player, for tests that should not end in a fight.
function commands.clearzombies(a)
    local reach = tonumber(a[1]) or 100
    local list = getCell():getZombieList()
    local removed = 0
    for i = list:size() - 1, 0, -1 do
        local zombie = list:get(i)
        if zombie:DistTo(getPlayer()) <= reach then
            zombie:removeFromWorld()
            zombie:removeFromSquare()
            removed = removed + 1
        end
    end
    log("clearzombies removed " .. removed)
end

-- Takes hold of the bridge's body, which this file cannot otherwise reach.
function commands.grab(a)
    local reach = tonumber(a[1]) or 40
    local cell, player = getCell(), getPlayer()
    local px, py, z = math.floor(player:getX()), math.floor(player:getY()), math.floor(player:getZ())
    for x = px - reach, px + reach do
        for y = py - reach, py + reach do
            local square = cell:getGridSquare(x, y, z)
            local list = square and square:getMovingObjects()
            for i = 0, (list and list:size() or 0) - 1 do
                if instanceof(list:get(i), "NpcBody") then npc = list:get(i) end
            end
        end
    end
    log("grab: " .. tostring(npc))
end

-- Tests only: removes every corpse within reach of the player on floors 0-3 ("clearcorpses [reach]").
function commands.clearcorpses(a)
    local reach, player, removed = tonumber(a[1]) or 80, getPlayer(), 0
    local px, py = math.floor(player:getX()), math.floor(player:getY())
    for z = 0, 3 do
        for x = px - reach, px + reach do
            for y = py - reach, py + reach do
                local sq = getCell():getGridSquare(x, y, z)
                local bodies = sq and sq:getDeadBodys()
                if bodies then
                    for i = bodies:size() - 1, 0, -1 do
                        local body = bodies:get(i)
                        local ok = pcall(function() sq:removeCorpse(body, false) end)
                        if not ok then pcall(function() body:removeFromWorld(); body:removeFromSquare() end) end
                        removed = removed + 1
                    end
                end
            end
        end
    end
    log("clearcorpses removed " .. removed)
end

-- Tests only: where the engine thinks she is, for pathing that fails after a load.
-- Tests only: everything on the squares around her, by the game's own names, to compare with
-- what the brain is told ("census [reach]"). One line per kind of object: count, nearest, names.
function commands.census(a)
    local reach = tonumber(a[1]) or 12
    local who = npc or getPlayer()
    local cell = getCell()
    local hx, hy, z = math.floor(who:getX()), math.floor(who:getY()), math.floor(who:getZ())
    local found, order = {}, {}
    local function add(key, gap, detail)
        local entry = found[key]
        if not entry then
            entry = {count = 0, nearest = 999, details = {}}
            found[key] = entry
            order[#order + 1] = key
        end
        entry.count = entry.count + 1
        entry.nearest = math.min(entry.nearest, gap)
        if detail and detail ~= "" and #entry.details < 4 and not entry.details[detail] then
            entry.details[detail] = true
            entry.details[#entry.details + 1] = detail
        end
    end
    for x = hx - reach, hx + reach do
        for y = hy - reach, hy + reach do
            local square = cell:getGridSquare(x, y, z)
            if square then
                local gap = math.floor(math.sqrt((x - hx) ^ 2 + (y - hy) ^ 2) + 0.5)
                local objects = square:getObjects()
                for i = 0, objects:size() - 1 do
                    local object = objects:get(i)
                    local class = tostring(object:getClass():getSimpleName())
                    local sprite = object:getSprite()
                    local name = sprite and sprite:getName() or ""
                    local props = sprite and sprite:getProperties()
                    local custom = props and props:get("CustomName") or ""
                    local group = props and props:get("GroupName") or ""
                    local tileset = name:gsub("_%d+$", "")
                    local key
                    if custom ~= "" then
                        key = class .. " | " .. (group ~= "" and (group .. " ") or "") .. custom
                    else
                        key = class .. " | " .. tileset
                    end
                    add(key, gap, name)
                end
                local still = square:getStaticMovingObjects()
                for i = 0, still:size() - 1 do
                    add("moving | " .. tostring(still:get(i):getClass():getSimpleName()), gap, "")
                end
            end
        end
    end
    local writer = getFileWriter("llmnpc/census.txt", true, false)
    writer:write("at " .. hx .. " " .. hy .. " " .. z .. " reach " .. reach .. "\n")
    for _, key in ipairs(order) do
        local entry = found[key]
        local details = {}
        for i = 1, #entry.details do details[i] = entry.details[i] end
        writer:write(string.format("%4d  nearest %2d  %s  [%s]\n", entry.count, entry.nearest, key,
            table.concat(details, " ")))
    end
    writer:close()
    log("census wrote " .. #order .. " kinds")
end

-- Tests only: an item on the floor, "dropitem Base.Bandage x y [count]".
function commands.dropitem(a)
    local square = getCell():getGridSquare(tonumber(a[2]), tonumber(a[3]), math.floor(getPlayer():getZ()))
    if not square then log("dropitem: no square") return end
    for _ = 1, tonumber(a[4]) or 1 do square:AddWorldInventoryItem(a[1], 0.5, 0.5, 0) end
    log("dropitem " .. a[1] .. " at " .. a[2] .. "," .. a[3])
end

-- Tests only: an animal, as the debug menu adds one, "animal doe x y" (first breed of that type).
function commands.animal(a)
    local def = AnimalDefinitions.getDef(a[1])
    if not def then log("animal: no type " .. tostring(a[1])) return end
    local breed = def:getBreeds():get(0)
    local animal = addAnimal(getCell(), tonumber(a[2]), tonumber(a[3]), math.floor(getPlayer():getZ()), a[1], breed, false)
    animal:addToWorld()
    log("animal " .. a[1] .. " at " .. a[2] .. "," .. a[3])
end

-- Tests only: the nearest water square to the player among the loaded ones, "findwater 150".
function commands.findwater(a)
    local reach = tonumber(a[1]) or 150
    local cell, player = getCell(), getPlayer()
    local px, py = math.floor(player:getX()), math.floor(player:getY())
    local best, bx, by, count = 1e9, nil, nil, 0
    for x = px - reach, px + reach, 2 do
        for y = py - reach, py + reach, 2 do
            local square = cell:getGridSquare(x, y, 0)
            if square and square:isWaterSquare() then
                count = count + 1
                local gap = (x - px) ^ 2 + (y - py) ^ 2
                if gap < best then best, bx, by = gap, x, y end
            end
        end
    end
    log("findwater: " .. count .. " sampled water squares, nearest " .. tostring(bx) .. "," .. tostring(by))
end

-- Tests only: a world sound as a gunshot or alarm makes, "noise x y radius".
function commands.noise(a)
    local z = math.floor(getPlayer():getZ())
    getWorldSoundManager():addSound(nil, tonumber(a[1]), tonumber(a[2]), z, tonumber(a[3]) or 100, tonumber(a[3]) or 100)
    log("noise at " .. a[1] .. "," .. a[2] .. " radius " .. tostring(a[3]))
end

-- Tests only: her (and with "healnpc all" the player too) back to full health, no infection, and
-- not hungry, thirsty or tired, as the debug menu's full heal does. Logs her wounds first.
function commands.healnpc(a)
    local who = { npc }
    if a[1] == "all" then who[#who + 1] = getPlayer() end
    for _, body in ipairs(who) do
        if body then
            local damage = body:getBodyDamage()
            local parts = damage:getBodyParts()
            for i = 0, parts:size() - 1 do
                local part = parts:get(i)
                if part:HasInjury() or part:bandaged() then
                    log(string.format("healnpc before: %s bite=%s scratch=%s cut=%s deep=%s bleeding=%s bandaged=%s glass=%s bullet=%s fracture=%s",
                        tostring(part:getType()), tostring(part:bitten()), tostring(part:scratched()), tostring(part:isCut()),
                        tostring(part:deepWounded()), tostring(part:bleeding()), tostring(part:bandaged()),
                        tostring(part:haveGlass()), tostring(part:haveBullet()), tostring(part:getFractureTime() > 0)))
                end
            end
            log("healnpc before: health " .. tostring(damage:getOverallBodyHealth()) .. " infected " .. tostring(damage:IsInfected()))
            damage:RestoreToFullHealth()
            damage:setInfected(false)
            body:getStats():resetStats()
            log("healnpc after: health " .. tostring(damage:getOverallBodyHealth()))
        end
    end
end

-- Tests only: what she carries, "bag".
function commands.bag()
    if npc then log("bag: " .. npc:carrying() .. " | holding " .. npc:holding()) end
end

-- Tests only: every item in containers and on the ground near the player, by category
-- ("itemcensus 12"). Unexplored containers are filled first, as walking past them would.
function commands.itemcensus(a)
    local reach = tonumber(a[1]) or 12
    local player = getPlayer()
    local cell = getCell()
    local hx, hy, z = math.floor(player:getX()), math.floor(player:getY()), math.floor(player:getZ())
    local rows = {}
    local function add(where, item)
        rows[#rows + 1] = table.concat({where, tostring(item:getDisplayCategory()), tostring(item:getCategory()),
            tostring(item:getClass():getSimpleName()), item:getFullType(), item:getDisplayName(),
            string.format("%.2f", item:getActualWeight())}, " | ")
    end
    for x = hx - reach, hx + reach do
        for y = hy - reach, hy + reach do
            local square = cell:getGridSquare(x, y, z)
            if square then
                local objects = square:getObjects()
                for i = 0, objects:size() - 1 do
                    local object = objects:get(i)
                    for c = 0, object:getContainerCount() - 1 do
                        local box = object:getContainerByIndex(c)
                        if not box:isExplored() then
                            pcall(ItemPickerJava.fillContainer, box, player)
                            box:setExplored(true)
                        end
                        local items = box:getItems()
                        for k = 0, items:size() - 1 do add("box " .. box:getType(), items:get(k)) end
                    end
                end
                local ground = square:getWorldObjects()
                for i = 0, ground:size() - 1 do add("ground", ground:get(i):getItem()) end
            end
        end
    end
    local writer = getFileWriter("llmnpc/itemcensus.txt", true, false)
    writer:write(table.concat(rows, "\n") .. "\n")
    writer:close()
    log("itemcensus wrote " .. #rows .. " items")
end

-- Tests only: what the game says about the player's view of a square ("seeat x y").
function commands.seeat(a)
    local square = getCell():getGridSquare(tonumber(a[1]), tonumber(a[2]), math.floor(getPlayer():getZ()))
    local index = getPlayer():getPlayerNum()
    if not square then log("seeat: no square") return end
    log(string.format("seeat %s,%s player %d: couldSee=%s canSee=%s seen=%s darkMulti=%s", a[1], a[2], index,
        tostring(square:isCouldSee(index)), tostring(square:isCanSee(index)), tostring(square:isSeen(index)),
        tostring(square:getDarkMulti(index))))
end

function commands.posinfo()
    if not npc then return end
    local sq = npc:getCurrentSquare()
    local listed = sq and sq:getMovingObjects():contains(npc)
    log(string.format("posinfo: pos=%.2f,%.2f,%.2f last=%.2f,%.2f,%.2f square=%s listed=%s state=%s "
            .. "inCellList=%s chunk=%s",
        npc:getX(), npc:getY(), npc:getZ(), npc:getLastX(), npc:getLastY(), npc:getLastZ(),
        sq and (sq:getX() .. "," .. sq:getY() .. "," .. sq:getZ()) or "nil", tostring(listed),
        tostring(npc:getCurrentStateName()), tostring(getCell():getObjectList():contains(npc)),
        tostring(sq and sq:getChunk() ~= nil)))
end

-- Tests only: what state her body is in (after a death, what killed her).
-- "setneeds <hunger> <thirst> <fatigue>" (0 to 1, "-" keeps one): to test her eating, drinking, sleeping.
function commands.setneeds(a)
    local stats = npc:getStats()
    local names = {"HUNGER", "THIRST", "FATIGUE"}
    for i, name in ipairs(names) do
        local v = tonumber(a[i])
        if v then stats:set(CharacterStat[name], v) end
    end
end

-- "give <full type> [n]": into her bag ("Base.Crisps 2", "Base.WaterBottle").
function commands.give(a)
    for _ = 1, tonumber(a[2]) or 1 do npc:getInventory():AddItem(a[1]) end
end

-- "giveplayer <full type>": into the player's bag; a radio is switched on (to test talking by walkie-talkie).
function commands.giveplayer(a)
    local item = getPlayer():getInventory():AddItem(a[1])
    local data = item and item.getDeviceData and item:getDeviceData() or nil
    if data then data:setIsTurnedOn(true) end
    log("giveplayer " .. tostring(a[1]) .. " radio=" .. tostring(data ~= nil)
        .. (data and (" power=" .. tostring(data:getPower()) .. " range=" .. tostring(data:getTransmitRange())) or ""))
end

-- "modstab": the options screen's state, and the Mods tab added by hand (to debug the settings page).
function commands.modstab()
    local screen = MainScreen.instance and MainScreen.instance.mainOptions
    log("modstab: data=" .. tostring(#PZAPI.ModOptions.Data) .. " screen=" .. tostring(screen ~= nil)
        .. " same=" .. tostring(screen == MainOptions.instance)
        .. " hooked=" .. tostring(screen and screen.toUI == MainOptions.toUI))
    if screen then
        local ok, err = pcall(function() screen:addModOptionsPanel() end)
        log("modstab: added=" .. tostring(ok) .. " " .. tostring(err))
    end
end

function commands.vitals()
    if not npc then return end
    local stats, body = npc:getStats(), npc:getBodyDamage()
    local out = {"dead=" .. tostring(npc:isDead()), "health=" .. tostring(try(function() return npc:getHealth() end)),
        "overall=" .. tostring(try(function() return body:getOverallBodyHealth() end)),
        "infected=" .. tostring(try(function() return body:IsInfected() end)),
        "load=" .. tostring(npc:getInventory():getCapacityWeight()) .. "/" .. tostring(npc:getMaxWeight())}
    for _, name in ipairs({"HUNGER", "THIRST", "FATIGUE", "ENDURANCE", "PAIN", "PANIC", "STRESS", "SICKNESS", "TEMPERATURE"}) do
        out[#out + 1] = name .. "=" .. tostring(try(function() return stats:get(CharacterStat[name]) end))
    end
    local parts = body:getBodyParts()
    for i = 0, parts:size() - 1 do
        local p = parts:get(i)
        if p:getHealth() < 100 or p:bleeding() or p:bitten() or p:scratched() or p:deepWounded() then
            out[#out + 1] = string.format("%s hp=%.0f bleed=%s bite=%s scratch=%s deep=%s",
                tostring(p:getType()), p:getHealth(), tostring(p:bleeding()), tostring(p:bitten()),
                tostring(p:scratched()), tostring(p:deepWounded()))
        end
    end
    log("vitals: " .. table.concat(out, " | "))
end

-- A bite for heal tests. "her" or "me", then a body part such as Neck.
function commands.bite(a)
    local who = a[1] == "me" and getPlayer() or npc
    local index = BodyPartType.ToIndex(BodyPartType.FromString(a[2] or "Hand_L"))
    who:getBodyDamage():SetBitten(index, true)
    log("bite on " .. tostring(a[1]) .. " " .. tostring(a[2]))
end

-- Test helpers for the player: god mode, and invisible to zombies.
-- Forced, because without a debug role the plain setters switch the cheat off.
-- Ghost mode also makes zombies drop the player as a target, so tests see only her.
function commands.god(a)
    local on = a[1] ~= "0"
    local player = getPlayer()
    NpcBody.protectForTests(player, on)
    log("god " .. tostring(on) .. ": god=" .. tostring(player:isGodMod()) .. " ghost=" .. tostring(player:isGhostMode()))
end
function commands.invisible(a) getPlayer():setInvisible(a[1] ~= "0") end

-- Moves the player, so a follow test can start on open ground.
function commands.tp(a)
    protectPlayer()
    local player, x, y = getPlayer(), tonumber(a[1]) + 0.5, tonumber(a[2]) + 0.5
    player:setX(x)
    player:setY(y)
    player:setLastX(x)
    player:setLastY(y)
    player:setCurrent(getCell():getGridSquare(math.floor(x), math.floor(y), math.floor(player:getZ())))
end

-- Makes zombies near the player notice them, as if they had been spotted. For
-- recorded fights, so freshly spawned zombies do not stand idle.
function commands.alert(a)
    local reach, player, count = tonumber(a[1]) or 20, getPlayer(), 0
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do
        local zombie = list:get(i)
        if zombie:DistTo(player) <= reach then
            zombie:spotted(player, true)
            count = count + 1
        end
    end
    log("alert: " .. count .. " zombies now after the player")
end

-- Gives the player a weapon in both hands, for recorded fights.
function commands.weapon(a)
    local player = getPlayer()
    local item = player:getInventory():AddItem(a[1] or "Base.BaseballBat")
    player:setPrimaryHandItem(item)
    if item:isTwoHandWeapon() then player:setSecondaryHandItem(item) end
    log("weapon " .. tostring(item:getFullType()))
end

-- Combat recorder: how the player fights, to model her tactics on.
-- Samples about ten times a second plus every attack event, into llmnpc/rec_<name>.txt.
local REC_RADIUS = 15
local REC_TICKS = 6
local recording, recLines, recName, recStart, recFlushAt = false, {}, nil, 0, 0

local function now() return getTimestampMs() - recStart end

local function rec(text)
    if recording then recLines[#recLines + 1] = now() .. " " .. text end
end

local function recFlush()
    if not recName or #recLines == 0 then return end
    local writer = getFileWriter("llmnpc/rec_" .. recName .. ".txt", true, true)
    writer:write(table.concat(recLines, "\n") .. "\n")
    writer:close()
    recLines = {}
end

local function num(v) return string.format("%.2f", v) end
local function flag(b) return b and 1 or 0 end

local function zombieTag(zombie)
    return tostring(zombie):match("ID:(%d+)") or tostring(zombie):match("@(%x+)") or "?"
end

local function recTerrain()
    local cell, player = getCell(), getPlayer()
    local px, py, z = math.floor(player:getX()), math.floor(player:getY()), math.floor(player:getZ())
    rec("TERRAIN centre " .. px .. " " .. py .. " " .. z .. " radius " .. REC_RADIUS)
    for x = px - REC_RADIUS, px + REC_RADIUS do
        for y = py - REC_RADIUS, py + REC_RADIUS do
            local sq = cell:getGridSquare(x, y, z)
            if sq then
                local east, south = cell:getGridSquare(x + 1, y, z), cell:getGridSquare(x, y + 1, z)
                local code = ""
                if sq:isSolid() or sq:isSolidTrans() then code = code .. "X" end
                if east and sq:isBlockedTo(east) then code = code .. (sq:getHoppableTo(east) and "e" or "E") end
                if south and sq:isBlockedTo(south) then code = code .. (sq:getHoppableTo(south) and "s" or "S") end
                if sq:getRoom() then code = code .. "R" end
                if code ~= "" and code ~= "R" then rec("M " .. x .. " " .. y .. " " .. code) end
            end
        end
    end
end

local function recSample()
    local p = getPlayer()
    local dir = p:getForwardDirection()
    local endurance = try(function() return p:getStats():get(CharacterStat.ENDURANCE) end)
    rec(string.format("P %s %s dir %s %s state %s run %d sprint %d aim %d attack %d shove %d floor %d hp %s end %s",
        num(p:getX()), num(p:getY()), num(dir:getX()), num(dir:getY()), tostring(p:getCurrentStateName()),
        flag(p:isRunning()), flag(p:isSprinting()), flag(p:isAiming()), flag(p:isAttackStarted()),
        flag(p:isDoShove()), flag(p:isAimAtFloor()), num(p:getBodyDamage():getOverallBodyHealth()),
        tostring(endurance)))
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do
        local zombie = list:get(i)
        local gap = zombie:DistTo(p)
        if gap <= REC_RADIUS and not zombie:isDead() then
            rec(string.format("Z %s %s %s gap %s state %s prone %d crawl %d stagger %d attack %d onme %d hp %s",
                zombieTag(zombie), num(zombie:getX()), num(zombie:getY()), num(gap),
                tostring(zombie:getCurrentStateName()), flag(zombie:isProne()), flag(zombie:isCrawling()),
                flag(zombie:isStaggerBack()), flag(zombie:isAttacking()), flag(zombie:getTarget() == p),
                num(zombie:getHealth())))
        end
    end
end

local function onRecTick()
    if not recording then return end
    if ticks % REC_TICKS == 0 then try(recSample) end
    if getTimestampMs() >= recFlushAt then
        recFlushAt = getTimestampMs() + 1000
        try(recFlush)
    end
end

local function onSwing(character, weapon)
    if character == getPlayer() then
        rec("EV swing " .. tostring(weapon and weapon:getFullType()) .. " shove " .. flag(character:isDoShove())
            .. " floor " .. flag(character:isAimAtFloor()))
    end
end

local function onHit(attacker, target, weapon, damage)
    if attacker == getPlayer() and instanceof(target, "IsoZombie") then
        rec("EV hit " .. zombieTag(target) .. " dmg " .. num(damage or 0) .. " hp " .. num(target:getHealth())
            .. " gap " .. num(target:DistTo(attacker)))
    end
end

local function onZombieDead(zombie)
    if recording then rec("EV dead " .. zombieTag(zombie) .. " gap " .. num(zombie:DistTo(getPlayer()))) end
end

local function onPlayerDamage(character, kind, amount)
    if character == getPlayer() then rec("EV hurt " .. tostring(kind) .. " " .. num(amount or 0)) end
end

function commands.record(a)
    if a[1] == "start" then
        recFlush()
        recName = a[2] or "fight"
        local player = getPlayer()
        NpcBody.protectForTests(player, false)   -- a real fight: clear any saved test cheats
        log("record: invisible=" .. tostring(player:isInvisible()) .. " god=" .. tostring(player:isGodMod()))
        recStart, recLines, recording = getTimestampMs(), {}, true
        rec("START " .. recName)
        try(recTerrain)
        log("recording " .. recName)
    else
        rec("STOP")
        recording = false
        try(recFlush)
        log("recording stopped")
    end
end

function commands.despawn()
    if not npc then log("despawn: not holding her (grab first)") return end
    npc:halt()
    npc:removeFromWorld()
    npc:removeFromSquare()
    npc = nil
end

local function readCommands()
    local reader = getFileReader(CMD_FILE, false)
    if not reader then return end
    local line = reader:readLine()
    while line do
        local words = {}
        for word in string.gmatch(line, "%S+") do words[#words + 1] = word end
        local number = tonumber(words[1])
        if number and number > lastCmd then
            lastCmd = number
            local name = words[2]
            table.remove(words, 1)
            table.remove(words, 1)
            local handler = commands[name]
            if handler and (not npc or npc:isDead()) and name ~= "spawn" then
                pcall(commands.grab, {})   -- find her first: commands about her did nothing before
            end
            if handler then
                local ok, err = pcall(handler, words)
                log("cmd " .. number .. " " .. tostring(name) .. " ok=" .. tostring(ok) .. " " .. tostring(err or ""))
            else
                log("cmd " .. number .. " ignored: " .. tostring(name))
            end
        end
        line = reader:readLine()
    end
    reader:close()
end

local function zombieLine()
    local list = getCell():getZombieList()
    local atNpc, atPlayer, nearest, seeing = 0, 0, 999, 0
    for i = 0, list:size() - 1 do
        local zombie = list:get(i)
        local target = zombie:getTarget()
        if target == npc then
            atNpc = atNpc + 1
            if zombie:isTargetVisible() then seeing = seeing + 1 end
        end
        if target == getPlayer() then atPlayer = atPlayer + 1 end
        if npc then
            local gap = zombie:DistTo(npc)
            if gap < nearest then nearest = gap end
        end
    end
    local square = npc and npc:getCurrentSquare()
    local inPlayerView = square and square:isCouldSee(0)
    return "zombies=" .. list:size() .. " onNpc=" .. atNpc .. " seeing=" .. seeing .. " onPlayer=" .. atPlayer
        .. string.format(" nearest=%.1f", nearest) .. " inPlayerView=" .. tostring(inPlayerView)
end

local function writeReport()
    local real = getSpecificPlayer(0)
    if not npc or not real then return end   -- no player between his death and the next character
    local p = getPlayer()
    local who = "instance=" .. (p == npc and "NPC" or "player") .. " real0="
        .. string.format("%.1f/%s", real:getBodyDamage():getOverallBodyHealth(), tostring(real:isDead()))
        .. " camera=" .. (getCameraCharacter and tostring(getCameraCharacter() == npc) or "?")
        .. " localNpc=" .. tostring(npc:isLocalPlayer())
    local line = string.format("t=%d npc=(%.2f,%.2f,%.0f) player=(%.2f,%.2f) state=%s action=%s %s hp=%s dead=%s %s " .. who,
        ticks, npc:getX(), npc:getY(), npc:getZ(), real:getX(), real:getY(),
        tostring(try(function() return npc:getCurrentStateName() end)),
        tostring(try(function() return npc:getActionStateName() end)),
        tostring(try(function() return npc:status() end)),
        tostring(try(function() return string.format("%.1f", npc:getBodyDamage():getOverallBodyHealth()) end)),
        tostring(npc:isDead()), tostring(try(zombieLine)))
    reportLines[#reportLines + 1] = line
    while #reportLines > 400 do table.remove(reportLines, 1) end
    local writer = getFileWriter(REPORT_FILE, true, false)
    for _, text in ipairs(reportLines) do writer:write(text .. "\n") end
    writer:close()
end

local function onTick()
    ticks = ticks + 1
    if ticks % POLL_TICKS == 0 then try(readCommands) end
    if ticks % REPORT_TICKS == 0 then try(writeReport) end
end

local function describe(character)
    return tostring(character) .. " isNpcBody=" .. tostring(character == npc)
        .. " isReal=" .. tostring(character == getSpecificPlayer(0))
        .. " dead=" .. tostring(character:isDead())
end

Events.OnPlayerDeath.Add(function(character) log("EVENT OnPlayerDeath: " .. describe(character)) end)
Events.OnCharacterDeath.Add(function(character)
    if instanceof(character, "IsoPlayer") then log("EVENT OnCharacterDeath: " .. describe(character)) end
end)

Events.OnGameStart.Add(function()
    -- The test driver is for developers only (2026-12-22, before release): it reads commands, any Lua among
    -- them, from a file four times a second and writes a report as often. Off unless "Job test menu
    -- (developers)" is ticked in the options; nothing in the mod itself needs it.
    if not (LLMNPC_Options and LLMNPC_Options.testsNow and LLMNPC_Options.testsNow()) then
        log("spike off (developer option not ticked)")
        return
    end
    local writer = getFileWriter(CMD_FILE, true, false)  -- nothing from an earlier session runs
    if not writer then log("spike off: the command file cannot be cleared") return end
    writer:close()
    log("spike loaded")
    Events.OnTick.Add(onTick)
    Events.OnTick.Add(onRecTick)
    Events.OnWeaponSwing.Add(onSwing)
    Events.OnWeaponHitCharacter.Add(onHit)
    Events.OnZombieDead.Add(onZombieDead)
    Events.OnPlayerGetDamage.Add(onPlayerDamage)
end)
