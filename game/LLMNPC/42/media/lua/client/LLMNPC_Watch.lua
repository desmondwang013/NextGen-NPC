-- What she sees him do (2026-12-11: "she'd occasionally comment on what the player is doing... if the player
-- made something, she'd say something; if the player looted some stuff... but don't make it too frequent and empty";
-- and "she'd also remark sometimes at player's habit too if she observes that pattern"). The game's own timed
-- actions, when he finishes one in her sight (within SIGHT tiles, same floor, she can see him, awake): his crafting,
-- building, looting (one note a search), reading, cooking and the rest. Each goes to her brain as a short fact for her
-- day ("what you saw the player do"); a few are worth a word (the first time he builds or makes a thing, a gun or a
-- rare find, a big haul): the brain decides when, by her talk setting and only when calm (Brain.hearSeen). Counts of
-- each kind are kept by game day; something he does a lot over the last HABIT_DAYS days is a habit of his: she sees
-- the list every turn, and a new one may get a word of its own, once in HABIT_AGAIN_HOURS.
-- Core: no character is named here; her brain words it in her own voice.

LLMNPC_Watch = LLMNPC_Watch or {}
local W = LLMNPC_Watch

W.SIGHT = 20                  -- tiles
W.GROUP_SECONDS = 15          -- a run of the same thing (a search, five planks) is one note once it stops this long
W.KEEP = 8                    -- notes in the state line (each heard once by the brain)
W.HABIT_DAYS = 3
W.HABIT_AGAIN_HOURS = 72      -- in-game hours before the same habit may get a word again
W.BIG_HAUL = 15               -- things taken in one search
W.HAUL_NAMED = 3              -- things named in a search note

-- kind: { at least this many in HABIT_DAYS to be a habit, how the habit reads }
W.HABITS = {
    loot = { 120, "takes everything he finds" },
    craft = { 15, "is always making things" },
    build = { 8, "keeps building" },
    read = { 4, "reads a lot" },
    exercise = { 3, "works out" },
    eat = { 14, "eats a lot" },
    smoke = { 8, "smokes a lot" },
    pills = { 5, "takes a lot of pills" },
    farm = { 8, "tends the garden" },
    chop = { 5, "chops down trees" },
    forage = { 4, "forages" },
    wash = { 4, "keeps himself clean" },
    furniture = { 6, "keeps moving furniture around" },
    barricade = { 6, "barricades everything" },
    repair = { 4, "fixes things up" },
    corpses = { 5, "deals with the bodies" },
    fish = { 4, "goes fishing" },
}

local function log(text) print("[LLMNPC] watch: " .. text) end

local function hex(text)
    return (tostring(text):gsub(".", function(c) return string.format("%02x", string.byte(c)) end))
end

local function store()
    local d = ModData.getOrCreate("LLMNPC")
    d.watch = d.watch or { days = {}, firsts = {}, habitSaid = {} }
    local w = d.watch
    w.days, w.firsts, w.habitSaid = w.days or {}, w.firsts or {}, w.habitSaid or {}
    return w
end

local function hours() return getGameTime():getWorldAgeHours() end
-- The calendar day (it turns at midnight), counted from the day the world began.
local function today() return math.floor((hours() - getGameTime():getTimeOfDay()) / 24 + 0.5) end

local function nameOf(item)
    local ok, name = pcall(function() return item:getDisplayName() end)
    return ok and name or "something"
end

-- She sees him now: near, same floor, awake, in her sight.
function W.sees(player)
    local npc = LLMNPC_Packs and LLMNPC_Packs.her
    if not npc or npc:isDead() or not player then return false end
    if npc:isAsleep() or npc:getZ() ~= player:getZ() then return false end
    local d = math.sqrt((npc:getX() - player:getX()) ^ 2 + (npc:getY() - player:getY()) ^ 2)
    if d > W.SIGHT then return false end
    local ok, can = pcall(function() return npc:CanSee(player) end)
    return not ok or can == true or d < 3
end

------------------------------------------------------------------------------------------------------------------
-- Notes for her brain

W.n = W.n or 0
W.notes = W.notes or {}

local function note(kind, text)
    W.n = W.n + 1
    W.notes[#W.notes + 1] = { W.n, kind, text }
    while #W.notes > W.KEEP do table.remove(W.notes, 1) end
    log(kind .. ": " .. text)
end

function W.stateHex()
    local parts = {}
    for _, e in ipairs(W.notes) do parts[#parts + 1] = e[1] .. ":" .. e[2] .. ":" .. hex(e[3]) end
    return table.concat(parts, ";")
end

-- What he does a lot lately: count each kind over the last HABIT_DAYS days.
local function counts()
    local w = store()
    local now, out = today(), {}
    for day, kinds in pairs(w.days) do
        local d = tonumber(day)
        if d and now - d < W.HABIT_DAYS then
            for kind, n in pairs(kinds) do out[kind] = (out[kind] or 0) + n end
        elseif d and now - d > W.HABIT_DAYS + 2 then
            w.days[day] = nil
        end
    end
    return out
end

function W.habitsText()
    local list = {}
    for kind, n in pairs(counts()) do
        local habit = W.HABITS[kind]
        if habit and n >= habit[1] then list[#list + 1] = habit[2] .. " (" .. n .. " in " .. W.HABIT_DAYS .. " days)" end
    end
    table.sort(list)
    return table.concat(list, "; ")
end

function W.habitsHex()
    local ok, text = pcall(W.habitsText)
    return ok and hex(text) or ""
end

-- Count one more of a kind; a habit newly there may get a word.
local function tally(kind, n)
    local w = store()
    local day = tostring(today())
    w.days[day] = w.days[day] or {}
    w.days[day][kind] = (w.days[day][kind] or 0) + (n or 1)
    local habit = W.HABITS[kind]
    if not habit then return end
    local total = counts()[kind] or 0
    local said = w.habitSaid[kind]
    if total >= habit[1] and (not said or hours() - said >= W.HABIT_AGAIN_HOURS) then
        w.habitSaid[kind] = hours()
        note("h", "he " .. habit[2] .. " (" .. total .. " times in the last " .. W.HABIT_DAYS .. " days)")
    end
end

-- The first time of a thing in this save (a recipe, a building, a book title).
local function first(group, key)
    local w = store()
    w.firsts[group] = w.firsts[group] or {}
    if w.firsts[group][key] then return false end
    w.firsts[group][key] = true
    return true
end

------------------------------------------------------------------------------------------------------------------
-- Runs of the same thing become one note

W.runs = W.runs or {}       -- key -> { kind, text, n, at, worth }

local function run(key, kind, text, worth)
    local r = W.runs[key]
    if r then
        r.n, r.at = r.n + 1, getTimestampMs()
        r.worth = r.worth or worth
    else
        W.runs[key] = { kind = kind, text = text, n = 1, at = getTimestampMs(), worth = worth }
    end
    tally(kind, 1)
end

local function flushRuns(all)
    local now = getTimestampMs()
    for key, r in pairs(W.runs) do
        if all or now - r.at >= W.GROUP_SECONDS * 1000 then
            W.runs[key] = nil
            note(r.worth and "r" or "f", r.text .. (r.n > 1 and (" (" .. r.n .. " times)") or ""))
        end
    end
end

-- A search: the things he took from one place, one note.
W.haul = W.haul or nil      -- { place, items = {name...}, worth, at }

local BIG_FINDS = { "Axe", "Sledgehammer", "Saw", "Crowbar", "Katana", "Machete", "Generator", "PropaneTank",
    "Antibiotics", "Shotgun", "Pistol", "Rifle", "Revolver", "Bullets", "ShotgunShells", "Hammer", "Map" }

local function bigFind(item)
    if instanceof(item, "HandWeapon") and item:isRanged() then return true end
    local t = item:getFullType() or ""
    for _, word in ipairs(BIG_FINDS) do if t:find(word, 1, true) then return true end end
    local ok2, cat = pcall(function() return item:getDisplayCategory() end)
    return ok2 and cat == "SkillBook"
end

local function flushHaul()
    local h = W.haul
    if not h then return end
    W.haul = nil
    -- each name once, with how many: finds first, then the rest in the order taken
    local order, count = {}, {}
    for _, list in ipairs({ h.finds, h.items }) do
        for _, name in ipairs(list) do
            if not count[name] then order[#order + 1] = name count[name] = 0 end
        end
    end
    for _, name in ipairs(h.items) do count[name] = count[name] + 1 end
    local named, shown = {}, 0
    for i = 1, math.min(W.HAUL_NAMED, #order) do
        local name = order[i]
        named[#named + 1] = name .. (count[name] > 1 and (" (" .. count[name] .. ")") or "")
        shown = shown + count[name]
    end
    local rest = #h.items - shown
    local text = "searched " .. h.place .. " and took " .. table.concat(named, ", ")
        .. (rest > 0 and (" and " .. rest .. " other things") or "")
    note((#h.finds > 0 or #h.items >= W.BIG_HAUL) and "r" or "f", text)
end

local function placeOf(container)
    local ok, place = pcall(function()
        if container:getType() == "floor" then return "the ground" end
        local sq = container:getSourceGrid() or (container:getParent() and container:getParent():getSquare())
        local room = sq and sq:getRoom()
        local name = room and room:getName()
        if name and name ~= "" then return "the " .. name:gsub("(%l)(room)$", "%1 %2") end
        return "a " .. container:getType()
    end)
    return ok and place or "a container"
end

function W.took(player, src, item)
    if not W.sees(player) then return end
    local place = placeOf(src)
    if W.haul and W.haul.place ~= place then flushHaul() end
    W.haul = W.haul or { place = place, items = {}, finds = {}, at = 0 }
    local name = nameOf(item)
    W.haul.items[#W.haul.items + 1] = name
    if bigFind(item) then W.haul.finds[#W.haul.finds + 1] = name end
    W.haul.at = getTimestampMs()
    tally("loot", 1)
end

------------------------------------------------------------------------------------------------------------------
-- His finished actions

local TRIVIAL = { "open", "rip", "tear", "empty", "unpack", "take", "put", "remove", "split", "pour", "dismantle" }

local function trivial(name)
    local l = string.lower(name or "")
    for _, word in ipairs(TRIVIAL) do if l:find(word, 1, true) == 1 then return true end end
    return false
end

local function itemName(self) return self.item and nameOf(self.item) or "something" end

-- Type -> function(self) returning kind, text, key (a run), worth a word
W.ACTIONS = {
    ISHandcraftAction = function(self)
        local name = self.craftRecipe and self.craftRecipe:getTranslationName() or "something"
        return "craft", "made " .. name, "craft:" .. name, first("craft", name) and not trivial(name)
    end,
    ISBuildAction = function(self)
        local obj = self.item
        local name
        pcall(function() name = obj.craftRecipe and obj.craftRecipe:getTranslationName() end)
        if not name then pcall(function() name = obj.objectInfo:getRecipe():getCraftRecipe():getTranslationName() end) end
        name = name or (obj and obj.name) or "something"
        return "build", "built " .. name, "build:" .. name, first("build", name)
    end,
    ISMultiStageBuild = function(self)
        local name = "something"
        pcall(function() name = self.stage:getDisplayName() end)
        return "build", "built " .. name, "build:" .. name, first("build", name)
    end,
    ISReadABook = function(self)
        local name = itemName(self)
        return "read", "read " .. name, "read:" .. name, first("read", name)
    end,
    ISEatFoodAction = function(self)
        local name = itemName(self)
        local t = self.item and self.item:getFullType() or ""
        if t:find("Cigar", 1, true) or t:find("Smok", 1, true) then return "smoke", "smoked", "smoke", false end
        return "eat", "ate " .. name, "eat:" .. name, false
    end,
    ISTakePillAction = function(self) return "pills", "took " .. itemName(self), "pills", false end,
    ISFitnessAction = function(self)
        return "exercise", "worked out" .. (self.exercise and (" (" .. tostring(self.exercise) .. ")") or ""), "exercise", false
    end,
    ISWashYourself = function() return "wash", "washed up", "wash", false end,
    ISWashClothing = function() return "wash", "washed clothes", "washclothes", false end,
    ISCleanBlood = function() return "wash", "cleaned up blood", "cleanblood", false end,
    ISChopTreeAction = function() return "chop", "chopped down a tree", "chop", false end,
    ISForageAction = function() return "forage", "foraged", "forage", false end,
    ISPlowAction = function() return "farm", "dug a garden plot", "plow", false end,
    ISSeedActionNew = function() return "farm", "planted seeds", "seed", false end,
    ISWaterPlantAction = function() return "farm", "watered the plants", "water", false end,
    ISHarvestPlantAction = function() return "farm", "harvested crops", "harvest", false end,
    ISButcherAnimal = function() return "butcher", "butchered an animal", "butcher", false end,
    ISCutAnimalOnHook = function() return "butcher", "butchered an animal", "butcher", false end,
    ISBarricadeAction = function() return "barricade", "barricaded a window or door", "barricade", false end,
    ISFixAction = function(self) return "repair", "fixed " .. itemName(self), "fix", false end,
    ISRepairClothing = function(self) return "repair", "patched up clothes", "patch", false end,
    ISUpgradeWeapon = function() return "repair", "upgraded a weapon", "upgrade", false end,
    ISAddFuel = function() return "generator", "fuelled the generator", "fuel", false end,
    ISFixGenerator = function() return "generator", "fixed a generator", "fixgen", true end,
    ISWriteSomething = function() return "write", "wrote something down", "write", false end,
    ISBuryCorpse = function() return "corpses", "buried a body", "bury", false end,
    ISBurnCorpseAction = function() return "corpses", "burned the bodies", "burn", false end,
    ISPlaceTrap = function() return "trap", "set a trap", "trap", false end,
    ISPickupFishAction = function() return "fish", "caught a fish", "fish", true end,
    ISMoveablesAction = function(self)
        local mode = self.mode or ""
        if mode == "scrap" then return "furniture", "scrapped some furniture", "scrap", false end
        if mode == "pickup" or mode == "place" or mode == "rotate" then
            return "furniture", "moved furniture around", "furniture", false
        end
        return nil
    end,
}

function W.finished(self)
    local player = LLMNPC_Base.player()
    if not player or self.character ~= player then return end
    local describe = W.ACTIONS[self.Type or ""]
    if not describe then return end
    if not W.sees(player) then return end
    local kind, text, key, worth = describe(self)
    if not kind then return end
    run(key, kind, text, worth)
end

-- Other mods replace these after load (2026-12-11: his looting never reached the watch), so the hooks go on at game
-- start too and again whenever the function there is no longer ours.
-- Wrapped again on top of another mod's wrapper of ours, an action would count twice: only the outermost counts.
W.inPerform, W.inTransfer = false, false

local function onFinished(perform)
    local wrapped = function(self, ...)
        if W.inPerform then return perform(self, ...) end
        W.inPerform = true
        pcall(W.finished, self)
        local ok, a, b, c = pcall(perform, self, ...)
        W.inPerform = false
        if not ok then error(a) end
        return a, b, c
    end
    W.performWrap = wrapped
    return wrapped
end

local function onTransfer(transferItem)
    local wrapped = function(self, item, ...)
        if W.inTransfer then return transferItem(self, item, ...) end
        W.inTransfer = true
        local ok, result = pcall(transferItem, self, item, ...)
        W.inTransfer = false
        if not ok then error(result) end
        pcall(function()
            local player = LLMNPC_Base.player()
            local src, dest = self.srcContainer, self.destContainer
            if self.character ~= player or not src or not dest then return end
            local npc = LLMNPC_Packs and LLMNPC_Packs.her
            if src:isInCharacterInventory(player) or not dest:isInCharacterInventory(player) then return end
            if npc and src:isInCharacterInventory(npc) then return end
            W.took(player, src, item)
        end)
        return result
    end
    W.transferWrap = wrapped
    return wrapped
end

local function hook()
    if ISBaseTimedAction and ISBaseTimedAction.perform ~= W.performWrap then
        ISBaseTimedAction.perform = onFinished(ISBaseTimedAction.perform)
    end
    if ISInventoryTransferAction and ISInventoryTransferAction.transferItem ~= W.transferWrap then
        ISInventoryTransferAction.transferItem = onTransfer(ISInventoryTransferAction.transferItem)
    end
end
W.hook = hook

local last = 0
local function tick()
    local now = getTimestampMs()
    if now - last < 1000 then return end
    last = now
    hook()
    flushRuns(false)
    if W.haul and now - W.haul.at >= W.GROUP_SECONDS * 1000 then flushHaul() end
end

hook()
Events.OnGameStart.Add(hook)
Events.OnTick.Add(function() pcall(tick) end)
