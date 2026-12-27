-- Connects the brain to the NPC body. All files are under Zomboid/Lua/llmnpc/:
--   in.txt     "<number> <command> ..." lines from the brain
--   state.txt  key=value observations, ending in end=1 so a partial read shows
--   chat.txt   "<number> <hex text>" lines the player typed, press T to open
-- She is not saved by the game: her spot lives in mod data, the rest of her character
-- in llmnpc_character.bin in the save's folder (NpcBody.saveCharacter).

local IN_FILE = "llmnpc/in.txt"
local STATE_FILE = "llmnpc/state.txt"
local CHAT_FILE = "llmnpc/chat.txt"
local POLL_TICKS = 6
local STATE_TICKS = 12
local SAVE_KEY = "LLMNPC"
local NAME = "Survivor"  -- her name: her pack's (herName), then her card's once her brain is started (BrainLink.npcName)
local function herName()
    NAME = LLMNPC_Packs and LLMNPC_Packs.current().name or NAME
    return NAME
end
local OUTFIT = "Survivalist"
local WEAPON = "Base.BaseballBat"
local BANDAGES = 4
local SPAWN_GAP = 2

local npc = nil
-- What happened, as the game saw it (declared here: writeState below reads it).
local happened = { kills = {}, care = {}, count = 0 }
local HAPPENED_KEEP = 8
local ack, ticks, chatNumber = 0, 0, 0
local chatLines = {}
-- The brain inside the game (BrainLink, 2026-11-08) rather than the Python brain through files.
-- Files stay for the "External brain" developer option.
local useLink = false
local settings = nil   -- the player's settings when the brain started (LLMNPC_Options)

-- Talking at a distance (Phase 4, 2026-11-08): face to face she hears the player within HEAR_TILES
-- on his floor or the next, and up to HEAR_FLOORS_OPEN floors apart with both in the open air (she on a
-- roof, he in the street below: 2026-12-16); further off only over two-way radios that are on and in range. The
-- Second Player profile is a co-op gamer on a chat window: always in reach.
local HEAR_TILES = 20
local HEAR_FLOORS_OPEN = 3
local RADIO = "Base.WalkieTalkie2"
local RADIO_SETTLE_TICKS = 70   -- her line over the radio is shown once it stops growing
local spokenLine = nil   -- her line as it streams in: kept once it stops growing
local HISTORY_KEEP = 200

-- The two-way radio a character talks on: one that is on and powered before one that is not, then the one that
-- reaches furthest (2026-12-26: it took the first in the bag, so a second, weaker one could cut them off).
local function bestRadio(character)
    local items = character:getInventory():getItems()
    local best, bestData, bestOn = nil, nil, false
    for i = 0, items:size() - 1 do
        local item = items:get(i)
        local data = instanceof(item, "Radio") and item:getDeviceData() or nil
        if data and data:getIsTwoWay() then
            local on = data:getIsTurnedOn() and (not data:getIsBatteryPowered() or data:getPower() > 0)
            if not best or (on and not bestOn)
                or (on == bestOn and data:getTransmitRange() > bestData:getTransmitRange()) then
                best, bestData, bestOn = item, data, on
            end
        end
    end
    return best, bestData, bestOn
end

-- The range of the two-way radio this character talks on (the player's must be on and powered), or nil.
local function radioRange(character, mustBeOn)
    local item, data, on = bestRadio(character)
    if not item or (mustBeOn and not on) then return nil end
    return data:getTransmitRange()
end

-- The player's two-way radio and its device data, or nil.
local function playerRadio()
    local player = LLMNPC_Base.player()
    if not player then return nil end
    local item, data = bestRadio(player)
    return item, data
end

-- Her walkie-talkie's channel (2026-11-09: the player tunes in to find her). Picked once per
-- save between 100.0 and 110.0 MHz, in the radios' 0.2 MHz steps.
local function herChannel()
    local record = ModData.getOrCreate(SAVE_KEY)
    if not record.radioChannel then record.radioChannel = 100000 + ZombRand(0, 51) * 200 end
    -- On the framework's channel list, so the walkie-talkie finds her there.
    LLMNPC_Radio = LLMNPC_Radio or { list = {} }
    if LLMNPC_Radio.register then LLMNPC_Radio.register(LLMNPC_Packs and LLMNPC_Packs.id() or "companion", herName(), record.radioChannel) end
    return record.radioChannel
end

-- Talking over the radio uses the battery a little more than standing by (the game drains it while on).
local RADIO_LINE_POWER = 0.002
local function drainRadio()
    local _, data = playerRadio()
    if data and data:getIsBatteryPowered() then data:setPower(data:getPower() - RADIO_LINE_POWER) end
end

-- A landline call on (Phase 4, 2026-11-15): { x, y, z } of the phone he called from, state, since.
local phoneCall = nil
local PHONE_REACH = 2.5

local function onThePhone(player)
    if not phoneCall or phoneCall.state ~= "on" or not player then return false end
    return math.abs(player:getZ() - phoneCall.z) < 1
        and math.sqrt((player:getX() - phoneCall.x) ^ 2 + (player:getY() - phoneCall.y) ^ 2) <= PHONE_REACH
end

-- "near", "radio", "phone", or nil when she cannot hear the player.
local function howHeard()
    local player = LLMNPC_Base.player()
    -- Off the map after his death, waiting for his next character to come near (Story's park): not "near".
    if not npc and player then
        if ModData.getOrCreate(SAVE_KEY).parked then return nil end
    end
    if not npc or npc:isDead() or not player then return "near" end
    local gap = math.sqrt((player:getX() - npc:getX()) ^ 2 + (player:getY() - npc:getY()) ^ 2)
    local floors = math.abs(player:getZ() - npc:getZ())
    if gap <= HEAR_TILES and floors <= 1 then return "near" end
    if gap <= HEAR_TILES and floors <= HEAR_FLOORS_OPEN then
        local his, hers = player:getCurrentSquare(), npc:getCurrentSquare()
        if his and hers and not his:getRoom() and not hers:getRoom() then return "near" end
    end
    if onThePhone(player) then return "phone" end
    local mine, hers = radioRange(player, true), radioRange(npc, false)
    if mine and hers and gap <= math.min(mine, hers) then
        local _, data = playerRadio()
        if data and data:getChannel() == herChannel() then return "radio" end
    end
    return nil
end

-- Her own walkie-talkie, on, so the player can reach her when apart.
local function giveRadio()
    if radioRange(npc, false) then return end
    local radio = npc:getInventory():AddItem(RADIO)
    local data = radio and radio:getDeviceData()
    if data then
        data:setIsTurnedOn(true)
        pcall(function() data:setChannelRaw(herChannel()) end)   -- the same number his shows, if he looks at hers
    end
end

-- Her gift when she joins him (2026-12-16): one of a pair of walkie-talkies she found, on and set to hers, so
-- he never has to find one or learn to tune it to talk with her when they are apart. True when one was handed over.
local function giftRadio()
    local player = LLMNPC_Base.player()
    if not player then return false end
    local radio = player:getInventory():AddItem(RADIO)
    local data = radio and radio:getDeviceData()
    if not data then return false end
    pcall(function()
        if data:getIsBatteryPowered() then
            data:setHasBattery(true)
            data:setPower(1.0)
        end
    end)
    data:setChannelRaw(herChannel())
    data:setIsTurnedOn(true)
    pcall(giveRadio)
    -- Hers shows the same number as his, if he looks (she may have had one already, on the game's default).
    pcall(function()
        local items = npc:getInventory():getItems()
        for i = 0, items:size() - 1 do
            local item = items:get(i)
            local hers = instanceof(item, "Radio") and item:getDeviceData() or nil
            if hers and hers:getIsTwoWay() then hers:setChannelRaw(herChannel()) end
        end
    end)
    return true
end

local function log(text)
    print("[LLMNPC] " .. tostring(text))
end

local function saved()
    return ModData.getOrCreate(SAVE_KEY)
end

-- Hex of UTF-8 bytes both ways, done in Java: in Kahlua a character is a whole UTF-16 unit, so the
-- byte-by-byte version broke anything past ASCII (Chinese, her curly quotes). Lua only as a fallback.
local function fromHex(text)
    if BrainLink and BrainLink.fromHex then return BrainLink.fromHex(text) end
    return (text:gsub("%x%x", function(pair) return string.char(tonumber(pair, 16)) end))
end

local function toHex(text)
    if BrainLink and BrainLink.toHex then return BrainLink.toHex(text) end
    return (text:gsub(".", function(char) return string.format("%02x", string.byte(char)) end))
end

-- What passed between the player and her, for her brain (2026-11-13: she should know). Each note
-- gets a number; the state line carries the last few, and the brain hears each number once.
local exchanges, exchangeCount = {}, 0

local function noteExchange(text)
    exchangeCount = exchangeCount + 1
    exchanges[#exchanges + 1] = { exchangeCount, text }
    while #exchanges > 6 do table.remove(exchanges, 1) end
end

local function exchangesState()
    local parts = {}
    for _, e in ipairs(exchanges) do parts[#parts + 1] = e[1] .. ":" .. toHex(e[2]) end
    return table.concat(parts, ";")
end


-- What a new companion starts with comes from her character pack (LLMNPC_Packs: Amy's skills and bat are in
-- LLMNPC_Pack_Amy.lua); without a pack, the bat and no skills.
local function giveStartingGear()
    local pack = LLMNPC_Packs and LLMNPC_Packs.current() or {}
    local weapon = npc:getInventory():AddItem(pack.weapon or WEAPON)
    npc:setPrimaryHandItem(weapon)
    npc:setSecondaryHandItem(weapon)
    for _ = 1, BANDAGES do npc:getInventory():AddItem("Base.Bandage") end
    pcall(giveRadio)
    for perk, level in pairs(pack.skills or {}) do
        -- The level and the XP that goes with it, so she levels on from there as a player does.
        local ok, err = pcall(function()
            npc:getXp():setXPToLevel(Perks[perk], level)
            npc:setPerkLevelDebug(Perks[perk], level)
        end)
        if not ok then log("perk " .. perk .. " failed: " .. tostring(err)) end
    end
    if LLMNPC_Packs then LLMNPC_Packs.call("onSpawn", npc) end
end

-- Mods that keep per-player state set it up from loops over the real players, which she is
-- not in. Traits As Skills throws away a character's progress while their mod data has no
-- saved copy yet, and only its player loop writes that copy early; without it her first
-- gunshot crashed in the mod and every later one did the same. An empty copy is what the
-- loop would have given her. Harmless without the mod.
local function setUpForMods()
    local md = npc:getModData()
    if md.tasSpectra == nil then md.tasSpectra = {} end
    if md.tasSpectraApplied == nil then md.tasSpectraApplied = {} end
end

-- Her saved character if there is one (look, skills, traits, inventory, wounds, mod
-- progress), otherwise a new one with the starting character.
-- Her fight setting from the options; changed in game it applies at once.
local function applyFightSetting()
    if npc and settings then npc:setFightStance(settings.fight or "passive") end
end

-- Changed in the options in game (vanilla's screen or Mod Manager's): applied within seconds.
local function watchFightSetting()
    if not npc or not settings or not LLMNPC_Options or not LLMNPC_Options.fightNow then return end
    local now = LLMNPC_Options.fightNow()
    if now ~= settings.fight then
        settings.fight = now
        npc:setFightStance(now)
        log("fight setting: " .. now)
    end
    -- "Record sessions" too: ticked after loading in, a trace starts at once (2026-11-14).
    if LLMNPC_Options.recordNow and useLink then
        local record = LLMNPC_Options.recordNow()
        if record ~= settings.record then
            settings.record = record
            BrainLink.setRecording(record)
            log("recording: " .. tostring(record))
        end
    end
end

-- Her look is her pack's (pack.look; LLMNPC_Packs): body, what she wears at the start, and what changes with
-- appearance mods. A pack without one leaves her as the game made her. Read when her body is made.
local LOOK = { version = 0, off = {}, wear = {}, body = nil, byMod = {}, mods = {} }
local function loadLook()
    local own = LLMNPC_Packs and LLMNPC_Packs.current().look or {}
    LOOK.version, LOOK.off, LOOK.wear = own.version or 0, own.off or {}, own.wear or {}
    LOOK.body, LOOK.byMod, LOOK.mods = own.body, own.byMod or {}, own.mods or {}
    LOOK.female = own.female ~= false
    LOOK.outfit = own.outfit
end

local function modOn(id)
    local mods = getActivatedMods()
    return mods and (mods:contains(id) or mods:contains("\\" .. id))
end

-- Her skin or hair style ("skin", "hairStyle") with the mods on now.
local function lookFor(field)
    for _, row in ipairs(LOOK.byMod) do
        if row[field] ~= nil then
            for _, id in ipairs(row.mods) do
                if modOn(id) then return row[field] end
            end
        end
    end
    return LOOK.body and LOOK.body[field]
end

local function setVoice(desc)
    if not LOOK.body or not LOOK.body.voice then return end
    local styles = getAllVoiceStyles()
    for i = 0, styles:size() - 1 do
        local style = styles:get(i)
        if style and style:getName() == LOOK.body.voice then
            desc:setVoicePrefix(style:getPrefix())
            desc:setVoiceType(style:getVoiceType())
            desc:setVoicePitch(LOOK.body.pitch)
            return
        end
    end
end

-- True when something changed (her model then needs a full reset).
local function applyBody()
    if not LOOK.body then return false end
    local visual = npc:getHumanVisual()
    local desc = npc:getDescriptor()
    local style, skin = lookFor("hairStyle"), lookFor("skin")
    local c = LOOK.body.hair
    local changed = visual:getSkinTextureIndex() ~= skin or visual:getHairModel() ~= style
    local now = visual:getHairColor()
    if not now or math.abs(now:getRedFloat() - c[1]) > 0.01 or math.abs(now:getGreenFloat() - c[2]) > 0.01
        or math.abs(now:getBlueFloat() - c[3]) > 0.01 then changed = true end
    if changed then
        visual:setSkinTextureIndex(skin)
        visual:setHairModel(style)
        local colour = ImmutableColor.new(c[1], c[2], c[3])
        visual:setNaturalHairColor(colour)
        visual:setHairColor(colour)
        visual:setBeardModel("")
    end
    if LOOK.body.surname then desc:setSurname(LOOK.body.surname) end
    pcall(setVoice, desc)
    return changed
end

local function applyLook(fresh)
    pcall(applyBody)
    local worn = npc:getWornItems()
    local off = {}
    for i = 0, worn:size() - 1 do
        local entry = worn:get(i)
        local where = string.lower(tostring(entry:getLocation()))
        for _, word in ipairs(LOOK.off) do
            if string.find(where, word, 1, true) then
                off[#off + 1] = entry:getItem()
                break
            end
        end
    end
    local inv = npc:getInventory()
    for _, item in ipairs(off) do
        npc:removeWornItem(item)
        if npc:getPrimaryHandItem() == item then npc:setPrimaryHandItem(nil) end
        if fresh then
            inv:Remove(item)
        elseif not inv:contains(item) then
            if inv:hasRoomFor(npc, item) then inv:AddItem(item)
            elseif npc:getCurrentSquare() then npc:getCurrentSquare():AddWorldInventoryItem(item, 0.5, 0.5, 0) end
        end
    end
    for _, wear in ipairs(LOOK.wear) do
        local item = inv:AddItem(wear[1])
        if item then
            if wear[2] and item:getVisual() then
                item:getVisual():setTint(ImmutableColor.new(wear[2][1], wear[2][2], wear[2][3]))
            end
            npc:setWornItem(item:getBodyLocation(), item)
        end
    end
    -- A full reset, as the game's haircut does: the next-frame one left a new hair style unshown.
    pcall(function() npc:resetModel() end)
    pcall(triggerEvent, "OnClothingUpdated", npc)
    saved().look = LOOK.version
    log("look applied (" .. (fresh and "new" or "existing") .. ", " .. #off .. " things taken off)")
end

-- Appearance mods (2026-11-19): body and skin replacements (Tomb's, Birget's, Detailed Player Body,
-- Spongie's retextures) reach her by themselves; mods whose pieces are worn are listed here, each picked by the author
-- in the character creation screen with that mod set on. A row applies when any of its mods is on, on every
-- load, so a mod added later still reaches her; a piece she wears in the same place is replaced (and dropped
-- from her bag). choice: the texture variant, a number or "skin" (her skin tone, as Spongie's faces use).
local function applyModLook()
    local okBody, changed = pcall(applyBody)
    if not okBody then log("look body failed: " .. tostring(changed)) end
    if okBody and changed then
        pcall(function() npc:resetModel() end)
        log("look body: " .. tostring(npc:getHumanVisual():getHairModel()))
    end
    local added = {}
    for _, row in ipairs(LOOK.mods) do
        local on = false
        for _, id in ipairs(row.mods) do if modOn(id) then on = true end end
        local script = on and getScriptManager():FindItem(row.item) or nil
        if script then
            local wearing, there = false, nil
            local where = script:getBodyLocation()
            local worn = npc:getWornItems()
            for i = 0, worn:size() - 1 do
                local entry = worn:get(i)
                if entry:getItem():getFullType() == row.item then wearing = true end
                if tostring(entry:getLocation()) == tostring(where) then there = entry:getItem() end
            end
            if not wearing then
                local inv = npc:getInventory()
                if there then
                    npc:removeWornItem(there)
                    inv:Remove(there)
                end
                local item = inv:AddItem(row.item)
                if item then
                    local choice = row.choice == "skin" and npc:getHumanVisual():getSkinTextureIndex() or row.choice
                    if choice and item:getVisual() then
                        item:getVisual():setBaseTexture(choice)
                        item:getVisual():setTextureChoice(choice)
                    end
                    npc:setWornItem(item:getBodyLocation(), item)
                    added[#added + 1] = row.item
                end
            end
        end
    end
    if #added > 0 then
        pcall(function() npc:resetModelNextFrame() end)
        pcall(triggerEvent, "OnClothingUpdated", npc)
        log("look from mods: " .. table.concat(added, ", "))
    end
end

local function spawnBody(forename, x, y, z)
    if not LLMNPC_Packs.id() then return end       -- no character mod or card: nobody to make
    loadLook()
    local desc = SurvivorFactory.CreateSurvivor(SurvivorType.Neutral, LOOK.female)
    desc:setForename(forename)
    local restoring = NpcBody.hasSavedCharacter()
    if not restoring then
        desc:dressInNamedOutfit(LOOK.outfit or OUTFIT)  -- real items, as character creation does
    end
    npc = NpcBody.spawn(desc, x, y, z)
    pcall(applyFightSetting)
    if restoring and npc:loadCharacter() then
        setUpForMods()
        pcall(giveRadio)
        if (saved().look or 0) < LOOK.version then
            local ok, err = pcall(applyLook, false)
            if not ok then log("look failed: " .. tostring(err)) end
        end
        local okMods, errMods = pcall(applyModLook)
        if not okMods then log("look from mods failed: " .. tostring(errMods)) end
        log("body " .. npc:getDescriptor():getForename() .. " restored at " .. x .. "," .. y .. "," .. z)
        return
    end
    -- Her saved character was there and could not be read: that file is kept aside, the new one below does not
    -- replace the only copy of her.
    if restoring then
        local kept = npc:setAsideCharacter()
        log("her saved character could not be read: " .. (kept and "kept beside the save as llmnpc_character.bin.unread-..." or "left untouched, nothing is saved over it"))
    end
    setUpForMods()
    local ok, err = pcall(applyLook, true)
    if not ok then log("look failed: " .. tostring(err)) end
    local okMods, errMods = pcall(applyModLook)
    if not okMods then log("look from mods failed: " .. tostring(errMods)) end
    giveStartingGear()
    npc:saveCharacter()
    log("body " .. forename .. " new at " .. x .. "," .. y .. "," .. z)
end

local function spawnNearPlayer(forename)
    local player = LLMNPC_Base.player()
    if not player then return end
    spawnBody(forename, math.floor(player:getX()) + SPAWN_GAP, math.floor(player:getY()),
        math.floor(player:getZ()))
    saved().forename = forename
    if not saved().origin then
        saved().origin = { x = npc:getX(), y = npc:getY(), z = npc:getZ() }
    end
end

-- With the game's save: her spot here, the rest of her character in its own file.
local function onSave()
    if npc and not npc:isDead() then
        local record = saved()
        record.x, record.y, record.z = npc:getX(), npc:getY(), npc:getZ()
        record.down = npc:downState()
        if not npc:saveCharacter() then log("her character was not saved") end
    end
end

-- Older saves knew her as Rin with nothing but a spot; she comes back as Amy, new.
local function restore()
    local record = saved()
    if not record.forename then return end
    record.forename = herName()
    -- With her own loaded area she comes back where she was, however far from him: the ground there loads around
    -- her a moment later. Without it, a spot that is not loaded would leave her frozen, so she comes back beside him.
    local ownArea = LLMNPC_Options and LLMNPC_Options.ownArea and LLMNPC_Options.ownArea()
    if record.x and (ownArea or getCell():getGridSquare(math.floor(record.x), math.floor(record.y), math.floor(record.z))) then
        spawnBody(NAME, math.floor(record.x), math.floor(record.y), math.floor(record.z))
        record.parked = nil
    elseif record.parked or record.recruited == false then
        return                 -- waiting where she is (trapped, or for him after his death): spawned once loaded
    else
        spawnNearPlayer(NAME)  -- her square is not loaded yet
    end
    if not record.origin and record.x then record.origin = { x = record.x, y = record.y, z = record.z } end
    if npc and record.down and record.down ~= "" then npc:restoreDown(record.down) end
end

local commands = {}

function commands.spawn()
    if not npc and not LLMNPC_Story.spawn() then spawnNearPlayer(herName()) end
end

-- Before she is with him (the start, 2026-11-28): shut in her house she goes nowhere and does not fight; out
-- fighting beside him she follows; turned down, she fights but follows no one.
local function staysPut()
    if LLMNPC_Story.mayFollow() then return false end
    npc:halt()
    return true
end
local function staysIn()
    if LLMNPC_Story.mayFight() then return false end
    npc:halt()
    return true
end
-- Jobs, vehicles, forcing doors: only once she is with him.
local function staysTrapped()
    if LLMNPC_Story.recruited() then return false end
    npc:halt()
    return true
end

function commands.follow() local me = LLMNPC_Base.player(); if me and not staysPut() then npc:followCharacter(me) end end
function commands.stop() npc:halt() end
-- "chores <hex job|arg>": her chores at home (LLMNPC_Routine, 2026-12-10); any other order ends them (runLine).
function commands.chores(words)
    if staysTrapped() or not LLMNPC_Routine then return end
    if LLMNPC_Work and LLMNPC_Work.busy() then LLMNPC_Work.stop() end
    npc:halt()
    LLMNPC_Routine.start(npc, fromHex(words[1] or ""))
end
-- "routine <hex change>": he asked her to set or change her timetable at home (LLMNPC_Schedule.apply).
function commands.routine(words)
    if LLMNPC_Schedule then LLMNPC_Schedule.apply(fromHex(words[1] or "")) end
end
-- "fight", or "fight x y z" for the one zombie he marked.
function commands.fight(words)
    if staysIn() then return end
    local x, y, z = tonumber(words[1]), tonumber(words[2]), tonumber(words[3])
    if x and y then npc:fightThat(x, y, z or 0) else npc:fight() end
end
function commands.flee() if not staysIn() then npc:fleeZombies() end end
-- He asked her along in chat while she waited about, and she said yes.
-- (Not while the choice window is open: it joins her itself when he is done with it.)
function commands.join()
    if LLMNPC_Story.phase() == "waiting" and not saved().wants and not (LLMNPC_Choice and LLMNPC_Choice.isOpen()) then
        LLMNPC_Story.join()
    end
end
-- Her gestures (the player's emote wheel) and her shout (his Q).
function commands.emote(words) if words[1] then pcall(function() npc:playEmote(words[1]) end) end end
function commands.shout() npc:shout("", true) end
function commands.priority(words) npc:prioritize(tonumber(words[1]) or 20, words[2] == "1") end
function commands.holdback(words) npc:setHoldBack(words[1] == "1") end
function commands.rules(words) npc:setRules(words[1] or "") end

function commands.heal(words)
    npc:treat(words[1] == "player" and LLMNPC_Base.player() or npc)
end

function commands.rest()
    npc:halt()
    npc:reportEvent("EventSitOnGround")
end

-- "loot <key> [tag,tag]": search a container or pick up what lies on a square (NpcBody.loot).
function commands.loot(words)
    npc:highlight(words[1] or "")   -- what she understood, outlined for a moment (Phase 4)
    npc:loot(words[1] or "", words[2] or "")
end

-- Looking after herself (NpcCare). Names come hex-coded, as spoken lines do; none = her choice.
function commands.eat(words) npc:eat(fromHex(words[1] or "")) end
function commands.drink(words) npc:drink(fromHex(words[1] or "")) end
-- "give <hex name>": she hands it to the player herself; her clothes only in love mode (NpcCare.orderGive).
function commands.give(words)
    local love = LLMNPC_Affinity and LLMNPC_Affinity.bond and LLMNPC_Affinity.bond() == "love" or false
    local may = not LLMNPC_Affinity or LLMNPC_Affinity.allows("give")
    local mayJournal = not LLMNPC_Affinity or LLMNPC_Affinity.allows("journal")
    npc:give(fromHex(words[1] or ""), love, may, mayJournal, tonumber(words[2] or "1") or 1)
end
-- "take <hex name>": she takes that thing he carries into her own things (NpcCare.orderTake); the one he right-clicked
-- in his inventory with "Talk to Amy about this", when it is the one named.
local pointedItemId = -1
function commands.take(words) npc:take(fromHex(words[1] or ""), pointedItemId, tonumber(words[2] or "1") or 1) end
function commands.sleep() if not (LLMNPC_Bed and LLMNPC_Bed.holding) then npc:sleep() end end   -- not mid-moment (LLMNPC_Bed)
function commands.wash() npc:wash() end
-- "force <door key>": pry it open with her crowbar (only ever ordered; NpcBody.forceOpen).
function commands.force(words) if not staysTrapped() then npc:highlight(words[1] or "") npc:forceOpen(words[1] or "") end end
-- "board <vehicle key>": into a passenger seat of it, and stay in (NpcBody.getIn); "unboard": out again.
function commands.board(words) if not staysTrapped() then npc:highlight(words[1] or "") npc:getIn(words[1] or "") end end
function commands.unboard() npc:getOut() end
-- "mark <key>": what her new step acts on, outlined for a few seconds (NpcBody.highlight).
function commands.mark(words) npc:highlight(words[1] or "") end
-- "craft <hex words> <count>": make that many with the game's own recipe (NpcJobs).
function commands.craft(words) npc:craft(fromHex(words[1] or ""), tonumber(words[2]) or 1) end
-- "cook [hex word]": on the nearest working stove or lit fire; "forage <count> <tiles>" around her.
function commands.cook(words) npc:cook(fromHex(words[1] or "")) end
-- "cookleave [hex word]": she puts it on the heat and leaves; a later "cook" goes back for it.
function commands.cookleave(words) npc:cookLeave(fromHex(words[1] or "")) end
function commands.forage(words) if staysTrapped() then return end npc:forage(tonumber(words[1]) or 10, tonumber(words[2]) or 15) end
-- "build": take up the list of things the player marked for her to build (LLMNPC_Build).
function commands.build()
    if not LLMNPC_Build then return end
    if LLMNPC_Build.left() > 0 then npc:buildOrder() end   -- her step takes over from what she was doing
    LLMNPC_Build.resume()
end
-- "work <kind> <hex arg> <count> [extra]": a job done with the game's own actions (LLMNPC_Work): barricade, chop,
-- scrap, fill, read.
function commands.work(words)
    if staysTrapped() or not LLMNPC_Work then return end
    local arg = (words[2] == nil or words[2] == "-") and "" or fromHex(words[2])
    LLMNPC_Work.start(words[1] or "", arg, tonumber(words[3]) or 1, tonumber(words[4]))
end
function commands.wake() npc:wakeFor("order") end
-- Clothes, shoes or bags she puts on at his asking only from LLMNPC_Affinity.WEAR_FROM; weapons always.
function commands.equip(words)
    local may = not LLMNPC_Affinity or LLMNPC_Affinity.allows("wear")
    npc:equip(fromHex(words[1] or ""), may)
end

-- The face she makes for the line she is saying (the brain names it with the line).
-- How the player's last line made her feel (her brain judges it): affinity.
function commands.felt(words)
    if LLMNPC_Affinity then LLMNPC_Affinity.felt(words[1] or "") end
end

function commands.face(words)
    if LLMNPC_Chat and LLMNPC_Chat.lineMood then LLMNPC_Chat.lineMood(words[1] or "", 8) end
end

function commands.floor(words)
    if staysIn() then return end
    npc:walkFloor(words[1] or "up")
end

function commands.walk(words)
    if staysIn() then return end
    if words[4] == "window" then
        -- sent to a window: she stands at it on her own side of the wall
        npc:walkToWindow(tonumber(words[1]), tonumber(words[2]), tonumber(words[3]) or npc:getZ())
        return
    end
    npc:walkTo(tonumber(words[1]), tonumber(words[2]), tonumber(words[3]) or npc:getZ())
end

-- A lookout: the spot on her floor that sees the most of the ground around that place (the brain's "overlook" step).
function commands.overlook(words)
    if staysIn() then return end
    npc:overlook(tonumber(words[1]), tonumber(words[2]), tonumber(words[3]) or npc:getZ())
end

-- Say() sends the line through the chat system by username, which lands on the user.
-- A place she knows, marked on his map (2026-12-16; the brain's "mark_map" step).
function commands.mark(words)
    local x, y = tonumber(words[1]), tonumber(words[2])
    if not x or not y or not LLMNPC_Home or not LLMNPC_Home.mark then return end
    pcall(LLMNPC_Home.mark, x, y, fromHex(words[3] or ""))
end

function commands.say(words)
    local text = fromHex(words[1] or "")
    -- Over her head: the bubble command below, once the line is whole (2026-12-14); her chat box streams it.
    if NpcFonts then NpcFonts.cover(text) end
    if not LLMNPC_Bubble then npc:addLineChatElement(text) end
    if LLMNPC_Choice and LLMNPC_Choice.herStream then pcall(LLMNPC_Choice.herStream, text) end
    -- Streaming lines grow word by word; over the radio the player gets the whole line once.
    local ok, how = pcall(howHeard)
    spokenLine = { text = text, at = ticks, radio = ok and (how == "radio" or how == "phone") }
end

-- Her finished line, over her head in sentence-sized pieces one after another (LLMNPC_Bubble).
function commands.bubble(words)
    local text = fromHex(words[1] or "")
    if LLMNPC_Bubble then LLMNPC_Bubble.say(text) end
end

LLMNPC_SCENE_KEEP = { say = true, bubble = true, face = true, felt = true, emote = true, shout = true, mark = true, priority = true,
    rules = true, spawn = true }

LLMNPC_SHUT_IN = { say = true, bubble = true, face = true, felt = true, emote = true, shout = true, stop = true, rest = true, eat = true,
    drink = true, heal = true, equip = true, wake = true, mark = true, priority = true, rules = true, spawn = true }

local function runLine(line)
    local words = {}
    for word in string.gmatch(line, "%S+") do words[#words + 1] = word end
    local number = tonumber(words[1])
    if not number or number <= ack then return end
    ack = number
    local handler = commands[words[2]]
    local name = words[2]
    table.remove(words, 1)
    table.remove(words, 1)
    if not handler or (not npc and name ~= "spawn") then
        log("cmd " .. number .. " ignored: " .. tostring(name))
        return
    end
    -- Shut in her house at the start: nothing that walks her anywhere (healing him, giving, cooking and the rest all
    -- took her out the door, 2026-11-28); she treats herself only.
    if npc and not LLMNPC_Story.mayFight() and not LLMNPC_SHUT_IN[name] or (name == "heal" and words[1] == "player" and not LLMNPC_Story.mayFight()) then
        log("cmd " .. number .. " ignored while she is shut in: " .. tostring(name))
        npc:halt()
        return
    end
    -- A pack's scene holds her where she is (2026-12-11: mid-scene her brain sent her to loot the kitchen): only
    -- her words and looks go through until it ends.
    if LLMNPC_Packs and LLMNPC_Packs.holding and not LLMNPC_SCENE_KEEP[name] then
        log("cmd " .. number .. " ignored during a scene: " .. tostring(name))
        return
    end
    -- Her chores at home end with any order that moves her or sets her to something else (follow, wait elsewhere...).
    if LLMNPC_Routine and LLMNPC_Routine.isActive() and not LLMNPC_Routine.KEEP[name] then LLMNPC_Routine.stop() end
    local ok, err = pcall(handler, words)
    if not ok then log("cmd " .. number .. " " .. name .. " failed: " .. tostring(err)) end
end

local function readCommands()
    if useLink then
        local text = BrainLink.commands()
        if text and text ~= "" then
            for line in string.gmatch(text, "[^\n]+") do runLine(line) end
        end
        return
    end
    local reader = getFileReader(IN_FILE, false)
    if not reader then return end
    local line = reader:readLine()
    while line do
        runLine(line)
        line = reader:readLine()
    end
    reader:close()
end

-- His character's first and last name ("Jared Washburn"); getDisplayName runs them together in single player
-- ("JaredWashburn"), and her memory knew him as "Jared".
local function playerName(player)
    local desc = player:getDescriptor()
    local first = desc and desc:getForename() or ""
    local last = desc and desc:getSurname() or ""
    local name = (first .. " " .. last):gsub("^%s+", ""):gsub("%s+$", "")
    if name == "" then name = player:getDisplayName() end
    return name
end

-- The name she knows him by: what he told her at the start (the choice window), else his character's name once
-- she is with him; nothing before she has met him (2026-11-28).
local function knownName(player)
    local record = saved()
    if record.calledName and record.calledName ~= "" then return record.calledName end
    if record.recruited == false then return "" end
    return playerName(player)
end

local function healthOf(character)
    return character:getBodyDamage():getOverallBodyHealth()
end

local function woundsOf(character)
    local out = {}
    local parts = character:getBodyDamage():getBodyParts()
    for i = 0, parts:size() - 1 do
        local part = parts:get(i)
        if part:bitten() or part:scratched() or part:deepWounded() or part:isCut() or part:bleeding() then
            out[#out + 1] = string.format("%s bite=%.2f deep=%.2f cut=%.2f scratch=%.2f bleed=%.2f hp=%.1f",
                tostring(part:getType()), part:getBiteTime(), part:getDeepWoundTime(), part:getCutTime(),
                part:getScratchTime(), part:getBleedingTime(), part:getHealth())
        end
    end
    return table.concat(out, ";")
end

-- Body parts with a bandage on, for the brain's memory ("the player bandaged you").
local function bandagedOf(character)
    local count, parts = 0, character:getBodyDamage():getBodyParts()
    for i = 0, parts:size() - 1 do
        if parts:get(i):bandaged() then count = count + 1 end
    end
    return count
end

-- "name:x1:y1:x2:y2:z" for the room a character stands in; bounds are end-exclusive.
local function roomOf(character)
    local square = character:getCurrentSquare()
    local def = square and square:getRoomDef()
    if not def then return "" end
    return string.format("%s:%d:%d:%d:%d:%d", tostring(def:getName()), def:getX(), def:getY(),
        def:getX2(), def:getY2(), def:getZ())
end

local function buildingOf(character)
    local square = character:getCurrentSquare()
    local def = square and square:getBuildingDef()
    if not def then return "" end
    return string.format("%d:%d:%d:%d", def:getX(), def:getY(), def:getX2(), def:getY2())
end

-- The weather as the game has it, numbers only; the brain puts it in words. Asked "how's the
-- weather?" she had nothing and made it up (held-out test, 2026-11-06).
local function weatherOf()
    local climate = getClimateManager()
    return string.format("rain=%.2f,snow=%.2f,fog=%.2f,cloud=%.2f,wind_kph=%.0f,temp=%.1f,light=%.2f,storm=%d",
        climate:getRainIntensity(), climate:getSnowIntensity(), climate:getFogIntensity(),
        climate:getCloudIntensity(), climate:getWindspeedKph(), climate:getTemperature(),
        climate:getDayLightStrength(), climate:getIsThunderStorming() and 1 or 0)
end

-- The car he is in, as she can see it from the seat beside him: so she can say "slow down" or "we're nearly out of
-- gas" when it is true (2026-12-16). How he himself is comes with his needs (player_needs).

local function driveOf(player)
    local vehicle = player:getVehicle()
    if not vehicle then return "" end
    local hour = getGameTime():getTimeOfDay()
    local dark = (hour >= 21 or hour < 5) or getClimateManager():getDayLightStrength() < 0.25
    return string.format("driver:%d,kph:%d,fuel:%d,lights:%d,dark:%d", vehicle:isDriver(player) and 1 or 0,
        math.floor(math.abs(vehicle:getCurrentSpeedKmHour()) + 0.5), math.floor(vehicle:getRemainingFuelPercentage() + 0.5),
        vehicle:getHeadlightsOn() and 1 or 0, dark and 1 or 0)
end

local function readOr(read, player)
    local ok, value = pcall(read, player)
    return ok and value or ""
end

local function writeState()
    local player = LLMNPC_Base.player()
    if not player then return end
    local okWeather, weather = pcall(weatherOf)
    local out = {
        "tick=" .. ticks,
        "ack=" .. ack,
        "game_time=" .. getGameTime():getTimeOfDay(),
        "pack_event=" .. (LLMNPC_Packs and LLMNPC_Packs.last or ""),
        "pack_facts=" .. (LLMNPC_Packs and LLMNPC_Packs.factsHex() or ""),
        "seen=" .. (LLMNPC_Watch and LLMNPC_Watch.stateHex() or ""),
        "habits=" .. (LLMNPC_Watch and LLMNPC_Watch.habitsHex() or ""),
        "chores=" .. (LLMNPC_Routine and toHex(LLMNPC_Routine.state()) or ""),
        "chores_saved=" .. (LLMNPC_Routine and toHex(LLMNPC_Routine.saved()) or ""),
        "routine=" .. (LLMNPC_Schedule and toHex(LLMNPC_Schedule.state()) or ""),
        "date=" .. string.format("%04d-%02d-%02d", getGameTime():getYear(), getGameTime():getMonth() + 1, getGameTime():getDay() + 1),
        "world_hours=" .. string.format("%.3f", getGameTime():getWorldAgeHours()),
        "day=" .. math.floor((getGameTime():getWorldAgeHours() - getGameTime():getTimeOfDay()) / 24 + 0.5),
        "weather=" .. (okWeather and weather or ""),
        "player_name=" .. knownName(player),
        "player_busy=" .. LLMNPC_Story.hisWork(player),
        "player_female=" .. tostring(player:isFemale()),
        "player_drive=" .. readOr(driveOf, player),
        "player_x=" .. player:getX(),
        "player_y=" .. player:getY(),
        "player_z=" .. player:getZ(),
        "player_health=" .. healthOf(player),
        "save=" .. tostring(getWorld():getWorld()),
        "player_room=" .. roomOf(player),
        "player_building=" .. buildingOf(player),
        "player_yard=" .. (LLMNPC_Home and LLMNPC_Home.yardState(player) or ""),
        "home_edit=" .. (LLMNPC_Home and LLMNPC_Home.edit or ""),
        "home_zones=" .. (LLMNPC_Home and LLMNPC_Home.zonesState() or ""),
        "player_bandaged=" .. bandagedOf(player),
        "kills=" .. table.concat(happened.kills, ";"),
        "care=" .. table.concat(happened.care, ";"),
    }
    local recruitedLine, storyLine, phaseLine, gestureLine = LLMNPC_Story.state()
    out[#out + 1] = phaseLine
    out[#out + 1] = gestureLine
    out[#out + 1] = recruitedLine
    out[#out + 1] = storyLine
    if npc then
        out[#out + 1] = "npc=1"
        out[#out + 1] = "own_area=" .. npc:ownArea(LLMNPC_Options.ownArea())
        out[#out + 1] = "in_world=" .. npc:keepInWorld()
        out[#out + 1] = "alive=" .. (npc:isDead() and 0 or 1)
        out[#out + 1] = "x=" .. npc:getX()
        out[#out + 1] = "y=" .. npc:getY()
        out[#out + 1] = "z=" .. npc:getZ()
        out[#out + 1] = "health=" .. healthOf(npc) / 100
        out[#out + 1] = "bleeding=" .. (npc:getBodyDamage():getNumPartsBleeding() > 0 and 1 or 0)
        out[#out + 1] = "result=" .. npc:result()
        if npc:ladderHeldNow() then out[#out + 1] = "ladder=held" end      -- at a ladder's top, zombies at its foot
        out[#out + 1] = "sitting=" .. (npc:isSitOnGround() and 1 or 0)
        out[#out + 1] = "fighting=" .. (npc:inFight() and 1 or 0)
        out[#out + 1] = "bandages=" .. npc:bandagesLeft()
        out[#out + 1] = "holding=" .. npc:holding()
        out[#out + 1] = "carrying=" .. npc:carrying()
        out[#out + 1] = "loot=" .. npc:lootReport()
        out[#out + 1] = "job=" .. npc:jobReport()
        out[#out + 1] = "left_cooking=" .. npc:leftCooking()
        out[#out + 1] = "build=" .. (LLMNPC_Build and LLMNPC_Build.state() or "")
        out[#out + 1] = "work=" .. (LLMNPC_Work and LLMNPC_Work.state() or "")
        out[#out + 1] = "self_care=" .. npc:careReport()
        out[#out + 1] = "asleep=" .. (npc:sleepingNow() and 1 or 0)
        out[#out + 1] = "down=" .. LLMNPC_Down.tick(player)
        local came = LLMNPC_Down.cameTo(player)
        if came then out[#out + 1] = "came_to=" .. came end
        out[#out + 1] = "weak=" .. (npc:isWeak() and 1 or 0)
        out[#out + 1] = "riding=" .. npc:rideState()
        out[#out + 1] = "ridewhy=" .. npc:rideWhy()
        local ask = LLMNPC_Down.restAsk(player)
        if ask then out[#out + 1] = "rest_ask=" .. ask end
        if LLMNPC_Work and LLMNPC_Work.journalState then out[#out + 1] = "journal=" .. LLMNPC_Work.journalState(player) end
        out[#out + 1] = "stance=" .. npc:fightStanceName()
        out[#out + 1] = "holdback=" .. (npc:holdingBack() and 1 or 0)
        if LLMNPC_Affinity then
            out[#out + 1] = "affinity=" .. LLMNPC_Affinity.level()
            out[#out + 1] = "bond=" .. LLMNPC_Affinity.bond()
            out[#out + 1] = "trust=" .. LLMNPC_Affinity.trust()
        end
        out[#out + 1] = "exchanges=" .. exchangesState()
        out[#out + 1] = "player_holding=" .. npc:holdingOf(player)
        out[#out + 1] = "player_wearing=" .. npc:wearingOf(player)
        out[#out + 1] = "wearing=" .. npc:wearingOf(npc)
        out[#out + 1] = "dirt=" .. string.format("%.2f", npc:dirtiness())
        out[#out + 1] = "crowbar=" .. (npc:hasCrowbar() and 1 or 0)   -- her own clothes ("already wearing them" was a guess, 2026-11-14)
        out[#out + 1] = "needs=" .. npc:needsOf(npc)
        -- The animals on her rope (2026-11-26: a ewe bolted off it and she went on saying she had it).
        pcall(LLMNPC_KeepLeads, npc)
        local led, list = {}, npc:getAttachedAnimals()
        for i = 0, (list and list:size() or 0) - 1 do led[#led + 1] = tostring(list:get(i):getAnimalType()) end
        out[#out + 1] = "leading=" .. table.concat(led, "/")
        out[#out + 1] = "player_needs=" .. npc:needsOf(player)
        out[#out + 1] = "area=" .. npc:areaOf()
        out[#out + 1] = "utilities=" .. npc:utilities()
        out[#out + 1] = "sounds=" .. npc:heardSounds()
        out[#out + 1] = "bandaged=" .. bandagedOf(npc)
        out[#out + 1] = "move=" .. npc:moveDebug()
        out[#out + 1] = "sees_player=" .. (npc:hasClearLine(player) and 1 or 0)
        out[#out + 1] = "zombies=" .. npc:seenZombies()
        out[#out + 1] = "room=" .. roomOf(npc)
        out[#out + 1] = "rules=" .. npc:rules()
        out[#out + 1] = "things=" .. npc:surroundings(player)
        out[#out + 1] = "scanned=" .. npc:scanCoverage()
        out[#out + 1] = "facing=" .. npc:facingOf(npc)
        out[#out + 1] = "player_facing=" .. npc:facingOf(player)
        out[#out + 1] = "time_multiplier=" .. getGameTime():getMultiplier()
        local ok, wounds = pcall(woundsOf, npc)
        out[#out + 1] = "wounds=" .. tostring(wounds)
    end
    out[#out + 1] = "end=1"
    local text = table.concat(out, "\n") .. "\n"
    if useLink then
        BrainLink.setState(text)
        return
    end
    local writer = getFileWriter(STATE_FILE, true, false)
    writer:write(text)
    writer:close()
end

-- What the open chat box is about: set by "Talk to Amy about this" on a right-click, sent with
-- the line as "x|y|z|building|name;name". The brain matches the spot to what she knows there.
-- One option only (2026-11-08): the words stay the player's, no menu of orders.
local pointing = nil
-- The point key (2026-12-17: the resting mouse gave her hints he did not know he was giving): one press
-- marks what the mouse is on, the mark shows in the world and goes with the next line he says. Set below,
-- after pointAt.
local markAtMouse = nil
local mark = nil        -- { cue, at, ring, object } while a mark made with the key stands; moving, who, square on a zombie
local middleWasDown = false

-- What was said both ways, kept with the save (mod data) for her chat window.
local unread = 0   -- her lines since the chat bar was last open

-- The names in what the player pointed at ("x|y|z|names;..."), for the bar's tag and the history.
local function pointedNames(text)
    if not text then return nil end
    local item = text:match("|item:[^:|]*:([^|]*)$")
    if item then return item end
    local names = text:match("|([^|]*)$") or ""
    return names ~= "" and names:gsub(";", ", ") or "a spot on the ground"
end

local function addHistory(who, text, radio, pointed)
    local record = saved()
    record.history = record.history or {}
    local history = record.history
    -- at: real time, for the chat bar's last ten seconds (LLMNPC_Chat.recentLines).
    local entry = { who = who, text = text, radio = radio or false, pointing = pointed, at = getTimestampMs() }
    local ok = pcall(function()
        local clock = getGameTime()
        entry.day = math.floor(clock:getWorldAgeHours() / 24) + 1
        entry.time = string.format("%02d:%02d", clock:getHour(), clock:getMinutes())
    end)
    if not ok then entry.day, entry.time = nil, nil end
    history[#history + 1] = entry
    while #history > HISTORY_KEEP do table.remove(history, 1) end
    if who == "her" and LLMNPC_Choice and LLMNPC_Choice.herLine then pcall(LLMNPC_Choice.herLine, text) end
end

local radioOpen = false   -- her bar was opened from the walkie-talkie

-- On, powered and on her channel: usable beside her, where range does not matter.
local function radioTuned()
    local _, data = playerRadio()
    if not data or not data:getIsTurnedOn() then return false end
    if data:getIsBatteryPowered() and data:getPower() <= 0 then return false end
    return data:getChannel() == herChannel()
end

local WAKE_TALKS = 3
local WAKE_TALK_MS = 60000
local sleepTalks = {}

local function sendChat(text)
    -- Down, she hears nothing (her brain drops what is said); the player is told so (2026-11-16).
    if npc and npc:downPhase() == "down" then
        addHistory("you", text, false, pointedNames(pointing))
        pointing = nil
        local me = LLMNPC_Base.player(); if me then me:setHaloNote(LLMNPC_T("%1 is unconscious and can't hear you.", NAME), 255, 200, 100, 300) end
        return
    end
    local ok, how = pcall(howHeard)
    if ok and how == nil then
        pointing = nil
        local me = LLMNPC_Base.player(); if me then me:setHaloNote(LLMNPC_T("%1 is too far away to hear you.", NAME), 255, 200, 100, 300) end
        return
    end
    -- Fast asleep (2026-11-16): "Zzz..." and no answer; talked to WAKE_TALKS times within
    -- WAKE_TALK_MS, she wakes and hears the last line.
    local wokenByTalk = false
    if npc and npc:deepAsleep() then
        local now = getTimestampMs()
        local kept = {}
        for _, at in ipairs(sleepTalks) do if now - at < WAKE_TALK_MS then kept[#kept + 1] = at end end
        kept[#kept + 1] = now
        sleepTalks = kept
        if #sleepTalks < WAKE_TALKS then
            addHistory("you", text, false, pointedNames(pointing))
            pointing = nil
            npc:addLineChatElement("Zzz...")
            local me = LLMNPC_Base.player(); if me then me:setHaloNote(LLMNPC_T("%1 is fast asleep.", NAME), 255, 200, 100, 300) end
            return
        end
        sleepTalks = {}
        npc:wakeUp("player")
        wokenByTalk = true
    end
    -- Talking into the walkie-talkie beside her: she hears it both ways, and the note lets her react
    -- (2026-11-09: "why are you talking to me on this thing when I'm THIS close?"); her recent
    -- talk shows her whether it has happened before.
    local besideHer = ok and how == "near" and radioOpen and radioTuned()
    addHistory("you", text, (ok and (how == "radio" or how == "phone")) or besideHer, pointedNames(pointing))
    if LLMNPC_Affinity then pcall(LLMNPC_Affinity.heard) end
    if ok and how == "radio" then
        text = text .. " (over the radio)"
        drainRadio()
    elseif ok and how == "phone" then
        text = text .. " (on the phone: he called the phone where you are)"
    elseif besideHer then
        text = text .. " (said into the walkie-talkie while standing right beside you)"
        drainRadio()
    end
    if wokenByTalk then
        text = text .. " (you were fast asleep; he kept talking to you until you woke up)"
    elseif npc and npc:sleepingNow() then
        npc:wakeFor("player")   -- dozing on the floor, spoken to, she wakes
    end
    local cue = pointing
    -- What he points at is scanned and in her state before his line reaches her brain.
    if cue and npc then
        local cx, cy, cz = cue:match("^(%-?%d+)|(%-?%d+)|(%-?%d+)|")
        if cx then
            pcall(function()
                npc:attend(tonumber(cx), tonumber(cy), tonumber(cz))
                writeState()
            end)
        end
    end
    chatNumber = chatNumber + 1
    chatLines[#chatLines + 1] = chatNumber .. " " .. toHex(text) .. (cue and (" " .. toHex(cue)) or "")
    pointing = nil
    if useLink then
        BrainLink.addChat(chatLines[#chatLines])
        return
    end
    local writer = getFileWriter(CHAT_FILE, true, false)
    writer:write(table.concat(chatLines, "\n") .. "\n")
    writer:close()
end

local function onKeyPressed(key)
    if not LLMNPC_Base.player() or isGamePaused() then return end
    local wanted = LLMNPC_Options and LLMNPC_Options.chatKey and LLMNPC_Options.chatKey() or Keyboard.KEY_G
    if key == wanted and LLMNPC_Chat then
        -- A mark made with the point key stays for the line he is about to type.
        if not (mark and pointing == mark.cue) then pointing = nil end
        LLMNPC_Chat.toggle()
    elseif markAtMouse and LLMNPC_Options and LLMNPC_Options.pointKey and key == LLMNPC_Options.pointKey() then
        local ok, err = pcall(markAtMouse)
        if not ok then log("point key failed: " .. tostring(err)) end
    end
end


-- Her panel's Health rows: a part stays listed until it has been whole for a few seconds. Weak, her
-- health is held down a sliver at a time and her legs and feet hovered at full, in and out of the
-- list every frame: the bottom rows flickered (2026-11-20).
local WOUND_ROW_MS = 3000
local woundRowUntil = {}

LLMNPC_Link = {
    -- for the parts split from here (LLMNPC_Items, LLMNPC_Down, LLMNPC_Story, 2026-12-11)
    log = function(text) return log(text) end,
    saved = function() return saved() end,
    giftRadio = function() return giftRadio() end,
    addHistory = function(...) return addHistory(...) end,
    noteExchange = function(text) return noteExchange(text) end,
    spawnBody = function(...) return spawnBody(...) end,
    ticks = function() return ticks end,
    forgetBody = function() npc = nil end,
    addUnread = function() unread = unread + 1 end,
    clearSleepTalks = function() sleepTalks = {} end,
    npc = function() return npc end,      -- her body, for the other files (LLMNPC_Build)
    -- Her equipment window: whether he may dress her now (and why not), put a thing on her, take one off.
    mayDress = function() return LLMNPC_Items.mayDress() end,
    dress = function(item) return LLMNPC_Items.dress(item) end,
    undress = function(item) return LLMNPC_Items.undress(item) end,
    name = function() return NAME end,
    speaking = function() return spokenLine and spokenLine.text or nil end,
    unread = function() return unread end,
    clearUnread = function() unread = 0 end,
    pointing = function() return pointedNames(pointing) end,
    -- Tests: the square a mark on something that walks is on now.
    markSquare = function() return mark and mark.square and (mark.square:getX() .. "," .. mark.square:getY()) or nil end,
    clearPointing = function() pointing = nil end,
    place = function()
        local ok, record = pcall(saved)
        return ok and record.chatPlace or nil
    end,
    setPlace = function(x, bottom)
        local ok, record = pcall(saved)
        if ok then record.chatPlace = { x = x, b = bottom } end
    end,
    -- The player's walkie-talkie for her bar: on, battery, channel, hers, in range; nil without one.
    radio = function()
        local item, data = playerRadio()
        if not data then return nil end
        local player = LLMNPC_Base.player()
        if not player then return nil end
        local hers = npc and not npc:isDead() and radioRange(npc, false) or nil
        local gap = 0
        if npc and player then gap = math.sqrt((player:getX() - npc:getX()) ^ 2 + (player:getY() - npc:getY()) ^ 2) end
        return {
            on = data:getIsTurnedOn(),
            power = data:getIsBatteryPowered() and data:getPower() or 1,
            battery = not data:getIsBatteryPowered() or data:getHasBattery(),
            channel = data:getChannel(),
            target = herChannel(),
            low = data:getMinChannelRange(),
            high = data:getMaxChannelRange(),
            inRange = hers ~= nil and gap <= math.min(hers, data:getTransmitRange()),
        }
    end,
    -- Tuning: quietly while the knob turns, with the game's click once she is found.
    tune = function(channel, found)
        local _, data = playerRadio()
        if not data then return end
        if found then data:setChannel(channel) else data:setChannelRaw(channel) end
    end,
    turnOnRadio = function()
        local _, data = playerRadio()
        if data then data:setIsTurnedOn(true) end
    end,
    -- What her body says for her portrait.
    faceSignals = function()
        if not npc or npc:isDead() then return {} end
        local feeling = ""
        pcall(function() feeling = npc:feeling() end)
        local result = npc:result()
        local ok, record = pcall(saved)
        return {
            asleep = npc:sleepingNow(),
            smoking = npc:smokingNow(),
            hurt = feeling == "hurt",
            uneasy = feeling == "uneasy",
            goodMood = feeling == "good",
            fleeing = result == "fleeing" or result == "retreating",
            fighting = result == "defending" or result == "fighting",
            affinity = LLMNPC_Affinity and LLMNPC_Affinity.level() or 0,
            love = LLMNPC_Affinity and LLMNPC_Affinity.bond() == "love" or false,
        }
    end,
    setRadioOpen = function(on) radioOpen = on == true end,
    historySize = function()
        local ok, record = pcall(saved)
        return ok and record.historySize or nil
    end,
    -- Everything her panel shows (LLMNPC_Panel.lua): read fresh each time, nil when she is not there.
    character = function()
        if not npc or npc:isDead() then return nil end
        local out = { name = NAME, items = {}, wounds = {}, skills = {} }
        local stats = npc:getStats()
        local function stat(name, scale)
            local ok, v = pcall(function() return stats:get(CharacterStat[name]) end)
            return ok and v and math.max(0, math.min(1, v / (scale or 1))) or 0
        end
        local body = npc:getBodyDamage()
        out.health = body and body:getOverallBodyHealth() / 100 or 1
        out.hunger, out.thirst, out.tired = stat("HUNGER"), stat("THIRST"), stat("FATIGUE")
        out.pain, out.stress, out.unhappy = stat("PAIN", 100), stat("STRESS"), stat("UNHAPPINESS", 100)
        local primary, secondary = npc:getPrimaryHandItem(), npc:getSecondaryHandItem()
        out.primary = primary and primary:getDisplayName() or nil
        out.secondary = (secondary and secondary ~= primary) and secondary:getDisplayName() or nil
        for _, perk in ipairs({ "Strength", "Fitness", "Aiming", "Blunt", "Axe", "SmallBlade", "Nimble", "Sneak", "FirstAid" }) do
            local ok, level = pcall(function() return npc:getPerkLevel(Perks[perk]) end)
            if ok then out.skills[#out.skills + 1] = { name = perk, level = level } end
        end
        if body then
            local parts = body:getBodyParts()
            for i = 0, parts:size() - 1 do
                local part = parts:get(i)
                local tags = {}
                if part:bleeding() then tags[#tags + 1] = "bleeding" end
                if part:bitten() then tags[#tags + 1] = "bite" end
                if part:deepWounded() then tags[#tags + 1] = "deep wound" end
                if part:isCut() then tags[#tags + 1] = "laceration" end
                if part:scratched() then tags[#tags + 1] = "scratch" end
                if part:bandaged() then tags[#tags + 1] = "bandaged" end
                local now = getTimestampMs()
                if #tags > 0 or part:getHealth() < 99.5 then woundRowUntil[i] = now + WOUND_ROW_MS end
                if now < (woundRowUntil[i] or 0) then
                    local ok, label = pcall(function() return BodyPartType.getDisplayName(part:getType()) end)
                    out.wounds[#out.wounds + 1] = { part = ok and label or tostring(part:getType()), tags = tags,
                        health = part:getHealth() / 100 }
                end
            end
        end
        local inventory = npc:getInventory()
        local items = inventory:getItems()
        local worn = npc:getWornItems()
        for i = 0, items:size() - 1 do
            local item = items:get(i)
            local isWorn = worn and worn:contains(item) or false
            local inHand = item == primary or item == secondary
            out.items[#out.items + 1] = { item = item, name = item:getDisplayName(), weight = item:getUnequippedWeight(),
                worn = isWorn, inHand = inHand, texture = item:getTex() }
        end
        out.weight = inventory:getCapacityWeight()
        out.capacity = inventory:getMaxWeight()
        return out
    end,
    -- Opens the game's own loot window on her container (whatever inventory UI is installed); false
    -- when she is out of reach.
    openInventory = function()
        if not LLMNPC_Items.herInReach() then return false end
        local page = getPlayerLoot(0)
        if not page then return false end
        page:setVisible(true)
        -- Expanded the way the window's own arrow does it (pinned); a collapsed window only opens
        -- while the mouse is over it.
        if not page.pin then page:setPinned() end
        page.isCollapsed = false
        page:clearMaxDrawHeight()
        page.collapseCounter = 0
        page:refreshBackpacks()
        local found = false
        for _, button in ipairs(page.backpacks or {}) do
            if button.inventory == npc:getInventory() then
                page:selectContainer(button)
                found = true
                break
            end
        end
        -- In front of the window whose button was clicked, which comes to the top after this click.
        local function raise()
            Events.OnTick.Remove(raise)
            page:bringToTop()
        end
        Events.OnTick.Add(raise)
        return found
    end,
    setHistorySize = function(w, h)
        local ok, record = pcall(saved)
        if ok then record.historySize = { w = w, h = h } end
    end,
    distance = function()
        local player = LLMNPC_Base.player()
        if not npc or npc:isDead() or not player then return 0 end
        return math.sqrt((player:getX() - npc:getX()) ^ 2 + (player:getY() - npc:getY()) ^ 2)
    end,
    send = function(text)
        if NpcFonts then NpcFonts.cover(text) end
        sendChat(text)
        local me = LLMNPC_Base.player(); if me then me:addLineChatElement(text) end   -- over his head, for him only: not the game's chat
    end,
    howHeard = function()
        local ok, how = pcall(howHeard)
        if not ok then return "near" end
        return how   -- nil when she cannot hear him: "or near" here showed "nearby" off her channel or far off
    end,
    name = function() return NAME end,
    history = function()
        local ok, record = pcall(saved)
        return ok and record.history or {}
    end,
    doing = function()
        if not npc or npc:isDead() then return LLMNPC_T("not here") end
        if npc:sleepingNow() then return LLMNPC_T("asleep") end
        local result = npc:result()
        local words = { following = "following you", halted = "waiting", walking = "on the move", arrived = "waiting",
            defending = "fighting", retreating = "backing off", fleeing = "running", fighting = "fighting",
            bandaging = "bandaging herself", treating = "bandaging", looting = "searching", eating = "eating",
            drinking = "drinking", sleeping = "asleep" }
        if result == "eating" and npc:smokingNow() then return LLMNPC_T("smoking") end
        return LLMNPC_T(words[result] or "")
    end,
    setTalk = function(name)
        if settings then settings.talk = name end
        if LLMNPC_Options and LLMNPC_Options.set then LLMNPC_Options.set("talk", name) end
        if useLink then BrainLink.setTalkativeness(name) end
    end,
    weapon = function() return npc and not npc:isDead() and npc:weaponKind() or "melee" end,
    hasGun = function() return npc and not npc:isDead() and npc:carriesGun() or false end,
    setWeapon = function(name)
        if not npc or npc:isDead() then return end
        log("weapon switch: " .. name .. " -> " .. tostring(npc:holdWeaponKind(name)))
    end,
    setFight = function(name)
        if LLMNPC_Options and LLMNPC_Options.set then LLMNPC_Options.set("fight", name) end
        if settings then settings.fight = name end
        if npc then npc:setFightStance(name) end
    end,
}

-- What a right-clicked thing is called, as the scan would put it: an item's name, a container's
-- type, furniture's own name.
local function nameOf(object)
    if instanceof(object, "IsoWorldInventoryObject") then
        local item = object:getItem()
        return item and item:getDisplayName() or nil
    end
    if instanceof(object, "IsoDeadBody") then return "dead body" end
    local sprite = object:getSprite()
    local props = sprite and sprite:getProperties()
    local custom = props and props:get("CustomName") or ""
    local container = object:getContainer()
    local kind = container and container:getType() or nil
    if custom ~= "" then
        local group = props:get("GroupName") or ""
        local name = group ~= "" and (group .. " " .. custom) or custom
        -- She knows a container by its kind (a Modern Oven is her "stove"): both, so she can tell which one is meant.
        if kind and kind ~= "" and not name:lower():find(kind:lower(), 1, true) then name = name .. " (" .. kind .. ")" end
        return name
    end
    return kind
end

local function pointAt(square, objects, who)
    local names = {}
    if who then names[1] = who:gsub("[|;]", " ") end
    for _, object in ipairs(objects) do
        local ok, name = pcall(nameOf, object)
        if ok and name and name ~= "" and #names < 6 then
            names[#names + 1] = name:gsub("[|;]", " ")
        end
    end
    local vehicle = square.getVehicleContainer and square:getVehicleContainer()
    if vehicle then names[#names + 1] = "vehicle" end
    -- The building by its corners: its id is past what a Lua number holds exactly.
    local def = square:getBuildingDef()
    return string.format("%d|%d|%d|%s|%s", square:getX(), square:getY(), square:getZ(),
        def and string.format("%d:%d:%d:%d", def:getX(), def:getY(), def:getX2(), def:getY2()) or "",
        table.concat(names, ";"))
end

-- The mouse over any window shown (her chat bar, the inventory) is not pointing at the world.
local function mouseOverUI()
    local uis = UIManager.getUI()
    for i = 1, uis:size() do
        local ui = uis:get(i - 1)
        if ui:isVisible() and ui:isMouseOver() then return true end
    end
    return false
end

local MARK_TILES = 25
local MARK_MS = 60000                       -- a mark he says nothing about goes by itself (not while her bar is open)
local MARK_COLOR = { 1.0, 0.7, 0.25 }

-- The mark's ring and glow off; the pointing with it, unless something else has been pointed at since.
local function clearMark()
    local old = mark
    if not old then return end
    mark = nil
    if pointing == old.cue then pointing = nil end
    pcall(function() if old.ring then old.ring:remove() end end)
    pcall(function()
        if old.object then
            old.object:setHighlighted(0, false)
            old.object:setOutlineHighlight(0, false)
        end
    end)
end

-- A zombie, an animal or a person drawn under the mouse. The game's picker takes only tiles and what stands fixed
-- on them, so a zombie he pointed at was "a spot" she knew nothing of (2026-12-20: "see that zombie over
-- there", "that one", "what top is he wearing"). Each one near the mouse is tried against where it is drawn.
local function characterAtMouse(player)
    local mx, my = getMouseX(), getMouseY()
    local zoom = getCore():getZoom(0)
    local best, bestGap = nil, nil
    local pz = math.floor(player:getZ())
    for z = math.max(0, pz - 3), pz + 3 do
        local wx, wy = ISCoordConversion.ToWorld(getMouseXScaled(), getMouseYScaled(), z)
        for dx = -3, 3 do
            for dy = -3, 3 do
                local sq = getCell():getGridSquare(math.floor(wx) + dx, math.floor(wy) + dy, z)
                local list = sq and sq:getMovingObjects()
                for i = 0, (list and list:size() or 0) - 1 do
                    local m = list:get(i)
                    -- Only one he can see now: a zombie behind a wall is not drawn, and is not his to point at.
                    if m ~= player and sq:isCanSee(player:getPlayerNum())
                            and (instanceof(m, "IsoZombie") or instanceof(m, "IsoAnimal") or instanceof(m, "IsoPlayer")) then
                        local sx, sy = isoToScreenX(0, m:getX(), m:getY(), m:getZ()), isoToScreenY(0, m:getX(), m:getY(), m:getZ())
                        local lying = m.isOnFloor and m:isOnFloor()
                        local half, up, down = (lying and 70 or 36) / zoom, (lying and 50 or 125) / zoom, 16 / zoom
                        if math.abs(mx - sx) <= half and my >= sy - up and my <= sy + down then
                            local gap = math.abs(mx - sx) + math.abs(my - (sy - up / 2)) / 2
                            if not bestGap or gap < bestGap then best, bestGap = m, gap end
                        end
                    end
                end
            end
        end
    end
    return best
end

-- Who that is, for her: "zombie: a man in T-shirt - Polo, Shorts" (what it wears is what he may ask about).
local function whoIsThat(m)
    if m == npc then return "self: " .. NAME end
    if instanceof(m, "IsoAnimal") then
        local ok, name = pcall(function() return m:getAnimalType() end)
        return "animal: " .. tostring(ok and name or "animal")
    end
    -- What shows: not underwear or socks ("what top is he wearing" was answered with boxers first).
    local worn = {}
    pcall(function()
        local visuals = m:getItemVisuals()
        for i = 0, visuals:size() - 1 do
            local script = visuals:get(i):getScriptItem()
            local name = script and script:getDisplayName()
            local place = script and tostring(script:getBodyLocation() or "") or ""
            place = place:lower()
            if name and #worn < 6 and not place:find("underwear") and not place:find("socks") then worn[#worn + 1] = name end
        end
    end)
    local what = instanceof(m, "IsoZombie") and "zombie" or "person"
    return what .. ": a " .. (m:isFemale() and "woman" or "man") .. (m.isOnFloor and m:isOnFloor() and ", on the ground" or "")
        .. (#worn > 0 and (" in " .. table.concat(worn, ", ")) or "")
end

local function setRing(square)
    pcall(function() if mark.ring then mark.ring:remove() end end)
    mark.ring = nil
    pcall(function()
        mark.ring = getWorldMarkers():addGridSquareMarker(square, MARK_COLOR[1], MARK_COLOR[2], MARK_COLOR[3], true, 0.75)
        mark.ring:setAlphaMin(0.7)      -- the game's own ring fades almost out between pulses
        mark.ring:setFadeSpeed(0.02)
    end)
end

-- Said, replaced by a right-click, or left alone too long: the mark is gone. A mark on something that walks goes
-- with it, and ends when that is dead or gone.
local function watchMark()
    if not mark then return end
    if mark.moving then
        local m = mark.moving
        local square = m:getCurrentSquare()
        local gone = square == nil or (m.isDead and m:isDead())
        pcall(function() if not m:isExistInTheWorld() then gone = true end end)
        if gone then
            clearMark()
            local me = LLMNPC_Base.player()
            if me then me:setHaloNote(LLMNPC_T("The one you pointed at is gone."), 220, 220, 220, 250) end
            return
        end
        if square ~= mark.square then
            local cue = pointAt(square, {}, mark.who)
            if pointing == mark.cue then pointing = cue end
            mark.cue, mark.square = cue, square
            setRing(square)
        end
    end
    local now = getTimestampMs()
    local bar = LLMNPC_Chat and LLMNPC_Chat.instance
    if bar and bar:isVisible() then mark.at = now end
    if pointing ~= mark.cue or now - mark.at > MARK_MS then clearMark() end
end

-- What is on a square besides its floor.
local function thingsOn(square)
    local objects = {}
    local list = square:getObjects()
    for i = 0, list:size() - 1 do
        local object = list:get(i)
        if object ~= square:getFloor() then objects[#objects + 1] = object end
    end
    local still = square:getStaticMovingObjects()
    for i = 0, still:size() - 1 do objects[#objects + 1] = still:get(i) end
    local items = square:getWorldObjects()
    for i = 0, items:size() - 1 do objects[#objects + 1] = items:get(i) end
    return objects
end

-- Pointing, in two presses (2026-12-22: "the pointer would move with the player's mouse when they press the
-- mid mouse, but it only is pasted to the conversation when the player clicks again", so that he sees what the
-- mode is for). The first press of the point key or the middle button starts aiming: a ring follows the mouse and
-- names what it is on. The second press marks that: it becomes what his next line is about, as "Talk about this"
-- does after a right-click, and stays ringed until then. A second press over nothing, or no press for a while,
-- ends it with nothing marked.
local AIM_MS = 20000
local AIM_COLOR = { 1.0, 0.9, 0.6 }
local aim = nil         -- { at, key, target, ring, object } while he is aiming
local aimCancelledAt = 0  -- when a right-click ended the aiming: that click opens no menu

-- What the mouse is on: { square, cue, key, moving, who, picked }, or nil and why ("ui", "none", "far").
local function targetAtMouse(player)
    if mouseOverUI() then return nil, "ui" end
    -- A zombie, an animal or a person under the mouse comes first: it stands in front of the tiles behind it.
    local moving = nil
    pcall(function() moving = characterAtMouse(player) end)
    if moving and moving:getCurrentSquare() then
        local square, who = moving:getCurrentSquare(), whoIsThat(moving)
        local dx, dy = moving:getX() - player:getX(), moving:getY() - player:getY()
        if dx * dx + dy * dy > MARK_TILES * MARK_TILES then return nil, "far" end
        return { square = square, cue = pointAt(square, {}, who), key = moving, moving = moving, who = who }
    end
    -- The thing drawn under the mouse, as a right-click takes it (a door or a tree stands taller than its tile);
    -- over bare ground, the square.
    local picked = nil
    pcall(function() picked = NpcPick.under(getMouseX(), getMouseY()) end)
    local square = picked and picked:getSquare()
    local objects = {}
    if square and picked ~= square:getFloor() then
        objects[1] = picked
    else
        picked = nil
        if not square then
            local z = math.floor(player:getZ())
            local wx, wy = ISCoordConversion.ToWorld(getMouseXScaled(), getMouseYScaled(), z)
            square = getCell():getGridSquare(math.floor(wx), math.floor(wy), z)
        end
        if not square then return nil, "none" end
        objects = thingsOn(square)
    end
    local dx, dy = square:getX() + 0.5 - player:getX(), square:getY() + 0.5 - player:getY()
    if dx * dx + dy * dy > MARK_TILES * MARK_TILES then return nil, "far" end
    local cue = pointAt(square, objects)
    return { square = square, cue = cue, key = picked or cue, picked = picked }
end

local function clearAimLook()
    if not aim then return end
    pcall(function() if aim.ring then aim.ring:remove() end end)
    pcall(function() if aim.object then aim.object:setHighlighted(0, false) end end)
    aim.ring, aim.object = nil, nil
end

local function clearAim()
    clearAimLook()
    aim = nil
end

-- For her chat bar's "Pointing mode on" tag, and its cross: aiming or a mark, both end.
LLMNPC_Link.aiming = function() return aim ~= nil end
LLMNPC_Link.clearPointing = function() clearAim(); pointing = nil end

-- While he aims: the ring goes where the mouse goes.
local function watchAim()
    if not aim then return end
    local player = LLMNPC_Base.player()
    if not player or getTimestampMs() - aim.at > AIM_MS then
        clearAim()
        if player then player:setHaloNote(LLMNPC_T("Pointing at nothing now."), 220, 220, 220, 200) end
        return
    end
    local target, why = targetAtMouse(player)
    local key = target and target.key or why
    if key == aim.key and (not target or target.square == (aim.target and aim.target.square)) then return end
    clearAimLook()
    aim.key, aim.target = key, target
    if not target then
        if why == "far" then player:setHaloNote(LLMNPC_T("Too far to point at."), 255, 200, 100, 120) end
        return
    end
    pcall(function()
        aim.ring = getWorldMarkers():addGridSquareMarker(target.square, AIM_COLOR[1], AIM_COLOR[2], AIM_COLOR[3], true, 0.6)
        aim.ring:setAlphaMin(0.35)
        aim.ring:setFadeSpeed(0.03)
    end)
    pcall(function()
        if target.picked then
            target.picked:setHighlightColor(0, AIM_COLOR[1], AIM_COLOR[2], AIM_COLOR[3], 0.7)
            target.picked:setHighlighted(0, true, false)
            aim.object = target.picked
        end
    end)
    -- No name over his head: the ring and the highlight say what is meant (2026-12-22).
end

markAtMouse = function()
    local player = LLMNPC_Base.player()
    if not player or not npc or npc:isDead() or not LLMNPC_Story.recruited() then return end
    if not aim then
        -- First press: the old mark is off, and he aims.
        clearMark()
        aim = { at = getTimestampMs() }
        watchAim()
        if aim and not aim.target then player:setHaloNote(LLMNPC_T("Move the mouse onto something and press again to point at it. Right-click cancels."), 235, 225, 190, 250) end
        return
    end
    -- Second press: what the mouse is on now is the mark.
    local target, why = targetAtMouse(player)
    clearAim()
    if not target then
        player:setHaloNote(why == "far" and LLMNPC_T("Too far to point at.") or LLMNPC_T("Pointing at nothing now."), 220, 220, 220, 200)
        return
    end
    pointing = target.cue
    mark = { cue = target.cue, at = getTimestampMs(), object = target.picked, moving = target.moving, who = target.who,
             square = target.moving and target.square or nil }
    if target.moving then
        setRing(target.square)
    else
        pcall(function()
            mark.ring = getWorldMarkers():addGridSquareMarker(target.square, MARK_COLOR[1], MARK_COLOR[2], MARK_COLOR[3], true, 0.75)
            mark.ring:setAlphaMin(0.7)      -- the game's own ring fades almost out between pulses
            mark.ring:setFadeSpeed(0.02)
        end)
        pcall(function()
            if target.picked then
                target.picked:setHighlightColor(0, MARK_COLOR[1], MARK_COLOR[2], MARK_COLOR[3], 1)
                target.picked:setHighlighted(0, true, false)
            end
        end)
    end
    log("point key: " .. target.cue)
end

-- The landline (Phase 4, 2026-11-15): the game's desk and wall phones and payphones. The player calls
-- from one with a live line (the building has power, or the grid is still on); she picks up when the
-- building she is in has a phone too (at home, say). While he stays at his phone, they talk as over
-- the radio. No minigame yet: a few seconds of ringing, then she answers or nobody does.
local PHONE_RING_TICKS = 150
local PHONE_SEARCH_TILES = 14

local function isPhone(object)
    local sprite = object and object.getSprite and object:getSprite()
    local name = sprite and sprite:getName() or ""
    local n = tonumber(name:match("^location_business_office_generic_02_(%d+)$") or "")
    if n and n <= 19 then return true end
    n = tonumber(name:match("^walls_decoration_01_(%d+)$") or "")
    return n ~= nil and n >= 36 and n <= 39
end

local function lineLive(square)
    return square ~= nil and (square:haveElectricity() or getWorld():isHydroPowerOn())
end

-- A phone in the building she is in, with a live line: where she would pick up.
local function phoneNearHer()
    if not npc then return nil end
    local x, y, z = math.floor(npc:getX()), math.floor(npc:getY()), math.floor(npc:getZ())
    for dx = -PHONE_SEARCH_TILES, PHONE_SEARCH_TILES do
        for dy = -PHONE_SEARCH_TILES, PHONE_SEARCH_TILES do
            local square = getCell():getGridSquare(x + dx, y + dy, z)
            if square and NpcSite.sameBuilding(x, y, z, x + dx, y + dy, z) then
                local objects = square:getObjects()
                for i = 0, objects:size() - 1 do
                    if isPhone(objects:get(i)) and lineLive(square) then return objects:get(i) end
                end
            end
        end
    end
    return nil
end

local function callHer(phone)
    local player = LLMNPC_Base.player()
    if not player then return end
    local square = phone:getSquare()
    if not lineLive(square) then
        player:setHaloNote(LLMNPC_T("The line is dead."), 255, 200, 100, 300)
        return
    end
    phoneCall = { x = square:getX() + 0.5, y = square:getY() + 0.5, z = square:getZ(), state = "ringing", at = ticks }
    pcall(function() player:playSound("PhoneRinging") end)
    player:setHaloNote(LLMNPC_T("Ringing..."), 220, 220, 220, 200)
    log("phone: calling")
end

local function watchPhone()
    if not phoneCall then return end
    local player = LLMNPC_Base.player()
    if not player then return end
    if phoneCall.state == "ringing" then
        if ticks - phoneCall.at < PHONE_RING_TICKS then return end
        if npc and not npc:isDead() and npc:downPhase() ~= "down" and not npc:sleepingNow() and phoneNearHer() then
            phoneCall.state = "on"
            player:setHaloNote(LLMNPC_T("%1 picked up.", NAME), 160, 255, 160, 300)
            addHistory("her", "(picks up the phone)", true)
            if LLMNPC_Chat and LLMNPC_Chat.open then LLMNPC_Chat.open(nil) end
            log("phone: she picked up")
        else
            phoneCall = nil
            player:setHaloNote(LLMNPC_T("No answer."), 255, 200, 100, 300)
            log("phone: no answer")
        end
        return
    end
    if not onThePhone(player) then
        phoneCall = nil
        player:setHaloNote(LLMNPC_T("You hung up."), 220, 220, 220, 200)
        log("phone: hung up")
    end
end

-- For tests: the same steps as the menu.
LLMNPC_Phone = { call = callHer, nearHer = phoneNearHer, isPhone = isPhone, state = function() return phoneCall and phoneCall.state or "none" end }

-- What he clicked, for the orders below: a zombie standing on the square or one beside it, a container, a thing
-- lying on the floor.
local function clickedZombie(square)
    for dx = -1, 1 do
        for dy = -1, 1 do
            local sq = getCell():getGridSquare(square:getX() + dx, square:getY() + dy, square:getZ())
            local moving = sq and sq:getMovingObjects()
            for i = 0, (moving and moving:size() or 0) - 1 do
                local z = moving:get(i)
                if instanceof(z, "IsoZombie") and not z:isDead() then return z end
            end
        end
    end
    return nil
end

-- Orders about the spot he right-clicked (2026-12-14: no time to type in a fight or on the run). Each is
-- sent to her as if typed, pointing at that spot, as "Talk about this" does with what he then types.
local function spotOrders(menu, square, objects, nearHer, onHer)
    local function order(label, line, here)
        menu:addOption(LLMNPC_T(label), nil, function()
            pointing = not here and pointAt(square, objects) or nil
            sendChat(LLMNPC_T(line))
        end)
    end
    -- The click was on her (2026-12-16: too many options there, and "Fight this" or "Talk about this" make no
    -- sense about herself): only what is about the two of them.
    if onHer then
        order("Follow me", "Follow me", true)
        order("Wait here", "Wait here", true)
        return
    end
    menu:addOption(LLMNPC_T("Talk about this"), nil, function()
        pointing = pointAt(square, objects)
        LLMNPC_Chat.open(nil)
    end)
    if clickedZombie(square) then order("Fight this", "Kill that one") end
    local box = false
    for _, object in ipairs(objects) do
        if object ~= npc and object:getContainer() then box = true end
    end
    if box then order("Search this", "Search this") end
    local floor = square:getWorldObjects()
    if floor and floor:size() > 0 then order("Pick this up", "Pick this up") end
    if not nearHer then
        order("Go there", "Go there")
        order("Wait there", "Go there and wait")
    end
    order("Follow me", "Follow me", true)     -- about him, not the spot
    order("Wait here", "Wait here", true)
end

-- Right-click on anything in the world: her submenu, with "Talk about this": the chat box opens and what the
-- player types goes to her with the spot he pointed at.
local function onWorldMenu(playerNum, context, worldobjects, test)
    if test or not npc or npc:isDead() or playerNum ~= 0 then return end
    local square = ISWorldObjectContextMenu.fetchVars and ISWorldObjectContextMenu.fetchVars.clickedSquare
    local objects = {}
    for _, object in ipairs(worldobjects) do
        if instanceof(object, "IsoObject") then
            objects[#objects + 1] = object
            square = square or object:getSquare()
        end
    end
    if not square then return end
    -- A phone among what he clicked: call her on it (only once she is with him: she would not know it otherwise).
    if LLMNPC_Story.recruited() then
        local phone = nil
        for _, object in ipairs(objects) do if isPhone(object) then phone = object end end
        if not phone then
            local here = square:getObjects()
            for i = 0, here:size() - 1 do if isPhone(here:get(i)) then phone = here:get(i) end end
        end
        if phone then
            if phoneCall then
                context:addOption(LLMNPC_T("Hang up"), nil, function() phoneCall = nil end)
            else
                context:addOption(LLMNPC_T("Call %1", NAME), phone, function(target)
                    local player = LLMNPC_Base.player()
                    if not player then return end
                    local sq = target:getSquare()
                    if math.sqrt((player:getX() - sq:getX() - 0.5) ^ 2 + (player:getY() - sq:getY() - 0.5) ^ 2) > PHONE_REACH then
                        ISTimedActionQueue.add(ISWalkToTimedAction:new(player, target:getSquare()))
                    end
                    callHer(target)
                end)
            end
        end
    end
    -- Right-clicking her (the game's clicked character, or her square or one beside it, since her
    -- sprite stands taller than her tile): a second way into her panel, besides the sidebar face.
    local fetched = ISWorldObjectContextMenu.fetchVars and ISWorldObjectContextMenu.fetchVars.clickedPlayer
    local here = npc:getSquare()
    local nearHer = fetched == npc or (here and here:getZ() == square:getZ()
            and math.abs(here:getX() - square:getX()) <= 1 and math.abs(here:getY() - square:getY()) <= 1)
    -- Everything about her in one submenu named for her (2026-12-12; 2026-12-14 "Talk about this" and orders
    -- for the spot clicked too): first what is about this spot, then, by her, the same list as the button in her bar
    -- (LLMNPC_ChatMenu).
    local player = LLMNPC_Base.player()
    local recruited = LLMNPC_Story.recruited()
    local menu = (nearHer or recruited) and ISContextMenu:getNew(context) or nil
    LLMNPC_Down.cleanMenu(context, nearHer)
    if menu and recruited then
        local onHer = fetched == npc or (here ~= nil and here == square)
        spotOrders(menu, square, objects, nearHer, onHer)
        if nearHer then LLMNPC_ChatMenu.fillInto(menu, player, true) end
    elseif menu then
        -- Before she has joined him, none of our options (2026-11-28; her chat box opens when she calls to
        -- him), but treating her while she is down, and asking her along while she waits about.
        LLMNPC_Down.fill(menu, player, true)
        if LLMNPC_Story.met() and LLMNPC_Story.phase() == "waiting" then
            menu:addOption(LLMNPC_T("Ask her to come with you"), nil, function() LLMNPC_Story.askAgain() end)
        end
    end
    if menu and not menu:isEmpty() then
        -- Her name only once she is with him (2026-12-16: he does not know it before).
        context:addSubMenu(context:addOption((recruited or (LLMNPC_Story.nameKnown and LLMNPC_Story.nameKnown())) and NAME or LLMNPC_T("Survivor")), menu)
    end
end

Events.OnFillWorldObjectContextMenu.Add(onWorldMenu)
-- The right-click that ended the aiming is not also a right-click on the world.
Events.OnFillWorldObjectContextMenu.Add(function(playerNum, context)
    if getTimestampMs() - aimCancelledAt < 1500 and context then
        pcall(function() context:clear() end)
        pcall(function() context:closeAll() end)
        pcall(function() context:setVisible(false) end)
    end
end)

-- First in her menu: her windows.
require "LLMNPC_Chat"
LLMNPC_ChatMenu.add("windows", function(context)
    if not LLMNPC_Story.recruited() then return end
    if LLMNPC_Panel then context:addOption(LLMNPC_T("%1's status", NAME), nil, function() LLMNPC_Panel.open() end) end
    if LLMNPC_ScheduleUI then context:addOption(LLMNPC_T("%1's schedule", NAME), nil, function() LLMNPC_ScheduleUI.open() end) end
end, 10)

-- Right-clicking a two-way radio in the inventory: "Talk to Amy" opens her bar, which shows the
-- walkie-talkie when she is out of earshot (2026-11-09).
local function onInventoryMenu(playerNum, context, items)
    if not LLMNPC_Story.recruited() then return end
    for _, entry in ipairs(items) do
        local item = entry
        if type(entry) == "table" and entry.items then item = entry.items[1] end
        local data = item and instanceof(item, "Radio") and item:getDeviceData() or nil
        if data and data:getIsTwoWay() and npc then
            context:addOption(LLMNPC_T("Talk to %1", NAME), item, function() LLMNPC_Chat.openRadio() end)
            return
        end
    end
    -- Any other item, his, hers or in a container nearby: "Talk to Amy about this" points at it, so "take this"
    -- or "give me this" means that item (2026-11-20).
    if not npc or npc:isDead() or playerNum ~= 0 then return end
    local list = ISInventoryPane.getActualItems(items)
    local item = list and list[1]
    if not item then return end
    -- Her submenu (2026-12-16), as on a right-click in the world: talk about it, then what can be done with it
    -- at once (give, take back, drop, wear: LLMNPC_Items.itemMenu), or "Take this" for a thing lying elsewhere.
    local function pointAtItem(it)
        local player = LLMNPC_Base.player()
        if not player then return false end
        local box = it:getContainer()
        local where, square, objects = "there", nil, {}
        -- Hers first: she is a player to the game, so her things count as "in a player's inventory" too.
        if LLMNPC_Items.isHers(box) then
            where, square = "hers", npc:getSquare()
        elseif it:isInPlayerInventory() then
            where, square = "his", player:getSquare()
        elseif it:getWorldItem() then
            square, objects = it:getWorldItem():getSquare(), { it:getWorldItem() }
        elseif box and box:getParent() then
            local parent = box:getParent()
            square, objects = parent:getSquare(), { parent }
        end
        square = square or player:getSquare()
        if not square then return false end
        local name = (it:getDisplayName() or it:getType()):gsub("[|;:]", " ")
        if where ~= "there" then objects = {} end
        local cue = pointAt(square, objects)
        if where ~= "there" then cue = cue:gsub("|[^|]*$", "|" .. name) end
        pointing = cue .. "|item:" .. where .. ":" .. name
        pointedItemId = where == "his" and it:getID() or -1
        return true
    end
    local menu = ISContextMenu:getNew(context)
    menu:addOption(LLMNPC_T("Talk about this"), item, function(it)
        if pointAtItem(it) then LLMNPC_Chat.open(nil) end
    end)
    if not LLMNPC_Items.isHers(item:getContainer()) and not item:isInPlayerInventory() then
        menu:addOption(LLMNPC_T("Take this"), item, function(it)
            if pointAtItem(it) then sendChat(LLMNPC_T("Take this")) end
        end)
    end
    pcall(LLMNPC_Items.itemMenu, menu, list)
    context:addSubMenu(context:addOption(NAME), menu)
end

Events.OnFillInventoryObjectContextMenu.Add(onInventoryMenu)

-- Her brain gets no answers (a refused key, no credit, no connection): the player is told why, and again every
-- minute while it lasts (2026-12-22: she only stood silent).
local troubleToldAt = -1e9
local function watchTrouble()
    local why = BrainLink.trouble()
    local now = getTimestampMs() / 1000
    if why == nil or why == "" or now - troubleToldAt < 60 then return end
    troubleToldAt = now
    log("brain trouble: " .. why)
    local player = LLMNPC_Base.player()
    if player then
        player:setHaloNote(LLMNPC_T("%1 can't think: %2. See Options, Mods, NextGen NPC.", NAME, LLMNPC_T(why)), 255, 200, 100, 900)
    end
end

local function onTick()
    ticks = ticks + 1
    if ticks % 120 == 0 then pcall(watchTrouble) end
    if ticks % 180 == 0 then pcall(watchFightSetting) end
    if ticks % 30 == 0 then pcall(LLMNPC_Items.watchReach); pcall(LLMNPC_Items.packBag); pcall(LLMNPC_Items.flushMoved) end
    if ticks % 300 == 0 then pcall(LLMNPC_Items.markKeepsakes) end
    if ticks % 10 == 0 and LLMNPC_Base.player() then pcall(LLMNPC_Story.watchShout, LLMNPC_Base.player()) end
    if ticks % 60 == 0 then
        local ok, err = pcall(LLMNPC_Story.tick)
        if not ok then log("story failed: " .. tostring(err)) end
    end
    if ticks % 60 == 0 and LLMNPC_Packs and npc and not npc:isDead() and LLMNPC_Story.recruited() then
        LLMNPC_Packs.her = npc
        LLMNPC_Packs.call("onEverySecond", npc, LLMNPC_Base.player())   -- her pack's events
    end
    if ticks % 600 == 0 and LLMNPC_Affinity and npc and not npc:isDead() and LLMNPC_Story.recruited() then
        pcall(function()
            local player = LLMNPC_Base.player()
            if not player then return end
            local apart = math.sqrt((player:getX() - npc:getX()) ^ 2 + (player:getY() - npc:getY()) ^ 2)
            local result = npc:result()
            LLMNPC_Affinity.tick(apart, result == "halted" or result == "arrived")
        end)
    end
    if spokenLine and ticks - spokenLine.at >= RADIO_SETTLE_TICKS then
        addHistory("her", spokenLine.text, spokenLine.radio)
        if spokenLine.radio then pcall(drainRadio) end
        -- With her bar shut, the pill counts what she said (no lines over the player's head).
        if not (LLMNPC_Chat and LLMNPC_Chat.instance) then unread = unread + 1 end
        spokenLine = nil
    end
    if ticks % 10 == 0 and phoneCall then pcall(watchPhone) end
    if ticks % 10 == 0 and mark then pcall(watchMark) end
    -- A right-click while aiming ends it with nothing marked (2026-12-22: how does he leave the mode without
    -- choosing?), as it ends the game's own build cursor.
    if aim then
        local ok, down = pcall(isMouseButtonDown, 1)
        if ok and down == true then
            clearAim()
            aimCancelledAt = getTimestampMs()
            local me = LLMNPC_Base.player()
            if me then me:setHaloNote(LLMNPC_T("Pointing at nothing now."), 220, 220, 220, 200) end
        end
    end
    if aim and ticks % 3 == 0 then pcall(watchAim) end
    -- The middle mouse button points, as the point key does (2026-12-20: Mouse 3 points, 4 talks, 5 opens her bar).
    local middle = false
    if markAtMouse and LLMNPC_Options and LLMNPC_Options.pointMouse and LLMNPC_Options.pointMouse() and not isGamePaused() then
        local ok, down = pcall(isMouseButtonDown, 2)
        middle = ok and down == true
    end
    if middle and not middleWasDown then
        local ok, err = pcall(markAtMouse)
        if not ok then log("point button failed: " .. tostring(err)) end
    end
    middleWasDown = middle
    if ticks % POLL_TICKS == 0 then pcall(readCommands) end
    if ticks % STATE_TICKS == 0 then
        local ok, err = pcall(writeState)
        if not ok then log("state failed: " .. tostring(err)) end
    end
end

-- What happened, as the game saw it, for her memory: who killed a zombie, who bandaged whom.
-- Numbered so the brain takes each once; the last few are kept in the state file.

local function whoIs(character)
    if character == nil then return "none" end
    if character == npc then return "her" end
    if character == LLMNPC_Base.player() then return "player" end
    return "other"
end

local function remember(list, text)
    happened.count = happened.count + 1
    list[#list + 1] = happened.count .. "|" .. text
    if #list > HAPPENED_KEEP then table.remove(list, 1) end
end

local function onZombieDead(zombie)
    local ok, killer = pcall(function() return zombie:getAttackedBy() end)
    remember(happened.kills, string.format("%s|%.1f|%.1f", whoIs(ok and killer or nil), zombie:getX(), zombie:getY()))
    if LLMNPC_Affinity and npc and not npc:isDead() and LLMNPC_Base.player() then
        local player = LLMNPC_Base.player()
        local apart = math.sqrt((player:getX() - npc:getX()) ^ 2 + (player:getY() - npc:getY()) ^ 2)
        pcall(LLMNPC_Affinity.killed, whoIs(ok and killer or nil), apart)
    end
end

-- Vanilla bandaging is one timed action that knows who does it and to whom.
local function watchBandaging()
    if not ISApplyBandage or ISApplyBandage.llmnpcWatched then return end
    local complete = ISApplyBandage.complete
    ISApplyBandage.complete = function(self, ...)
        local result = complete(self, ...)
        if self.doIt and result ~= false then
            local part = self.bodyPart and tostring(self.bodyPart:getType()) or "?"
            remember(happened.care, whoIs(self.character) .. "|" .. whoIs(self.otherPlayer) .. "|" .. part)
        end
        return result
    end
    ISApplyBandage.llmnpcWatched = true
end

-- "Searched" means the player really looked inside. The game's own explored flag cannot say
-- so: the loot window picks a container by itself as he walks past, and that sets it, so every
-- container read "searched" (held-out test, 2026-11-06). Marked here instead, on the object's
-- mod data (kept in the save): when he clicks a container, steps to another with the keys or the
-- wheel, or moves an item into or out of one. Surroundings.searched reads the mark.
local function markSearched(container)
    local object = container and container:getParent()
    if object and instanceof(object, "IsoObject") and not instanceof(object, "IsoMovingObject") then
        object:getModData().llmnpcSearched = true
    end
end

local function watchSearching()
    if not ISInventoryPage or ISInventoryPage.llmnpcWatched then return end
    for _, name in ipairs({"onBackpackClick", "selectPrevContainer", "selectNextContainer", "onMouseWheel"}) do
        local original = ISInventoryPage[name]
        if original then
            ISInventoryPage[name] = function(self, ...)
                local result = original(self, ...)
                if not self.onCharacter then
                    pcall(markSearched, self.inventoryPane and self.inventoryPane.inventory)
                end
                return result
            end
        end
    end
    if ISInventoryTransferAction then
        local perform = ISInventoryTransferAction.perform
        ISInventoryTransferAction.perform = function(self, ...)
            pcall(markSearched, self.srcContainer)    -- took something out, or
            pcall(markSearched, self.destContainer)   -- put something in: he had it open
            return perform(self, ...)
        end
    end
    ISInventoryPage.llmnpcWatched = true
end
local function onDeath(character)
    if character == npc then
        local record = saved()
        record.forename, record.x, record.y, record.z = nil, nil, nil, nil
        NpcBody.forgetCharacter()
        log("she died")
    end
end

Events.OnSave.Add(onSave)
Events.OnZombieDead.Add(onZombieDead)
Events.OnZombieDead.Add(function(zombie) pcall(LLMNPC_Story.onZombieDead, zombie) end)
Events.OnCharacterDeath.Add(onDeath)
Events.OnPlayerDeath.Add(function(character) pcall(LLMNPC_Story.onPlayerDeath, character) end)
Events.OnCreatePlayer.Add(function(index, player) pcall(LLMNPC_Story.onCreatePlayer, index, player) end)
Events.OnKeyPressed.Add(onKeyPressed)

-- Starts her brain with the player's settings (Options > Mods > NextGen NPC). Without a key she cannot
-- think, and the player is told where to put one.
local function startBrain()
    settings = LLMNPC_Options and LLMNPC_Options.get() or nil
    if settings == nil or settings.external then
        useLink = false
        log("brain: external, through files")
        return
    end
    useLink = true
    pcall(applyFightSetting)   -- a restored body spawned before the settings were read
    if VoiceInput then
        pcall(function() VoiceInput.configure(settings.apiKey or "", settings.speechKey or "", LLMNPC_Options.text(settings)) end)
    end
    BrainLink.defaultCard(LLMNPC_Packs.id() or "")     -- with no card named in the options: her pack's own
    local why = BrainLink.start(settings.apiKey or "", LLMNPC_Options.text(settings))
    NAME = BrainLink.npcName() or NAME
    if why ~= "" then
        log("brain not started: " .. tostring(why))
        local player = LLMNPC_Story.him()
        if player then
            local text = tostring(why):find("no API key", 1, true)
                and LLMNPC_T("%1 can't think yet: add an API key in Options, Mods, NextGen NPC", NAME)
                or LLMNPC_T("%1 can't start: %2", NAME, tostring(why))
            player:setHaloNote(text, 255, 200, 100, 900)
        end
    else
        log("brain started inside the game")
    end
end

Events.OnGameStart.Add(function()
    local writer = getFileWriter(IN_FILE, true, false)  -- nothing from an earlier session runs
    if writer then writer:close() end
    local chat = getFileWriter(CHAT_FILE, true, false)
    if chat then chat:close() end
    -- The framework alone, or a save whose character mod is off: nobody is made, and he is told why.
    if not LLMNPC_Packs.id() then
        local record = saved()
        local why = record.forename
            and LLMNPC_T("%1 is in this save, but her character mod is not enabled. Enable it for this save (Load, More, Choose mods).", record.forename)
            or LLMNPC_T("NextGen NPC: no character is enabled. Enable a character mod, such as NextGen NPC - Amy.")
        log("no character: " .. why)
        local told = 0
        local function tell()
            told = told + 1
            if told == 300 then
                local player = LLMNPC_Base.player()
                if player then player:setHaloNote(why, 255, 200, 100, 1200) end
                Events.OnTick.Remove(tell)
            end
        end
        Events.OnTick.Add(tell)
        return
    end
    herName()
    -- In the chat's address book (LLMNPC_Talk): said to her alone, or to everyone (heard the same way for now).
    LLMNPC_Talk.register(LLMNPC_Packs.id(), {
        name = function() return NAME end,
        send = function(text) LLMNPC_Link.send(text) end,
        hear = function(text, how) sendChat(text) end,
        here = function() return npc ~= nil end,
    })
    restore()
    pcall(LLMNPC_Story.applyPack)
    pcall(LLMNPC_Story.start)
    pcall(LLMNPC_Story.hookEmotes)
    startBrain()
    watchBandaging()
    watchSearching()
    Events.OnTick.Add(onTick)
    log("bridge loaded")
end)

-- Following him down, she stays at a ladder's top while zombies she cannot clear stand at its foot (NpcBody). After
-- a while of that her brain is told once, so she says why she is not coming (2026-12-22: she waited without a word).
local ladderToldAt, ladderTicks = -1e9, 0
local LADDER_TELL_AGAIN_S = 120      -- her follow step starts over while she waits; one telling per wait, not one per start
Events.OnTick.Add(function()
    ladderTicks = ladderTicks + 1
    if ladderTicks % 60 ~= 0 then return end
    local ok, long = pcall(function() return npc ~= nil and not npc:isDead() and npc:ladderWaitsLong() end)
    local now = getTimestampMs() / 1000
    if ok and long and now - ladderToldAt > LADDER_TELL_AGAIN_S then
        ladderToldAt = now
        if LLMNPC_Packs and LLMNPC_Packs.tell then
            LLMNPC_Packs.tell("You were following the player down a ladder, but zombies stand at its foot and you cannot clear them"
                .. " from up here, so you are staying at the top until its foot is clear. Tell the player so in one short line, and keep following"
                .. " (plan: follow again): you come down by yourself once it is clear.", true)
        end
    end
end)
