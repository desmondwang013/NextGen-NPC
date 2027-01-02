-- The start: her rescue (split from the bridge, 2026-12-11).
require "LLMNPC_Bridge"

local L = LLMNPC_Link
local function her() return L.npc() end

-- The game loop (Phase 5; the start redone with the author, 2026-11-28). A new game's Amy does not start beside the player:
-- she is shut in a house with a herd of the dead swarming it. The house is hand-picked (LLMNPC_Sites: a few per town,
-- away from where players build bases): the nearest one to him that he has never been in and is not standing by.
-- The house is marked on his map, its alarms and its neighbours' are off. The herd is fixed (count and spots in her
-- front yard), deaf to every noise until she comes out (NpcSite.leash), walked back to its spots when it strays, and
-- set again after a load; it cannot get in (thumps do nothing, the doors are kept whole, the dead pass her by).
-- If he came close (the herd went for him, or she called) and then stays away a day, the herd is gone, she got out
-- alone, and next time she tells him so: she comes along only for something she wants (Story.WANT). Her chat stays locked until she sees him (or hears his shout): then she shouts to him for
-- help and the chat opens. Once he has cut down two or three of the herd she unlocks the nearest door and fights
-- beside him. With the herd gone and both safe, the choice window: she asks his name, then whether she may come
-- along. Yes: she is with him for good. No: she waits about (sleeps at night, defends herself, no hunger or thirst,
-- the dead pass her by) until he asks her along (right-click, or in chat). Older saves, where she already walks with
-- him, count as recruited. When he dies and comes back as a new character she waits (at home if a home was named,
-- else where he died) and greets him with a line of her own.
-- (2026-11-30) Nothing about her start moves while he is away (PRESENT_TILES): with him there and her yard empty
-- of the dead she comes out on her own. Until she joins him she is hurt but never goes down. His death during it is
-- not walking away: his next character is the same person to her, greeted by what she saw (BACK_SHOUT, ASK_NAME_BACK).
LLMNPC_Story = LLMNPC_Story or {}
local Story = LLMNPC_Story

-- The real player, never her. Once he is dead the engine's getPlayer() is her (the last player it updated):
-- 2026-11-30, a real death at her house, and the story took her for him (called to herself, came out to fight).
function Story.him()
    return LLMNPC_Base.player()
end
Story.HERD = 10               -- the herd, unless the house's own entry says otherwise
Story.HERD_REACH = 6          -- they stand within this walk of the front door
Story.YARD_TILES = 3          -- (the old spots round the walls, when a house has no door to the street)
Story.YARD_FIGHT_TILES = 8
Story.KILLS_MIN, Story.KILLS_MAX = 2, 3
-- He is "there" for the event this close (2026-11-30: 40-50 tiles, guns reach far). Away from this, nothing
-- about her start moves: the herd is held, the house sealed, her needs paused.
Story.PRESENT_TILES = 50
Story.KILL_NEAR_TILES = Story.PRESENT_TILES   -- one of the herd falls with him this close: it counts as his doing
Story.RESCUE_XP = 300         -- his reward once her herd is cleared, before the game's multipliers (75 at level 0)
Story.SEE_TILES = 30          -- she sees him this far, through a window
Story.NEAR_TILES = 10         -- or just knows he is there, this close
Story.KEEP_MS = 3000          -- the herd is walked back to its spots this often
Story.SETTLE_TILES = Story.PRESENT_TILES   -- he is this near and the yard loaded: the herd is checked (set again) ...
Story.SETTLE_MS = 3000        -- ... after this long, for the game to bring its own zombies back first
Story.STRAY_TILES = 3         -- a zombie this far off its spot, with no one to chase, is walked back
Story.NOT_BY_TILES = 50       -- never a house he is standing this close to when the story starts
Story.ALARM_TILES = 40        -- house alarms off this far round hers
Story.CLEAR_MS = 4000         -- her yard empty of the dead this long, with him there: she is safe and comes out
Story.AWAY_TILES = 60         -- once he has been close: further than this ...
Story.AWAY_HOURS = 24         -- ... for this many game hours and she got out on her own
Story.LEFT_SEE_TILES = 12     -- he comes back this close: she tells him what she thinks of that
Story.SAFE_TILES = 10         -- no dead this close to either of them coming for them, for the choice ...
Story.CLOSE_TILES = 4         -- ... and none at all this close
Story.SAFE_MS = 4000
Story.SHOUT_AGAIN_MS = 45000
Story.MARK_AFTER_MS = 20000
Story.JUMP_TILES = 60         -- moved this far between two looks: he was put somewhere else, he did not travel
Story.JUMP_HOURS = 3          -- her house is picked again after such a move only this long after it was first picked
Story.RESCUE_POINTS = 100
Story.GREET_TILES = 8
Story.WAIT_SLEEP_FROM, Story.WAIT_SLEEP_TO = 23, 7
-- Skeleton lines (to be refined with her background and voice).
Story.SHOUT_LINES = {
    "Hey! HEY! Over here! I'm stuck in here, they're all over the damn house!",
    "You out there! Kill a few of them and I'll come out, I swear. Please!",
}
Story.GREETING = "Oh, you came back! But... do you look a bit different?"
-- He died at her house and came back (2026-11-30): the same person to her. Still shut in, she sees him again:
Story.BACK_SHOUT = "Hey! HEY! You're alive?! I saw you go down out there! They're still all over the house!"
-- Left with the herd (2026-11-28: she says so, salty, then comes along only for something she wants).
Story.LEFT_LINE = "Oh, look who it is. There was a whole crowd of them on my porch and you just... left. Cool. I handled it. Don't expect a thank-you."
-- What she wants for coming along (2026-11-29: earrings, any pair; she puts them on in place of her own):
-- any of these item types, or any type starting with one of the prefixes, and how she asks.
Story.WANT = {
    types = {},
    prefixes = { "Base.TinnedBeans", "Base.CannedChili", "Base.CannedCorn" },
    wear = false,
    what = "a can of food",
    ask = "Come with you? After that? ...Fine. Bring me something to eat first. A can of anything. Then we'll talk.",
    again = "Food. A can. You remember, right?",
    got = "...Huh. You actually brought some. Okay. Okay, fine, I'm coming.",
}

-- She puts on what he brought her, in place of whatever she wore in her ears (kept in her things).
function Story.wearPrice(item)
    if not her() or not item or not item.getBodyLocation or not item:getBodyLocation() then return end
    local worn = her():getWornItems()
    local off = {}
    for i = 0, worn:size() - 1 do
        local entry = worn:get(i)
        if string.find(string.lower(tostring(entry:getLocation())), "ear", 1, true) then off[#off + 1] = entry:getItem() end
    end
    for _, it in ipairs(off) do her():removeWornItem(it) end
    her():setWornItem(item:getBodyLocation(), item)
    triggerEvent("OnClothingUpdated", her())
    L.log("story: she put on " .. item:getFullType() .. " (" .. #off .. " taken off)")
end

-- The item is what she asked for, and she is still waiting for it.
function Story.wanted(item)
    if not item or not L.saved().wants or Story.phase() ~= "waiting" then return false end
    local kind = item:getFullType()
    for _, t in ipairs(Story.WANT.types) do if t == kind then return true end end
    for _, p in ipairs(Story.WANT.prefixes) do if kind:sub(1, #p) == p then return true end end
    return false
end

local storyStartedAt = nil
local eventZombies = {}     -- the herd spawned for her start (this session; found again after a load)
local lastLure, safeSince, lastShout = 0, nil, 0

function Story.recruited()
    return L.saved().recruited ~= false
end

-- The game's timed action he is in (looting, reading, crafting ...), "" when he is free or only walking: she warns
-- him of a zombie close by only then (2026-11-29).
Story.WALKS = { ISWalkToTimedAction = true, ISPathFindAction = true }
function Story.hisWork(player)
    local ok, kind = pcall(function()
        local queue = ISTimedActionQueue.getTimedActionQueue(player)
        local current = queue and queue.queue and queue.queue[1]
        local t = current and tostring(current.Type or "") or ""
        if t == "" or Story.WALKS[t] then return "" end
        return (t:gsub("[^%w_]", ""))
    end)
    return ok and kind or ""
end

-- Her chat opens the first time she calls to him; older saves and any recruited Amy count as met.
function Story.met()
    local record = L.saved()
    return record.recruited ~= false or record.met == true
end

-- "trapped", "called", "fighting", "choice", "waiting", or "" once she is with him.
function Story.phase()
    local record = L.saved()
    if record.recruited ~= false then return "" end
    return record.phase or "trapped"
end

-- Follow and walk with him: once with him, or out fighting beside him.
function Story.mayFollow()
    local p = Story.phase()
    return p == "" or p == "fighting"
end

-- Fight and flee: not while shut in the house.
function Story.mayFight()
    local p = Story.phase()
    return p ~= "trapped" and p ~= "called"
end

-- The story's latest moment, for her brain: this session only. Kept in the save, every load told her again that
-- he had just come back looking different (2026-11-28).
local storyNow = ""
local function storyEvent(kind)
    local record = L.saved()
    record.storyN = (record.storyN or 0) + 1
    record.story = record.storyN .. ":" .. kind
    storyNow = record.story
    L.log("story: " .. kind)
end

local function loaded(x, y, z)
    return getCell():getGridSquare(math.floor(x), math.floor(y), math.floor(z)) ~= nil
end

-- A new game: choose her house, or fall back to the old start beside him when the map has none.
-- The nearest hand-picked house (LLMNPC_Sites) he has never been in and is not standing by; "" if none is left.
function Story.chooseListed(px, py)
    if not LLMNPC_Sites then return "", nil end
    local order = {}
    for _, site in ipairs(LLMNPC_Sites) do
        order[#order + 1] = { site = site, gap = math.sqrt((site.x - px) ^ 2 + (site.y - py) ^ 2) }
    end
    table.sort(order, function(a, b) return a.gap < b.gap end)
    for _, o in ipairs(order) do
        local site = o.site
        local ok, been = pcall(NpcSite.visited, site.x, site.y, site.z or 0)
        if o.gap >= Story.NOT_BY_TILES and ok and not been then
            return site.x .. "," .. site.y .. "," .. (site.z or 0), site
        end
    end
    return "", nil
end

-- The pack's own lines for her start (pack.story), over the defaults above. Before Story.start, at every load.
function Story.applyPack()
    local own = LLMNPC_Packs and LLMNPC_Packs.current().story
    if type(own) == "table" then for k, v in pairs(own) do Story[k] = v end end
    -- Her scripted lines in the game's language (WANT.what stays: her brain reads it).
    for _, k in ipairs({ "GREETING", "BACK_SHOUT", "LEFT_LINE", "ASK_NAME", "ASK_JOIN", "ASK_NAME_BACK", "ASK_NAME_ALONE",
        "ASK_JOIN_ALONE", "ASK_AGAIN" }) do Story[k] = LLMNPC_T(Story[k]) end
    for i, line in ipairs(Story.SHOUT_LINES) do Story.SHOUT_LINES[i] = LLMNPC_T(line) end
    for _, k in ipairs({ "ask", "again", "got" }) do Story.WANT[k] = LLMNPC_T(Story.WANT[k]) end
end

function Story.start()
    local record = L.saved()
    if record.forename or record.site or record.recruited ~= nil then return end
    local player = Story.him()
    local spot, listed = Story.chooseListed(player:getX(), player:getY())
    if spot == "" then spot = NpcSite.choose(player:getX(), player:getY()) end
    local x, y, z = spot:match("^(%-?%d+),(%-?%d+),(%-?%d+)$")
    if not x then
        record.recruited = true
        L.log("story: no house for her near the start; she starts beside him")
        return
    end
    record.site = { x = tonumber(x), y = tonumber(y), z = tonumber(z) }
    record.area = listed and listed.area or nil
    record.herdSize = listed and listed.herd or Story.HERD
    pcall(NpcSite.silenceAround, record.site.x, record.site.y, Story.ALARM_TILES)
    record.recruited = false
    record.phase = "trapped"
    record.killsNeeded = Story.KILLS_MIN + ZombRand(Story.KILLS_MAX - Story.KILLS_MIN + 1)
    record.eventKills = 0
    record.pickedHours = getGameTime():getWorldAgeHours()
    L.log("story: she waits at " .. spot .. (listed and (" (" .. listed.area .. ")") or " (no listed house left: one chosen at random)"))
end

local function markMap(x, y)
    local ok, err = pcall(function()
        if not ISWorldMap_instance then
            ISWorldMap_instance = ISWorldMap:new(0, 0, getCore():getScreenWidth(), getCore():getScreenHeight())
            ISWorldMap_instance:initialise()
            ISWorldMap_instance:instantiate()
            ISWorldMap_instance.character = Story.him()
            ISWorldMap_instance.playerNum = 0
            ISWorldMap_instance.symbolsUI.character = Story.him()
            ISWorldMap_instance.symbolsUI.playerNum = 0
            ISWorldMap_instance:initDataAndStyle()
        end
        ISWorldMap_instance.character = Story.him()          -- after a death: his next character
        ISWorldMap_instance.symbolsUI.character = Story.him()
        local api = ISWorldMap_instance.mapAPI:getSymbolsAPIv2()
        -- marked already (the map keeps its symbols across his characters): not twice
        local there = false
        pcall(function()
            for i = 0, api:getSymbolCount() - 1 do
                local sym = api:getSymbolByIndex(i)
                if math.abs(sym:getWorldX() - x) < 2 and math.abs(sym:getWorldY() - y) < 2 then there = true end
            end
        end)
        if there then return end
        local symbol = api:addTexture("Exclamation", x, y)
        symbol:setRGBA(0.85, 0.1, 0.1, 1.0)
        symbol:setAnchor(0.5, 0.5)
        symbol:setScale(ISMap.SCALE * 2)
    end)
    if not ok then L.log("story: map mark failed: " .. tostring(err)) end
end

-- The mark on his map taken off again (her house was picked anew).
local function unmarkMap(x, y)
    pcall(function()
        if not ISWorldMap_instance then return end
        local api = ISWorldMap_instance.mapAPI:getSymbolsAPIv2()
        for i = api:getSymbolCount() - 1, 0, -1 do
            local sym = api:getSymbolByIndex(i)
            if math.abs(sym:getWorldX() - x) < 2 and math.abs(sym:getWorldY() - y) < 2 then api:removeSymbolByIndex(i) end
        end
    end)
end

-- A mod that lets him choose where to begin moves him after the game has started (reported 2026-12-28: "she starts
-- in March Ridge every time, wherever I spawn"): her house had been picked from where the game first put him. While
-- nothing of her start stands yet (no herd, no body), a jump no one could walk or drive picks the house again from
-- where he is now.
local lastSeenAt = nil
function Story.pickedAgain(record, player)
    local px, py = player:getX(), player:getY()
    local was = lastSeenAt
    lastSeenAt = { x = px, y = py }
    if not was or record.herdSet or record.forename or not record.site then return false end
    if math.sqrt((px - was.x) ^ 2 + (py - was.y) ^ 2) < Story.JUMP_TILES then return false end
    -- pickedHours: when the house was picked (a save from before this rule has none, and keeps its house)
    if not record.pickedHours or getGameTime():getWorldAgeHours() - record.pickedHours > Story.JUMP_HOURS then return false end
    local spot, listed = Story.chooseListed(px, py)
    local x, y, z = spot:match("^(%-?%d+),(%-?%d+),(%-?%d+)$")
    if not x or not listed then return false end
    x, y, z = tonumber(x), tonumber(y), tonumber(z)
    local old = record.site
    if old.x == x and old.y == y then return false end
    if record.marked then unmarkMap(old.x, old.y) end
    record.site = { x = x, y = y, z = z }
    record.area = listed.area
    record.herdSize = listed.herd or Story.HERD
    record.marked = nil
    pcall(NpcSite.silenceAround, x, y, Story.ALARM_TILES)
    L.log("story: he was moved " .. math.floor(math.sqrt((px - was.x) ^ 2 + (py - was.y) ^ 2)) .. " tiles at the start; she waits at "
        .. spot .. " (" .. listed.area .. ") instead of " .. old.x .. "," .. old.y .. "," .. old.z)
    return true
end

-- No radio call (2026-11-28: her chat opens only when she first calls to him): the house is marked on his map.
local function markHouse()
    local record = L.saved()
    local him = Story.him()
    if not him or him:isDead() then return end
    markMap(record.site.x, record.site.y)
    him:setHaloNote(record.area and LLMNPC_T("A crowd of the dead is gathering round a house in %1. It's marked on your map.", record.area)
        or LLMNPC_T("A crowd of the dead is gathering round a house. It's marked on your map."), 255, 220, 120, 600)
    record.marked = true
    L.log("story: house marked on the map")
end

local function isEventZombie(z)
    if not z then return false end
    for _, e in ipairs(eventZombies) do if e == z then return true end end
    return false
end

-- The herd still standing in the world: the ones spawned for her start (a zombie whose ground was unloaded is gone from
-- the cell's list, even if the object still says where it stood).
local function eventAlive()
    local inWorld = {}
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do inWorld[list:get(i)] = true end
    local alive = {}
    for _, z in ipairs(eventZombies) do
        if z and inWorld[z] and not z:isDead() and z:getCurrentSquare() then alive[#alive + 1] = z end
    end
    eventZombies = alive
    return #alive
end

-- Her yard as a box (the house and YARD_FIGHT_TILES round it): x1, y1, x2, y2.
function Story.yardBox()
    local s = L.saved().site
    local ok, rule = pcall(NpcSite.yardRule, s.x, s.y, s.z, Story.YARD_FIGHT_TILES)
    local x1, y1, x2, y2 = tostring(ok and rule or ""):match("(%-?%d+):(%-?%d+):(%-?%d+):(%-?%d+)")
    if not x1 then return s.x - 15, s.y - 15, s.x + 15, s.y + 15 end
    return tonumber(x1), tonumber(y1), tonumber(x2), tonumber(y2)
end

-- Every zombie in her yard taken away (the herd from before a load, or strays come to it): how many.
function Story.clearYard()
    local x1, y1, x2, y2 = Story.yardBox()
    local list = getCell():getZombieList()
    local n = 0
    for i = list:size() - 1, 0, -1 do
        local z = list:get(i)
        -- never his own risen body: it carries his gear (2026-11-30, a real death at her house: it was cleared too)
        if z:getX() >= x1 and z:getX() <= x2 and z:getY() >= y1 and z:getY() <= y2 and not LLMNPC_Others.is(z)
            and not z:isReanimatedPlayer() then
            z:removeFromWorld()
            z:removeFromSquare()
            n = n + 1
        end
    end
    return n
end

-- The herd onto its spots in her front yard, deaf until she comes out.
function Story.spawnHerd(count)
    local s = L.saved().site
    local spots = ""
    pcall(function() spots = NpcSite.herdSpots(s.x, s.y, s.z, count, Story.HERD_REACH) end)
    for zx, zy in spots:gmatch("(%-?%d+),(%-?%d+);") do
        pcall(function()
            local made = addZombiesInOutfit(tonumber(zx), tonumber(zy), 0, 1, nil, 50)
            for i = 0, made:size() - 1 do
                local zombie = made:get(i)
                zombie:getModData().llmnpcHerd = true
                zombie:getModData().llmnpcSpot = { x = tonumber(zx) + 0.5, y = tonumber(zy) + 0.5 }
                NpcSite.leash(zombie)
                eventZombies[#eventZombies + 1] = zombie
            end
        end)
    end
    return #eventZombies
end

-- The game turns zombies far from him into its background population and brings them back, as zombies of its own,
-- when he comes near again; a load does the same. So once he is near (and the ground has settled a moment): any of
-- her herd missing from the world, the yard is cleared and the herd that was left set again on its spots. After she
-- got out on her own, the yard is cleared once that way, then her door opens.

local function findHerdAgain()
    local record = L.saved()
    if not record.herdSet or not record.site then return end
    local s = record.site
    local player = Story.him()
    local gap = math.sqrt((player:getX() - s.x) ^ 2 + (player:getY() - s.y) ^ 2)
    local p = record.phase or "trapped"
    local trapped = p == "trapped" or p == "called"
    local due = record.purgeYard or (trapped and (record.herdLeft or 0) > eventAlive())
    if not due or gap > Story.SETTLE_TILES or not NpcSite.buildingLoaded(s.x, s.y, s.z) then
        Story.settleSince = nil
        return
    end
    Story.settleSince = Story.settleSince or getTimestampMs()
    if getTimestampMs() - Story.settleSince < Story.SETTLE_MS then return end
    Story.settleSince = nil
    local cleared = Story.clearYard()
    if record.purgeYard then
        record.purgeYard = nil
        L.log("story: her old herd cleared from the yard (" .. cleared .. ")")
        return
    end
    for _, z in ipairs(eventZombies) do
        if z and not z:isDead() then z:removeFromWorld() z:removeFromSquare() end
    end
    eventZombies = {}
    Story.spawnHerd(record.herdLeft)
    L.log("story: herd set again (" .. cleared .. " cleared from the yard, " .. #eventZombies .. " set)")
end

-- Into her house once it is loaded: her room, outside doors locked, the herd round it.
local function spawnAtSite()
    local record = L.saved()
    local s = record.site
    if not NpcSite.buildingLoaded(s.x, s.y, s.z) then return false end   -- doors too, or they stay unlocked
    local free = NpcSite.freeSpot(s.x, s.y, s.z)
    local x, y, z = free:match("^(%-?%d+),(%-?%d+),(%-?%d+)$")
    if not x then return false end
    L.spawnBody(L.name(), tonumber(x), tonumber(y), tonumber(z))
    if not her() then return false end
    record.forename = L.name()
    record.origin = { x = her():getX(), y = her():getY(), z = her():getZ() }
    her():halt()
    her():setUnseen(true)
    if not record.herdSet then
        NpcSite.lockOutside(s.x, s.y, s.z)
        pcall(NpcSite.silenceAround, s.x, s.y, Story.ALARM_TILES)
        Story.clearYard()
        Story.spawnHerd(record.herdSize or Story.HERD)
        record.herdLeft = #eventZombies
        record.herdSet = true
        record.trapSet = true
        L.log("story: trap set, a herd of " .. #eventZombies .. " about the house")
    end
    return true
end

-- The herd kept on its spots in her yard: deaf, so nothing draws them off but him; one that strayed with no one to
-- chase is walked back. The doors are mended as they go.
local function keepHerd()
    local record = L.saved()
    local now = getTimestampMs()
    if now - lastLure < Story.KEEP_MS then return end
    lastLure = now
    local s = record.site
    pcall(function() NpcSite.mendDoors(s.x, s.y, s.z) end)
    local player = Story.him()
    for _, z in ipairs(eventZombies) do
        if z and not z:isDead() and z:getCurrentSquare() then
            local spot = z:getModData().llmnpcSpot
            local target = z:getTarget()
            if target == player then record.drawn = true end
            if spot and target == nil and math.abs(z:getX() - spot.x) + math.abs(z:getY() - spot.y) > Story.STRAY_TILES then
                z:pathToLocationF(spot.x, spot.y, 0)
            end
        end
    end
end

local function openChat()
    if LLMNPC_Chat and LLMNPC_Chat.open then pcall(LLMNPC_Chat.open, nil, true) end
end

-- She sees him (or hears his shout): she shouts for help; her chat opens.
local function callOut(line, kind)
    local record = L.saved()
    record.met = true
    record.phase = "called"
    record.drawn = true
    lastShout = getTimestampMs()
    her():shout(line, false)   -- no noise: the herd stays round the house, not at her window
    L.addHistory("her", line, false)
    L.addUnread()
    openChat()
    storyEvent(kind or "called")
    if not record.calledNotice then
        record.calledNotice = true
        Story.calledNotice()
        -- the view eases over to her house and back, so he sees where the shout came from (2026-12-09)
        if NpcCamera then pcall(NpcCamera.glance, her():getX(), her():getY(), her():getZ(), 1.5) end
    end
end

-- Out the door to fight beside him; kind "safe": her yard is clear and she comes out on her own.
local function comeOut(kind)
    local record = L.saved()
    local player = Story.him()
    local s = record.site
    local door = ""
    pcall(function() door = NpcSite.openDoorNear(s.x, s.y, s.z, player:getX(), player:getY()) end)
    pcall(NpcSite.unseal)
    pcall(NpcSite.unleashAll)
    record.phase = "fighting"
    record.met = true
    her():setUnseen(false)
    her():setShutIn(false)
    -- the herd round her yard only, not every zombie in the street (2026-11-28)
    pcall(function() her():setRules(NpcSite.yardRule(s.x, s.y, s.z, Story.YARD_FIGHT_TILES)) end)
    her():fight()
    storyEvent(kind or "out")
    L.log("story: she came out" .. (kind == "safe" and " on her own, the yard clear" or " to fight") .. " (door " .. tostring(door) .. ")")
end

function Story.onZombieDead(zombie)
    local record = L.saved()
    if record.recruited ~= false or not record.site then return end
    if not isEventZombie(zombie) and not zombie:getModData().llmnpcHerd then return end
    record.herdLeft = math.max(0, (record.herdLeft or 1) - 1)
    local p = record.phase or "trapped"
    if p ~= "trapped" and p ~= "called" then return end
    -- Any of the herd falling while he is alive and close counts, whoever struck the blow (2026-11-29: only one
    -- of his herd's deaths named him as the killer, the rest were his companion's or went unnamed, and she never came
    -- out). One that died after him does not bring her out to a dead man.
    local player = Story.him()
    if not player or player:isDead() then return end
    local gap = math.sqrt((zombie:getX() - player:getX()) ^ 2 + (zombie:getY() - player:getY()) ^ 2)
    if gap > Story.KILL_NEAR_TILES then return end
    record.eventKills = (record.eventKills or 0) + 1
    record.drawn = true
    L.log("story: " .. record.eventKills .. " of her herd down, with him " .. math.floor(gap) .. " tiles off")
    if record.eventKills >= (record.killsNeeded or 2) and her() then
        if p == "trapped" then callOut(Story.SHOUT_LINES[1]) end
        comeOut()
    end
end

-- A zombie close to who that matters: after him or her within SAFE_TILES, or any within CLOSE_TILES.
function Story.threatNear(who)
    local player = Story.him()
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do
        local z = list:get(i)
        if not z:isDead() and not LLMNPC_Others.is(z) and z:getZ() == who:getZ() then
            local d = math.max(math.abs(z:getX() - who:getX()), math.abs(z:getY() - who:getY()))
            if d <= Story.CLOSE_TILES then return true end
            if d <= Story.SAFE_TILES then
                local target = z:getTarget()
                if target ~= nil and (target == player or target == her()) then return true end
            end
        end
    end
    return false
end

-- Turned down: she keeps about where she is, needs nothing, sleeps at night, and the dead pass her by.
local function waitAbout()
    her():setUnseen(true)
    if L.ticks() % 120 == 0 then her():needNothing() end
    if L.ticks() % 600 == 0 then
        local hour = getGameTime():getHour()
        local night = hour >= Story.WAIT_SLEEP_FROM or hour < Story.WAIT_SLEEP_TO
        her():sleepOnSchedule(night)
    end
end

-- The choice window, step by step (LLMNPC_Choice): his name, then whether she comes along. A character pack may give
-- its own (pack.story: any of the lines and WANT here, Story.applyPack).
Story.ASK_NAME = "Hey, you fought bravely. Appreciate it. What's your name?"
Story.ASK_JOIN = "Well, it's rare to see anyone else still breathing out here. I reckon I'd be dead back there if you hadn't shown up. So... mind if I tag along? Two of us stand a better chance than one."
Story.ASK_NAME_BACK = "Hey... you're alive? You went down out there, I thought that was it. ...Thanks for coming back for me. What's your name?"
Story.ASK_NAME_ALONE = "Hey. You're the first living person I've seen in a while. The dead finally cleared off and I got myself out. What's your name?"
Story.ASK_JOIN_ALONE = "Well, it's rare to see anyone else still breathing out here. So... mind if I tag along? Two of us stand a better chance than one."
Story.ASK_AGAIN = "Changed your mind? ...Fine. You want me along or not?"

local function openChoice(fromWaiting)
    if not LLMNPC_Choice then return end
    if fromWaiting then
        LLMNPC_Choice.ask(Story.ASK_AGAIN, "smile", {
            { text = LLMNPC_T("Come with me."), pick = function() Story.join() end },
            { text = LLMNPC_T("Never mind."), pick = function() end },
        })
        return
    end
    -- Her lines by what happened (2026-11-30): he fought for her, he went down out there and came back, or the
    -- dead cleared off and she got out on her own with him nearby.
    local record = L.saved()
    local fought = (record.eventKills or 0) > 0
    local askName = record.diedOut and Story.ASK_NAME_BACK or (fought and Story.ASK_NAME or Story.ASK_NAME_ALONE)
    record.saidName = true
    local askJoin = (fought or record.diedOut) and Story.ASK_JOIN or Story.ASK_JOIN_ALONE
    LLMNPC_Choice.askName(askName, "smile", function(name)
        Story.named(name)
    end, function()
        LLMNPC_Choice.ask(askJoin, "smile", {
            { text = LLMNPC_T("Yes. Come with me."), pick = function() Story.join() end },
            { text = LLMNPC_T("No. You're on your own."), pick = function() Story.decline() end },
        })
    end)
end

-- He knows her name once she has said it: when she asks his, or once she is with him. Until then she is "a
-- survivor" in every text he reads (2026-12-16).
function Story.nameKnown()
    local record = L.saved()
    return record.recruited ~= false or record.saidName == true
end

function Story.named(name)
    local record = L.saved()
    name = tostring(name or ""):gsub("^%s+", ""):gsub("%s+$", "")
    if name == "" then return end
    record.calledName = name
    L.addHistory("player", name, false)
    storyEvent("named")
end

-- paid: she came for what she asked for (her brain heard that already: no "he said yes").
function Story.join(paid)
    local record = L.saved()
    if record.recruited ~= false then return end
    record.recruited = true
    record.met = true
    record.phase = nil
    if her() then
        her():setNoDown(false)
        her():setUnseen(false)
        local player = Story.him()
        if player then her():followCharacter(player) end
    end
    if LLMNPC_Affinity and LLMNPC_Affinity.add then
        LLMNPC_Affinity.add(Story.RESCUE_POINTS, "came for her when she was trapped", nil)
    end
    -- Her gift (2026-12-16): a walkie-talkie set to hers, handed over as she joins; her brain says so.
    local gift = false
    pcall(function() gift = L.giftRadio and L.giftRadio() or false end)
    record.joinGift = gift and "radio" or nil
    record.joinedHours = getGameTime():getWorldAgeHours()
    if not paid then
        local how = record.diedOut and "died" or ((record.eventKills or 0) > 0 and ("kills" .. record.eventKills) or "alone")
        storyEvent("joined" .. (gift and "+radio" or "") .. "+" .. how)
    end
    L.log("story: she joined him")
    Story.joinedNotice()
end

-- "Amy has joined you" (2026-11-28): what changed, in one line.
-- When she first calls for help (2026-11-29): what is going on and what to do.
function Story.calledNotice()
    if not LLMNPC_Notice then return end
    -- "A survivor": he does not know her, or her name, yet (2026-12-16).
    pcall(LLMNPC_Notice.show, LLMNPC_T("A survivor is trapped"), {
        LLMNPC_T("A survivor is shut in that house with the dead all round it."),
        LLMNPC_T("Kill the zombies round the house and the survivor will come out to fight beside you."),
    })
end

-- Her outline and a marker over her while she calls from the house (2026-11-29: he could not tell which room
-- she was in), until she comes out to him.
Story.OUTLINE = { 0.95, 0.76, 0.55, 1 }
function Story.outline(on)
    if not her() then
        Story.outlined = nil
        if LLMNPC_Marker then pcall(LLMNPC_Marker.set, nil, false) end
        return
    end
    if Story.outlined == on and Story.outlinedBody == her() then return end
    Story.outlined, Story.outlinedBody = on, her()
    -- behind walls the game draws no outline (she is not drawn at all): the marker on the screen shows her there
    if LLMNPC_Marker then pcall(LLMNPC_Marker.set, her(), on) end
    pcall(function()
        local c = Story.OUTLINE
        her():setOutlineHighlightCol(0, c[1], c[2], c[3], c[4])
        her():setOutlineHlBlink(0, false)
        her():setOutlineHlAttached(0, on)
        her():setOutlineHighlight(0, on)
    end)
end

function Story.joinedNotice()
    if not LLMNPC_Notice then return end
    -- the keys as they are bound now, drawn as keys (2026-11-29)
    local keys = LLMNPC_Chat and LLMNPC_Chat.openKeys and LLMNPC_Chat.openKeys() or {}
    for i, k in ipairs(keys) do keys[i] = "{{" .. k .. "}}" end
    local talk = #keys > 0 and table.concat(keys, LLMNPC_T(" or ")) or LLMNPC_T("the chat key (set it in the mod's options)")
    pcall(LLMNPC_Notice.show, LLMNPC_T("%1 has joined you", L.name()), {
        LLMNPC_T("She follows you now, and you can give her things to do."),
        LLMNPC_T("{{Right-click}} her for her status."),
        LLMNPC_T("Talk to her with %1.", talk),
    })
end

function Story.decline()
    local record = L.saved()
    record.phase = "waiting"
    if her() then
        her():halt()
        her():setUnseen(true)
    end
    storyEvent("declined")
end

-- Right-click on her while she waits about: ask her along (left with the herd: she wants her price first).
function Story.askAgain()
    if Story.phase() ~= "waiting" then return end
    local record = L.saved()
    if record.wants then
        LLMNPC_Choice.tell(Story.WANT.again, "neutral")
        return
    end
    openChoice(true)
end

-- He came close, then stayed away a day: the herd is gone, she got out alone (2026-11-28). She waits about;
-- when he is back she tells him what she thinks of that, and comes along only for what she wants.
function Story.leftAlone()
    local record = L.saved()
    local s = record.site
    for _, z in ipairs(eventZombies) do
        if z and not z:isDead() then
            z:removeFromWorld()
            z:removeFromSquare()
        end
    end
    eventZombies = {}
    record.herdLeft = 0
    record.purgeYard = true      -- the herd in the save, should her yard be unloaded now: cleared when it loads
    pcall(NpcSite.unleashAll)
    pcall(NpcSite.unseal)
    -- she got herself out: a door unlocked, the one nearest him (only once her house is loaded; else when it loads)
    record.unlockDue = true
    record.phase = "waiting"
    record.left = true
    record.leftDue = true
    record.wants = Story.WANT.what
    record.awaySince = nil
    if her() then
        her():setShutIn(false)
        her():setRules("")
        her():halt()
    end
    L.log("story: he stayed away; the herd is gone and she got out alone")
end

function Story.watchAway(record, player)
    if not record.drawn or record.left then return end
    local p = record.phase or "trapped"
    if p ~= "trapped" and p ~= "called" then return end
    local s = record.site
    local gap = math.sqrt((player:getX() - s.x) ^ 2 + (player:getY() - s.y) ^ 2)
    local hours = getGameTime():getWorldAgeHours()
    if gap <= Story.AWAY_TILES then
        record.awaySince = nil
    elseif not record.awaySince then
        record.awaySince = hours
    elseif hours - record.awaySince >= Story.AWAY_HOURS then
        Story.leftAlone()
    end
end

-- Back by her after he left her to it: her line, then ask her along or leave.
function Story.tellHimOff(player)
    local record = L.saved()
    if not record.leftDue or not her() or not LLMNPC_Choice then return end
    if her():getZ() ~= player:getZ() or her():DistTo(player) > Story.LEFT_SEE_TILES then return end
    if LLMNPC_Choice.isOpen() then return end
    record.leftDue = nil
    record.met = true
    L.addHistory("her", Story.LEFT_LINE, false)
    storyEvent("left")
    LLMNPC_Choice.ask(Story.LEFT_LINE, "neutral", {
        { text = LLMNPC_T("Ask her to join"), pick = function()
            L.addHistory("her", Story.WANT.ask, false)
            storyEvent("wants")
            LLMNPC_Choice.tell(Story.WANT.ask, "neutral")
        end },
        { text = LLMNPC_T("Leave"), pick = function() end },
    })
end

-- Given to her (a gift, or put in her things) while she waits for her price: the right thing and she comes along,
-- asking his name first if she never got it.
function Story.gotItem(item)
    local record = L.saved()
    if not Story.wanted(item) then return false end
    record.wants = nil
    if Story.WANT.wear then pcall(Story.wearPrice, item) end
    L.addHistory("her", Story.WANT.got, false)
    storyEvent("brought")
    if record.calledName then
        LLMNPC_Choice.tell(Story.WANT.got, "neutral", function() Story.join(true) end)
    else
        LLMNPC_Choice.askName(Story.WANT.got .. LLMNPC_T(" So. What do I call you?"), "neutral", function(name)
            Story.named(name)
        end, function()
            LLMNPC_Choice.close()
            Story.join(true)
        end)
    end
    return true
end

-- Test helper: her start again in this world, as in a new game (her body taken away, a house chosen near him).
-- index: that house of LLMNPC_Sites instead of the nearest. Returns where. Only tests call it.
function Story.testRestart(index)
    local record = L.saved()
    if record.site then pcall(Story.clearYard) end   -- the last test's herd, not left standing next door
    if her() then
        her():halt()
        her():removeFromWorld()
        her():removeFromSquare()
        L.forgetBody()
    end
    for _, k in ipairs({ "forename", "x", "y", "z", "parked", "site", "met", "calledName", "herdSet", "trapSet", "marked",
        "shoutedTwice", "shutOnce", "eventKills", "killsNeeded", "phase", "greet", "origin", "recruited", "history",
        "area", "herdSize", "herdLeft", "saidName", "drawn", "awaySince", "left", "leftDue", "wants", "purgeYard", "unlockDue", "calledNotice", "rescueXp",
        "diedIn", "diedOut", "backSeen", "pickedHours" }) do
        record[k] = nil
    end
    eventZombies = {}
    storyStartedAt = nil
    pcall(NpcSite.unseal)
    pcall(NpcSite.unleashAll)
    if LLMNPC_Choice then LLMNPC_Choice.close() end
    if LLMNPC_Chat and LLMNPC_Chat.instance then LLMNPC_Chat.instance:close() end
    Story.start()
    local listed = index and LLMNPC_Sites and LLMNPC_Sites[index]
    if listed then
        record.site = { x = listed.x, y = listed.y, z = listed.z or 0 }
        record.area = listed.area
        record.herdSize = listed.herd or Story.HERD
        pcall(NpcSite.silenceAround, listed.x, listed.y, Story.ALARM_TILES)
        L.log("story: test start at listed house " .. index)
    end
    return record.site and (record.site.x .. "," .. record.site.y .. "," .. record.site.z) or "none"
end

-- Off the map until her spot loads: when he died and came back elsewhere, she waits there.
local function park(x, y, z)
    local record = L.saved()
    if her() then
        her():halt()
        her():saveCharacter()
        her():removeFromWorld()
        her():removeFromSquare()
        L.forgetBody()
    end
    record.x, record.y, record.z = x, y, z
    record.parked = true
    L.log(string.format("story: she waits at %d,%d,%d", x, y, z))
end

-- Before a spawn: true when the story decides where she is (trapped, or waiting somewhere unloaded).
function Story.spawn()
    local record = L.saved()
    if record.parked then
        if loaded(record.x, record.y, record.z) then
            L.spawnBody(L.name(), math.floor(record.x), math.floor(record.y), math.floor(record.z))
            record.parked = nil
        end
        return true
    end
    if not Story.recruited() and record.site then
        if not her() then spawnAtSite() end
        return true
    end
    return false
end

-- The herd round her house cleared (2026-11-29: some experience for it): once, in the skill of the weapon in his
-- hands (Aiming for a gun), Fitness when his hands are empty. Through the game's own XP, so the sandbox's multipliers
-- apply; shown over his head as the game shows a gain.
function Story.rescueReward(player)
    local record = L.saved()
    if record.rescueXp or not player or player:isDead() then return end
    record.rescueXp = true
    local perk = Perks.Fitness
    pcall(function()
        local w = player:getPrimaryHandItem()
        if not w or not instanceof(w, "HandWeapon") then return end
        if w:isRanged() then perk = Perks.Aiming return end
        local s = w:getScriptItem()
        local cats = { { WeaponCategory.AXE, Perks.Axe }, { WeaponCategory.BLUNT, Perks.Blunt },
            { WeaponCategory.SPEAR, Perks.Spear }, { WeaponCategory.LONG_BLADE, Perks.LongBlade },
            { WeaponCategory.SMALL_BLADE, Perks.SmallBlade }, { WeaponCategory.SMALL_BLUNT, Perks.SmallBlunt } }
        for _, c in ipairs(cats) do
            if s:containsWeaponCategory(c[1]) then perk = c[2] return end
        end
    end)
    -- shown as what he got, after the game's multipliers (150 given came out 37.5 at Long Blunt 0)
    local got = 0
    local ok, err = pcall(function()
        local xp = player:getXp()
        local before = xp:getXP(perk)
        xp:AddXP(perk, Story.RESCUE_XP)
        got = math.floor((xp:getXP(perk) - before) * 10 + 0.5) / 10
        if got > 0 then
            HaloTextHelper.addTextWithArrow(player, perk:getName() .. " +" .. got .. " XP", "[br/]", true,
                HaloTextHelper.getGoodColor())
        end
    end)
    L.log("story: " .. got .. " XP in " .. tostring(perk) .. (ok and "" or (" failed: " .. tostring(err))))
end

-- Her own check that the dead are gone (2026-11-30): a person would not stay hiding with none about. Only while
-- he is there (within PRESENT_TILES, alive), every part of her yard loaded a few seconds (the game has put its own
-- zombies back) and her herd set again if any went missing: away from him the count would read nothing and mean
-- nothing. Any zombie in her yard (not only the herd) keeps her in.
Story.yardCheckAt = 0
function Story.yardLoaded()
    local x1, y1, x2, y2 = Story.yardBox()
    local z = L.saved().site.z or 0
    local cell = getCell()
    for x = x1, x2, 4 do
        for y = y1, y2, 4 do
            if not cell:getGridSquare(x, y, z) then return false end
        end
        if not cell:getGridSquare(x, y2, z) then return false end
    end
    return cell:getGridSquare(x2, y1, z) ~= nil and cell:getGridSquare(x2, y2, z) ~= nil
end

function Story.deadInYard()
    local x1, y1, x2, y2 = Story.yardBox()
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do
        local z = list:get(i)
        if not z:isDead() and not LLMNPC_Others.is(z) and z:getX() >= x1 and z:getX() <= x2 and z:getY() >= y1
            and z:getY() <= y2 then
            return true
        end
    end
    return false
end

function Story.yardClear(record, player)
    local now = getTimestampMs()
    if now < Story.yardCheckAt then return false end
    Story.yardCheckAt = now + 1000
    local s = record.site
    local gap = math.sqrt((player:getX() - s.x) ^ 2 + (player:getY() - s.y) ^ 2)
    local due = (record.herdLeft or 0) > eventAlive()
    if player:isDead() or gap > Story.PRESENT_TILES or due or not Story.yardLoaded() then
        Story.yardLoadedSince, Story.yardClearSince = nil, nil
        return false
    end
    Story.yardLoadedSince = Story.yardLoadedSince or now
    if now - Story.yardLoadedSince < Story.SETTLE_MS or Story.deadInYard() then
        Story.yardClearSince = nil
        return false
    end
    Story.yardClearSince = Story.yardClearSince or now
    return now - Story.yardClearSince >= Story.CLEAR_MS
end

local function trappedTick(record, player)
    local p = record.phase or "trapped"
    her():setNoDown(true)   -- hurt, never down, until she is with him (2026-11-30)
    her():setUnseen(p ~= "fighting")
    her():setShutIn(p == "trapped" or p == "called")
    if p == "trapped" or p == "called" then
        local s = record.site
        -- never out of the house while shut in: back to her room if anything took her out
        if record.origin and not NpcSite.sameBuilding(her():getX(), her():getY(), her():getZ(), s.x, s.y, s.z) then
            local o = record.origin
            her():halt()
            her():setX(o.x) her():setLastX(o.x) her():setY(o.y) her():setLastY(o.y) her():setZ(o.z) her():setLastZ(o.z)
            L.log("story: she was out of the house while shut in; back in her room")
        end
        pcall(NpcSite.seal, s.x, s.y, s.z)   -- the dead cannot break in, however long he takes
        if L.ticks() % 120 == 0 then her():needNothing() end   -- nor hunger or thirst: she meets him as she was
        if not record.shutOnce then          -- doors the map left open, shut at once (then with each lure)
            record.shutOnce = true
            pcall(NpcSite.mendDoors, s.x, s.y, s.z)
        end
        keepHerd()
    elseif p == "fighting" then
        local s = record.site
        pcall(function() her():setRules(NpcSite.yardRule(s.x, s.y, s.z, Story.YARD_FIGHT_TILES)) end)
    end
    local sameFloor = her():getZ() == player:getZ()
    local gap = her():DistTo(player)
    if p == "trapped" then
        local sees = false
        if sameFloor and gap <= Story.SEE_TILES then
            local ok, can = pcall(function() return her():CanSee(player) end)
            sees = (ok and can) or gap <= Story.NEAR_TILES
        end
        local heard = Story.heardShout and gap <= 30
        Story.heardShout = false
        if sees or heard then
            -- he went down out there once and is back: the same person to her (2026-11-30)
            if record.diedIn then
                record.diedIn = nil
                callOut(Story.BACK_SHOUT, "back_in")
            else
                callOut(Story.SHOUT_LINES[1])
            end
        elseif Story.yardClear(record, player) then
            comeOut("safe")
            return
        end
    elseif p == "called" then
        -- Still out there and not fighting: once more, after a while.
        if not record.shoutedTwice and getTimestampMs() - lastShout > Story.SHOUT_AGAIN_MS and gap <= Story.SEE_TILES then
            record.shoutedTwice = true
            lastShout = getTimestampMs()
            her():shout(Story.SHOUT_LINES[2], false)
            L.addHistory("her", Story.SHOUT_LINES[2], false)
        end
        -- He got in to her: she goes out with him. Or her herd is gone, however it went, with him in sight: she comes out.
        if sameFloor and gap <= 5 and NpcSite.sameBuilding(her():getX(), her():getY(), her():getZ(), player:getX(), player:getY(), player:getZ()) then
            comeOut()
        elseif (record.herdLeft or 1) == 0 and eventAlive() == 0 and gap <= Story.PRESENT_TILES and not player:isDead() then
            comeOut()
        elseif Story.yardClear(record, player) then
            comeOut("safe")
        end
    elseif p == "fighting" then
        -- He went down out there and is back (2026-12-14): she reacts the moment she sees him, not only once the
        -- fight is over; she stood and fought on while he ran back to her, as if he were nobody.
        if record.diedOut and not record.backSeen and sameFloor and gap <= Story.SEE_TILES and not player:isDead() then
            local ok, can = pcall(function() return her():CanSee(player) end)
            if (ok and can) or gap <= Story.NEAR_TILES then
                record.backSeen = true
                storyEvent("back_seen")
            end
        end
        -- Her fight at the house goes on while the herd is in her yard (2026-11-29: she came out and stood). Her
        -- fight order has the yard as its area, and with none of them in sight (indoors, behind the walls) it only
        -- stands guard, and before she is with him her brain gives no new order. So each second: one of the herd in
        -- the yard that she can see, fight; none in sight, walk to the nearest of them.
        if getTimestampMs() >= (Story.fightNudgeAt or 0) then
            Story.fightNudgeAt = getTimestampMs() + 1000
            local guarding = her():result() == "guarding"
            if (guarding or not her():inFight()) and not her():fleeingNow() and her():downPhase() == "up" and eventAlive() > 0 then
                local x1, y1, x2, y2 = Story.yardBox()
                local best, bestGap = nil, nil
                for _, z in ipairs(eventZombies) do
                    if x1 and z:getX() >= x1 and z:getX() <= x2 and z:getY() >= y1 and z:getY() <= y2 then
                        local d = her():DistTo(z)
                        if not bestGap or d < bestGap then best, bestGap = z, d end
                    end
                end
                if best then
                    -- Guarding while she sees them means her fight will not go for them (2026-11-30, house 14: she backed
                    -- in through the door and stood guard a minute with the herd bunched outside it): walk at them.
                    local ok, sees = pcall(function() return her():CanSee(best) end)
                    if ok and sees and not guarding then
                        if not her():inFight() then her():fight() end
                    elseif getTimestampMs() >= (Story.fightWalkAt or 0) then
                        Story.fightWalkAt = getTimestampMs() + 3000
                        her():walkTo(best:getX(), best:getY(), best:getZ())
                    end
                end
            end
        end
        -- The herd gone (others further off do not count), both up, no dead close to either of them.
        -- The dead wandering by that have not seen them do not hold it up (2026-11-30, West Point: the herd dead,
        -- strays 5 and 10 tiles off with no one to chase, and she stood guarding with no choice).
        local calm = eventAlive() == 0 and not Story.threatNear(her()) and not Story.threatNear(player)
            and sameFloor and gap <= 15 and her():downPhase() == "up"
        if calm then
            safeSince = safeSince or getTimestampMs()
            if getTimestampMs() - safeSince >= Story.SAFE_MS then
                safeSince = nil
                record.phase = "choice"
                Story.rescueReward(player)
                her():setRules("")
                her():halt()
                her():faceThisObject(player)
                openChoice(false)
                storyEvent("choice")
                if record.diedOut and not record.backSeen then storyEvent("back_out") end
            end
        else
            safeSince = nil
        end
    elseif p == "choice" then
        if LLMNPC_Choice and not LLMNPC_Choice.isOpen() and gap <= 15 then openChoice(false) end
    elseif p == "waiting" then
        waitAbout()
        Story.tellHimOff(player)
    end
end

-- His shout (Q) and his gestures (the emote wheel) reach her (2026-11-28): the shout within its 30 tiles
-- (6 sneaking: the game's own range is not told, so 30), a gesture when she can see him. Before she has met him
-- his shout only makes her call out to him.
Story.gestureNow = ""
local gestureN, wasShouting = 0, false
function Story.gesture(kind)
    local player = Story.him()
    if not her() or not player or her():isDead() then return end
    local gap = her():DistTo(player)
    if kind == "shout" then
        if gap > (player:isSneaking() and 6 or 30) then return end
        if not Story.met() then
            Story.heardShout = true
            return
        end
    else
        if gap > 25 or math.floor(her():getZ()) ~= math.floor(player:getZ()) then return end
        local ok, sees = pcall(function() return her():CanSee(player) end)
        if not (ok and sees) and gap > 6 then return end
        if not Story.met() then return end
    end
    gestureN = gestureN + 1
    Story.gestureNow = gestureN .. ":" .. kind
    L.log("story: he " .. kind .. " (gesture)")
end

function Story.watchShout(player)
    local shouting = NpcBody.isShouting(player)
    if shouting and not wasShouting then pcall(Story.gesture, "shout") end
    wasShouting = shouting
end

function Story.hookEmotes()
    if not ISEmoteRadialMenu or ISEmoteRadialMenu.llmnpcHooked then return end
    local original = ISEmoteRadialMenu.emote
    ISEmoteRadialMenu.emote = function(self, emote)
        original(self, emote)
        if self.character == Story.him() and emote ~= "shout" then pcall(Story.gesture, emote) end
    end
    ISEmoteRadialMenu.llmnpcHooked = true
end

function Story.tick()
    local record = L.saved()
    local player = Story.him()
    if not player or player:isDead() then return end
    storyStartedAt = storyStartedAt or getTimestampMs()
    if not Story.recruited() and record.site then
        Story.pickedAgain(record, player)
        if not record.marked and getTimestampMs() - storyStartedAt > Story.MARK_AFTER_MS then markHouse() end
        Story.watchAway(record, player)
        findHerdAgain()
        if record.unlockDue and not record.purgeYard and NpcSite.buildingLoaded(record.site.x, record.site.y, record.site.z) then
            record.unlockDue = nil
            local s = record.site
            pcall(NpcSite.openDoorNear, s.x, s.y, s.z, player:getX(), player:getY())
        end
        if not her() then
            Story.outline(false)
            spawnAtSite()
        else
            Story.outline(record.phase == "called")
            trappedTick(record, player)
        end
        return
    end
    Story.outline(false)
    if her() and her():noDown() then her():setNoDown(false) end
    if record.parked then
        Story.spawn()
        return
    end
    if record.greet and her() and her():getZ() == player:getZ() and her():DistTo(player) <= Story.GREET_TILES then
        record.greet = nil
        her():addLineChatElement(Story.GREETING)
        L.addHistory("her", Story.GREETING, false)
        storyEvent("respawn")
    end
end

function Story.onPlayerDeath(character)
    if character == her() or not instanceof(character, "IsoPlayer") then return end
    local record = L.saved()
    record.playerDied = { x = character:getX(), y = character:getY(), z = character:getZ() }
    if her() then her():halt() end
    L.log("story: the player died")
    -- During her start (2026-11-30): his next character is the same person to her, and his death is not walking
    -- away. The away clock starts again only once the next one has come close; she greets him by what she saw.
    if record.recruited == false and record.site then
        local p = record.phase or "trapped"
        record.awaySince = nil
        record.drawn = nil
        record.marked = nil          -- the map mark and its note again, for the next one
        record.calledNotice = nil
        if p == "called" then
            record.phase = "trapped"  -- shut in still: she calls again when she sees him, glad he is alive
            record.shoutedTwice = nil
            record.diedIn = true
        elseif p == "fighting" or p == "choice" then
            record.diedOut = true     -- she fights on alone; the choice waits for him
            record.backSeen = nil
            if p == "choice" then
                record.phase = "fighting"
                if LLMNPC_Choice then LLMNPC_Choice.close() end
            end
        end
        L.log("story: he died during her start (" .. p .. ")")
    end
end

-- A new character in the same world: she waits at home (if one was named), else where he died.
-- Each character of his carries an id she knew him by: a death the world never saved (the game closed before
-- the next save, 2026-11-26) still shows as a new character, with no id or another one.
function Story.onCreatePlayer(_, player)
    if player == her() or player:getPlayerNum() ~= 0 then return end
    local record = L.saved()
    local md = player:getModData()
    local newChar = record.playerId ~= nil and md.llmnpcPlayerId ~= record.playerId
    if not md.llmnpcPlayerId then md.llmnpcPlayerId = tostring(getTimestampMs()) .. "-" .. tostring(ZombRand(1000000)) end
    record.playerId = md.llmnpcPlayerId
    if not record.playerDied and not newChar then return end
    local died = record.playerDied
    record.playerDied = nil
    if not Story.recruited() then return end
    local spot = BrainLink and BrainLink.homeSpot and BrainLink.homeSpot() or ""
    local hx, hy, hz = spot:match("^([%-%d%.]+),([%-%d%.]+),([%-%d%.]+)$")
    if hx then
        park(math.floor(tonumber(hx)), math.floor(tonumber(hy)), math.floor(tonumber(hz)))
    elseif died then
        park(math.floor(died.x), math.floor(died.y), math.floor(died.z))
    end
    if not died then L.log("story: a new character she never saw die") end
    record.calledName = nil
    record.greet = true
end

function Story.state()
    local record = L.saved()
    local phase = Story.phase()
    if phase == "waiting" and record.wants then phase = "wants:" .. record.wants end
    return "recruited=" .. (Story.recruited() and 1 or 0), "story=" .. storyNow, "phase=" .. phase,
        "gesture=" .. (Story.gestureNow or "")
end

