-- Her things: the game's inventory windows on her, giving, taking, gifts, dressing her (split from the bridge, 2026-12-11).
require "LLMNPC_Bridge"

local L = LLMNPC_Link
local function her() return L.npc() end
-- Her things in the game's own inventory windows (2026-11-12: no inventory of our own). Within
-- reach her inventory is a container in the loot window, like a crate or a dropped bag, for vanilla or
-- modded inventory UIs alike, with her worn bags as their own containers (as the player's own window
-- shows his) and her weight against her own carry limit. Supplies are shared (2026-12-20): moving
-- things between his bags and hers is only about weight, and she neither refuses nor comments, except for
-- her clothes (only in love mode; her bags are not clothes), her journal and the few keepsakes her pack
-- marks, where a no stands for an in-game hour. A gift is its own menu option ("Give to Amy as a gift",
-- 2026-11-13): the first of a day counts for affinity, a lasting thing only the first time she gets one.
-- A bag she is given goes on her back when that place is free, as a player would wear it.
local REACH = 2
local lastSaidAt = { yes = 0, no = 0 }

local function herInReach()
    local player = LLMNPC_Base.player()
    if not her() or her():isDead() or not player then return false end
    if math.floor(her():getZ()) ~= math.floor(player:getZ()) then return false end
    return math.sqrt((player:getX() - her():getX()) ^ 2 + (player:getY() - her():getY()) ^ 2) <= REACH
end

-- Her inventory or one of the bags in it.
local function isHers(container)
    if not her() or her():isDead() or not container then return false end
    local inv = her():getInventory()
    -- Her inventory, or a bag in it however deep (a pouch in her backpack too).
    for _ = 1, 4 do
        if container == inv then return true end
        local holder = container:getContainingItem()
        if not holder then return false end
        container = holder:getContainer()
        if not container then return false end
    end
    return false
end

-- The bags she wears or holds (the player's window lists his the same way).
local function herBags()
    local bags = {}
    local items = her():getInventory():getItems()
    for i = 0, items:size() - 1 do
        local item = items:get(i)
        if item:getCategory() == "Container" and her():isEquipped(item) then bags[#bags + 1] = item end
    end
    return bags
end

-- Her leads across a save (2026-11-26): the game does not keep a lead on her through a load (rope in her hand, the
-- ewe beside her, no longer on it). The animals she leads are kept in her mod data; for the first minute after a
-- load the ones still near her go back on her rope.
local leadsBackUntil = nil
function LLMNPC_KeepLeads(npc)
    local list = npc:getAttachedAnimals()
    if not list then return end
    local md = npc:getModData()
    if not leadsBackUntil then leadsBackUntil = getTimestampMs() + 60000 end
    if getTimestampMs() < leadsBackUntil and type(md.llmnpcLed) == "table" and #md.llmnpcLed > 0 then
        local want, left = {}, 0
        for _, id in ipairs(md.llmnpcLed) do want[tostring(id)] = true; left = left + 1 end
        for i = 0, list:size() - 1 do
            local id = tostring(list:get(i):getAnimalID())
            if want[id] then want[id] = nil; left = left - 1 end
        end
        local sq = npc:getCurrentSquare()
        if left > 0 and sq then
            for dx = -12, 12 do
                for dy = -12, 12 do
                    local s = getCell():getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
                    local moving = s and s:getMovingObjects()
                    for j = 0, (moving and moving:size() or 0) - 1 do
                        local a = moving:get(j)
                        if instanceof(a, "IsoAnimal") and want[tostring(a:getAnimalID())] and not a:getData():getAttachedPlayer()
                                and not a:getData():getAttachedTree() then
                            list:add(a)
                            a:getData():setAttachedPlayer(npc)
                            want[tostring(a:getAnimalID())] = nil
                            print("[LLMNPC] lead back on after the load: " .. tostring(a:getAnimalType()))
                        end
                    end
                end
            end
        end
        return
    end
    local ids = {}
    for i = 0, list:size() - 1 do ids[#ids + 1] = list:get(i):getAnimalID() end
    md.llmnpcLed = ids
end

-- The most she lets herself carry (2026-11-21: she refuses anything more at the game's worst load):
-- the game's last heavy-load level starts at 1.75 times her carry limit (MoodleStat HEAVY_LOAD 1 / 1.25 /
-- 1.5 / 1.75; she walks slowest from 2 times it). Her own pickups stop at the carry limit itself (NpcJobs).
local LOAD_MOST = 1.75

-- What putting this in that container of hers would add to her load (a bag of hers carries it lighter).
local function addedWeight(item, dest)
    local weight = item:getUnequippedWeight()
    local bag = dest and dest:getContainingItem()
    if bag and instanceof(bag, "InventoryContainer") and bag:getWeightReduction() then
        weight = weight * (1 - bag:getWeightReduction() / 100)
    end
    return weight
end

local function tooHeavy(item, dest)
    if not her() or her():isDead() then return false end
    return her():getInventory():getCapacityWeight() + addedWeight(item, dest) > her():getMaxWeight() * LOAD_MOST
end

local TOO_HEAVY = { "I can't carry any more.", "What am I, a mule? No more.", "I'm loaded up already. No more." }

local function sayAside(line, ok)
    if not line or line == "" then return end
    line = LLMNPC_T(line)
    local kind = ok and "yes" or "no"
    local now = getTimestampMs()
    if now - lastSaidAt[kind] < 3000 then return end   -- one yes and one no for a handful moved at once
    lastSaidAt[kind] = now
    L.addHistory("her", line, false)
    her():addLineChatElement(line)
end

-- Supplies are shared (2026-12-20; the owner marks of 2026-11-15 are gone and never read): nothing she
-- carries is his or hers. Only her keepsakes (NpcHands.KEEPSAKE_KEY, set from her pack's keepsakes hook) are
-- hers to refuse.
local KEEPSAKE_KEY = "LLMNPC_keepsake"

local function isKeepsake(item)
    return item ~= nil and item:hasModData() and item:getModData()[KEEPSAKE_KEY] ~= nil
end

-- Her pack names her keepsakes among what she carries; the mark stays on the thing. What she set out with is
-- named once per save (first), a story item whenever she carries it: a bat she gets later is only a bat
-- (until 2026-12-21 the next bat or lighter she was handed became a keepsake in its turn).
local function markKeepsakes()
    local npc = her()
    if not npc or npc:isDead() or not LLMNPC_Packs then return end
    local record = L.saved()
    if not record then return end
    local list = LLMNPC_Packs.call("keepsakes", npc, not record.keepsakesMarked)
    if type(list) ~= "table" then return end
    for _, item in ipairs(list) do
        if item and not isKeepsake(item) then item:getModData()[KEEPSAKE_KEY] = true end
    end
    record.keepsakesMarked = true
end

-- What moved between his things and hers is told to her brain once per handful, a moment after the last one
-- (a sorted bag was a dozen notes): "in" his to hers, "out" hers to his.
local moved = { ["in"] = {}, out = {} }
local movedAt = 0
local function noteMoved(way, name)
    local list = moved[way]
    list[#list + 1] = name
    movedAt = getTimestampMs()
end
local function someOf(list)
    local out = {}
    for i = 1, math.min(#list, 4) do out[#out + 1] = list[i] end
    local text = table.concat(out, ", ")
    if #list > 4 then text = text .. " and " .. (#list - 4) .. " more things" end
    return text
end
local function flushMoved()
    if movedAt == 0 or getTimestampMs() - movedAt < 1500 then return end
    movedAt = 0
    if #moved["in"] > 0 then
        L.noteExchange("the player put " .. someOf(moved["in"]) .. " in your things to carry (shared supplies: yours to use when needed; nothing to say about it)")
    end
    if #moved.out > 0 then
        L.noteExchange("the player took " .. someOf(moved.out) .. " out of your things (shared supplies: nothing to say about it)")
    end
    moved["in"], moved.out = {}, {}
end

-- Moving things over is logistics and passes without a word, unless the thing matters to her right now: it meets a
-- need (a dressing while she bleeds, food while hungry, a drink while thirsty), her pack says she likes it, or it
-- loads her close to her limit. One short line, at most every 20 seconds.
local NEED_DRESSING = { "Good. I need that.", "That'll stop the bleeding. Thanks." }
local NEED_FOOD = { "Oh, thank God. I'm starving.", "Food. Good." }
local NEED_DRINK = { "Water. Yes.", "I was parched. Thanks." }
local LIKED = { "Oh, nice.", "Hey, I like these." }
local LOADED = { "Getting heavy over here.", "That's about all I can carry." }
local remarkedAt = 0
local function remarkOn(item)
    local now = getTimestampMs()
    if now - remarkedAt < 20000 then return end
    local npc = her()
    if npc:isAsleep() or npc:downPhase() == "down" then return end
    local lines
    local ok, moodles = pcall(function() return npc:getMoodles() end)
    local function level(kind) return ok and moodles and moodles:getMoodleLevel(kind) or 0 end
    if item:isCanBandage() and npc:getBodyDamage():getNumPartsBleeding() > 0 then lines = NEED_DRESSING
    elseif instanceof(item, "Food") and item:getHungerChange() < 0 and not item:isRotten() and level(MoodleType.HUNGRY) >= 1 then lines = NEED_FOOD
    elseif item:getFluidContainer() and not item:getFluidContainer():isEmpty() and level(MoodleType.THIRST) >= 1 then lines = NEED_DRINK
    elseif LLMNPC_Packs and LLMNPC_Packs.call("likes", npc, item) then lines = LIKED
    elseif npc:getInventory():getCapacityWeight() > npc:getMaxWeight() * 0.95 then lines = LOADED end
    if not lines then return end
    remarkedAt = now
    local line = LLMNPC_T(lines[ZombRand(#lines) + 1])
    L.addHistory("her", line, false)
    npc:addLineChatElement(line)
end

-- Whether she lets the player take this item, and what she says.
local function giveVerdict(item)
    local level = LLMNPC_Affinity and LLMNPC_Affinity.level() or 2
    local love = LLMNPC_Affinity and LLMNPC_Affinity.bond() == "love"
    local record = L.saved()
    record.refused = record.refused or {}
    local key = tostring(item:getID())
    local now = getGameTime():getWorldAgeHours()
    local worn = her():getWornItems() and her():getWornItems():contains(item)
    local bag = item:getCategory() == "Container"
    -- Her clothes (2026-12-14: too strict, and she said no even knocked out): only her underwear is hers to
    -- keep, unless the two of them are in love; down or asleep she says nothing about the rest; awake, a remark.
    local out = her():downPhase() == "down" or her():isAsleep()
    if worn and not bag then
        local place = string.lower(tostring(item:getBodyLocation() or ""))
        if (place:find("underwear", 1, true) or place:find("bra", 1, true)) and not love then
            if out then return false, nil end
            return false, ({ "Hands off. That stays on.", "Absolutely not.", "Nope. Not that." })[ZombRand(3) + 1]
        end
        if out then return true, nil end
        return true, ({ "Hey, where's that going?", "Fine, but I want it back.", "Careful with that.", "Okay..." })[ZombRand(4) + 1]
    end
    -- Down or asleep she cannot say no to anything else either.
    if out then return true, nil end
    -- Her journal: private until she is very close to him (LLMNPC_Affinity.JOURNAL_FROM), whatever the chance.
    if item:hasModData() and item:getModData().llmnpcJournal and LLMNPC_Affinity and not LLMNPC_Affinity.allows("journal") then
        return false, ({ "That's my journal. Hands off.", "Hey! Not my journal.", "Some things are just mine.",
            "Maybe someday. Not yet." })[ZombRand(4) + 1]
    end
    -- Anything else that is not a keepsake of hers goes without a word (2026-12-20: "Take it." read as if she
    -- might have kept it); only what he takes out of her hands gets a remark.
    if not isKeepsake(item) then
        if item == her():getPrimaryHandItem() or item == her():getSecondaryHandItem() then
            return true, ({ "Hey, I was using that.", "Okay, but I'll want that back.", "Sure, leave me empty-handed." })[ZombRand(3) + 1]
        end
        return true, nil
    end
    if record.refused[key] and now - record.refused[key] < 1 then return false, "I said no. Drop it." end
    local chance = level <= 1 and 0.25 or (level <= 3 and 0.55 or (level <= 5 and 0.8 or 1))
    if ZombRandFloat(0, 1) < chance then
        record.refused[key] = nil
        return true, ({ "Here.", "Take it.", "Here. Don't lose it.", "All yours." })[ZombRand(4) + 1]
    end
    record.refused[key] = now
    return false, ({ "Nah, I'm keeping that.", "No, I need it.", "Not this one.", "Get your own." })[ZombRand(4) + 1]
end

local function onRefreshContainers(page, state)
    if state ~= "beforeFloor" or page.onCharacter or not herInReach() then return end
    local mood = LLMNPC_Chat and LLMNPC_Chat.mood and LLMNPC_Chat.mood() or "neutral"
    local texture = getTexture("media/ui/LLMNPC/" .. (LLMNPC_Packs and LLMNPC_Packs.art() or "none") .. "/" .. mood .. "_base.png")
    local button = page:addContainerButton(her():getInventory(), texture, L.name(), LLMNPC_T("%1's things", L.name()))
    -- Her weight against her own carry limit, as the player's window shows his.
    if button then button.capacity = her():getMaxWeight() end
    for _, bag in ipairs(herBags()) do
        local b = page:addContainerButton(bag:getInventory(), bag:getTex(), bag:getName(), L.name() .. "'s " .. bag:getName())
        if b and bag:getVisual() and bag:getClothingItem() then
            local tint = bag:getVisual():getTint(bag:getClothingItem())
            b:setTextureRGBA(tint:getRedFloat(), tint:getGreenFloat(), tint:getBlueFloat(), 1.0)
        end
    end
end

-- A bag she was given goes on when its place is free (back, or wherever it is worn).
local function wearIfFree(item)
    if not instanceof(item, "InventoryContainer") then return end
    local place = item:canBeEquipped()
    if not place or place == "" or her():getWornItem(place) then return end
    her():setWornItem(place, item)
    triggerEvent("OnClothingUpdated", her())
end

local GIFT_THANKS = { "Huh. For me? ...Thanks.", "Didn't peg you for the giving type. Thanks.", "Okay. Thanks. Really.", "You didn't have to. Keeping it, though." }
local GIFT_AGAIN = { "Another one? Sure. Thanks.", "I've got one of these from you already. I'll take it, though.", "You gave me one before. Thanks anyway." }

-- The explicit gift: the item goes to her, she thanks the player, and the first gift of a day counts.
local function giveAsGift(player, item)
    if not herInReach() then return end
    local action = ISInventoryTransferAction:new(player, item, item:getContainer(), her():getInventory())
    action.llmnpcGift = true
    ISTimedActionQueue.add(action)
end

local function onItemMenu(playerNum, context, items)
    local player = getSpecificPlayer(playerNum)
    if player ~= LLMNPC_Base.player() or not herInReach() then return end
    local list = ISInventoryPane.getActualItems(items)
    if #list == 0 then return end
    -- One item, or one from a stack of the same kind (a stack's right-click gives the whole stack).
    local item
    for _, it in ipairs(list) do
        if it:getFullType() ~= list[1]:getFullType() then return end
        if not item and it:isInPlayerInventory() and not isHers(it:getContainer()) and not player:isEquipped(it)
                and not it:isFavorite() then item = it end
    end
    if not item then return end
    -- Before she has joined him: only what she asked for, while she waits for it (2026-11-28).
    if not LLMNPC_Story.recruited() then
        if not LLMNPC_Story.wanted(item) then return end
        context:addOption(LLMNPC_T("Give %1 the %2", L.name(), item:getDisplayName()), player, giveAsGift, item)
        return
    end
    -- With him, the gift sits in her submenu with the rest (itemMenu below, filled by the bridge).
end

-- The game moves a whole drag of items in one action, item by item (isValid, then transferItem, for
-- each); her verdict is asked once per item and kept on the action, and a no stops the rest.
-- Her worn clothes and what she holds marked as equipped in the loot window, as the player's own are
-- (2026-11-14: no orange marks on her things). The game's pane asks the player looking whether
-- he has the item equipped; while it draws her inventory or one of her bags, the question goes to her.
-- Only during that drawing: everywhere else isEquipped is untouched.
local drawingHers = false
local function hookEquippedMarks()
    if not ISInventoryPane or ISInventoryPane.llmnpcMarks then return end
    local ok = pcall(function()
        local base = __classmetatables[IsoPlayer.class].__index
        local isEquipped = base.isEquipped
        base.isEquipped = function(self, item)
            if drawingHers and her() and self ~= her() then return her():isEquipped(item) end
            return isEquipped(self, item)
        end
    end)
    if not ok then return end
    ISInventoryPane.llmnpcMarks = true
    local renderdetails = ISInventoryPane.renderdetails
    function ISInventoryPane:renderdetails(doDragged)
        drawingHers = her() ~= nil and not her():isDead() and self.inventory ~= nil and isHers(self.inventory)
        local done, err = pcall(renderdetails, self, doDragged)
        drawingHers = false
        if not done then error(err) end
    end
end

-- CleanUI copies its pane's drawing onto each pane (2026-12-14: still no marks on what she wears or holds
-- under CleanUI), so the class hook above never runs there: each pane is wrapped as its window shows it.
local function markHerEquipped(pane)
    if type(pane) ~= "table" or rawget(pane, "llmnpcMarks") or type(rawget(pane, "renderdetails")) ~= "function" then return end
    rawset(pane, "llmnpcMarks", true)
    local renderdetails = rawget(pane, "renderdetails")
    pane.renderdetails = function(self, doDragged)
        drawingHers = her() ~= nil and not her():isDead() and self.inventory ~= nil and isHers(self.inventory)
        local done, err = pcall(renderdetails, self, doDragged)
        drawingHers = false
        if not done then error(err) end
    end
end

-- Her weight against her carry limit, as the player's own window shows his (the window resets its
-- number to the container's fixed size every frame, so it is set again after each update). Window mods
-- may keep more than one window class and swap them (CleanUI does, 2026-12-13), so every class known is
-- hooked, and checked again now and then for ones made later.
local PAGE_CLASSES = { "ISInventoryPage", "CleanUI_Clean_ISInventoryPage", "CleanUI_Vanilla_ISInventoryPage" }
local function hookPage(class)
    if type(class) ~= "table" or rawget(class, "llmnpcHooked") or type(class.update) ~= "function" then return end
    rawset(class, "llmnpcHooked", true)
    local update = class.update
    class.update = function(self)
        update(self)
        if her() and not her():isDead() and self.inventory == her():getInventory() then
            self.capacity = her():getMaxWeight()
        end
        if self.inventoryPane and not self.onCharacter then pcall(markHerEquipped, self.inventoryPane) end
    end
end
local function hookPages()
    for _, name in ipairs(PAGE_CLASSES) do hookPage(_G[name]) end
end

local function hookTransfers()
    pcall(hookEquippedMarks)

    hookPages()
    if not ISInventoryTransferAction or ISInventoryTransferAction.llmnpcHooked then return end
    ISInventoryTransferAction.llmnpcHooked = true
    local isValid = ISInventoryTransferAction.isValid
    -- Him, not her: while her own actions run, getPlayer() is her (the game's "current player" is whoever is
    -- updating), and her hauling put-aways counted as him asking for her things (2026-11-25).
    local function byHim(action) return her() ~= nil and action.character ~= her() and action.character == LLMNPC_Base.player() end
    function ISInventoryTransferAction:isValid()
        -- From her things to somewhere not hers: taken from her. Between her pockets and her bags it is only
        -- sorting, and she says nothing (2026-12-14: "Take it." each time he packed her backpack).
        if self.item and isHers(self.srcContainer) and not isHers(self.destContainer) and byHim(self) then
            self.llmnpcVerdict = self.llmnpcVerdict or {}
            local key = self.item:getID()
            if self.llmnpcVerdict[key] == nil then
                local ok, line = giveVerdict(self.item)
                self.llmnpcVerdict[key] = ok
                pcall(sayAside, line, ok)
                if not ok and line then
                    L.noteExchange("the player asked for your " .. self.item:getDisplayName() .. " and you said no (\"" .. line .. "\")")
                elseif not ok then
                    L.noteExchange("the player tried to take your " .. self.item:getDisplayName() .. " off you while you were out; it stayed on")
                end
            end
            if not self.llmnpcVerdict[key] then return false end
        end
        -- Into her things from anywhere but her own: not past the most she carries.
        if self.item and isHers(self.destContainer) and not isHers(self.srcContainer) and byHim(self) and tooHeavy(self.item, self.destContainer) then
            if not self.llmnpcHeavySaid then
                self.llmnpcHeavySaid = true
                pcall(sayAside, TOO_HEAVY[ZombRand(#TOO_HEAVY) + 1], false)
                L.noteExchange("the player tried to give you " .. self.item:getDisplayName() .. ", but you carry too much already and said so")
            end
            return false
        end
        return isValid(self)
    end
    local transferItem = ISInventoryTransferAction.transferItem
    function ISInventoryTransferAction:transferItem(item)
        local hers = her() and not her():isDead() and her():getInventory() or nil
        if hers and item and self.srcContainer == hers then
            if item == her():getPrimaryHandItem() then her():setPrimaryHandItem(nil) end
            if item == her():getSecondaryHandItem() then her():setSecondaryHandItem(nil) end
            if her():getWornItems() and her():getWornItems():contains(item) then
                her():removeWornItem(item)
                triggerEvent("OnClothingUpdated", her())
            end
        end
        local toHer = hers and item and isHers(self.destContainer) and not isHers(self.srcContainer) and byHim(self)
        local fromHer = hers and item and isHers(self.srcContainer) and byHim(self)
        local name = item and item:getDisplayName() or "something"
        local result = transferItem(self, item)
        if fromHer and not isHers(item:getContainer()) then noteMoved("out", name) end
        if toHer and isHers(item:getContainer()) then
            local wasWorn = her():getWornItems() and her():getWornItems():contains(item)
            if item:getContainer() == hers then pcall(wearIfFree, item) end
            local nowWorn = her():getWornItems() and her():getWornItems():contains(item)
            -- Her own journal (she has written in it) comes back hers, whoever carried it (2026-11-26).
            local herJournal = item:hasModData() and item:getModData().llmnpcJournal
            if herJournal or self.llmnpcGift or (nowWorn and not wasWorn) then
                L.noteExchange((herJournal and "the player gave you back your journal, " .. name
                    or self.llmnpcGift and "the player gave you " .. name .. " as a gift"
                    or "the player put " .. name .. " in your things")
                    .. ((nowWorn and not wasWorn) and "; you put it on" or ""))
            else
                noteMoved("in", name)
                pcall(remarkOn, item)
            end
            local paid = false
            if L.saved().wants then
                local ok, took = pcall(LLMNPC_Story.gotItem, item)
                paid = ok and took
            end
            -- her pack may make a gift its own event (Amy: her father's pendant, a cigarette)
            if self.llmnpcGift and not paid and not (LLMNPC_Packs and LLMNPC_Packs.call("onGift", her(), LLMNPC_Base.player(), item)) then
                local ok, earned = pcall(function() return LLMNPC_Affinity and LLMNPC_Affinity.gift and LLMNPC_Affinity.gift(item) end)
                local lines = (ok and earned == "again") and GIFT_AGAIN or GIFT_THANKS
                pcall(sayAside, lines[ZombRand(#lines) + 1], true)
            end
            ISInventoryPage.dirtyUI()
        elseif hers and item and self.srcContainer == hers then
            ISInventoryPage.dirtyUI()
        end
        return result
    end
end

-- Proximity Inventory (workshop 2847184718) pools every container near the player into one list (2026-12-16:
-- her things showed up in it as if they were loot). Its own check of whether a container joins the pool is asked
-- first whether the container is hers; only when that mod is on.
local function hookProximity()
    local on = false
    local mods = getActivatedMods()
    for i = 0, mods:size() - 1 do
        if string.sub(tostring(mods:get(i)), -18) == "ProximityInventory" then on = true end
    end
    if not on then return end
    local ok, PI = pcall(require, "ProximityInventory/ProximityInventory")
    if not ok or type(PI) ~= "table" or type(PI.CanBeAdded) ~= "function" then
        L.log("Proximity Inventory is on, but its container check was not found: her things may show in it")
        return
    end
    if PI.llmnpcWrapped then return end
    local canBeAdded = PI.CanBeAdded
    PI.CanBeAdded = function(container, playerObj)
        if isHers(container) then return false end
        return canBeAdded(container, playerObj)
    end
    PI.llmnpcWrapped = true
    L.log("Proximity Inventory: her things stay out of it")
end
Events.OnGameStart.Add(function() pcall(hookProximity) end)

Events.OnRefreshInventoryWindowContainers.Add(onRefreshContainers)
-- Her memory is saved with the world each time the game saves (BrainLink.saveWithWorld).
Events.OnSave.Add(function() pcall(function() BrainLink.saveWithWorld() end) end)
Events.OnFillInventoryObjectContextMenu.Add(onItemMenu)
Events.OnGameStart.Add(hookTransfers)

-- The loot window learns she came within reach or left it.
local wasInReach = false
local function watchReach()
    hookPages()
    local now = herInReach()
    if now ~= wasInReach then
        wasInReach = now
        if ISInventoryPage and ISInventoryPage.dirtyUI then ISInventoryPage.dirtyUI() end
    end
end

-- What her window needs from the bridge.
-- Her equipment window (LLMNPC_Equip, 2026-11-20): the player puts a thing of his on her, or takes a
-- layer off her. Only once she lets him dress her (affinity "wear") and within reach. What comes off stays in
-- her things.
local function mayDress()
    if not her() or her():isDead() then return false, LLMNPC_T("%1 is not here.", L.name()) end
    if not herInReach() then return false, LLMNPC_T("Come closer to her first.") end
    if LLMNPC_Affinity and not LLMNPC_Affinity.allows("wear") then
        return false, LLMNPC_T("%1 doesn't let you dress her yet.", L.name())
    end
    return true, nil
end

-- Where a thing goes on her: "hands" for a weapon, else the body location the game wears it at.
local function wearPlace(item)
    if instanceof(item, "HandWeapon") then return "hands" end
    if item:IsClothing() and item:getBodyLocation() then return item:getBodyLocation() end
    local place = item:canBeEquipped()
    if place and place ~= "" then return place end
    return nil
end

local function dressHer(item)
    local ok, why = mayDress()
    if not ok then return false, why end
    local player = LLMNPC_Base.player()
    -- A thing she already carries (picked in her equipment window, 2026-12-22) goes on from her own things.
    local hers = false
    if item then pcall(function() hers = item:getContainer() ~= nil and item:getContainer():isInCharacterInventory(her()) end) end
    if not item or not player or not (hers or item:isInPlayerInventory()) then return false, LLMNPC_T("Take it into your inventory first.") end
    local place = wearPlace(item)
    if not place then return false, LLMNPC_T("%1 is not something to wear or hold.", item:getDisplayName()) end
    local inv = her():getInventory()
    if hers then
        if item:getContainer() ~= inv then
            item:getContainer():DoRemoveItem(item)
            inv:AddItem(item)
        end
        if place == "hands" then
            her():setPrimaryHandItem(item)
            her():setSecondaryHandItem(item:isTwoHandWeapon() and item or nil)
        else
            her():setWornItem(place, item)
        end
        pcall(triggerEvent, "OnClothingUpdated", her())
        pcall(function() her():resetModelNextFrame() end)
        pcall(ISInventoryPage.dirtyUI)
        L.noteExchange("the player " .. (place == "hands" and "put your " .. item:getDisplayName() .. " in your hands"
            or "put your " .. item:getDisplayName() .. " on you"))
        return true, nil
    end
    if not inv:hasRoomFor(her(), item) then return false, LLMNPC_T("%1 has no room for %2.", L.name(), item:getDisplayName()) end
    if tooHeavy(item, inv) then return false, LLMNPC_T("%1 carries too much already to take %2.", L.name(), item:getDisplayName()) end
    if player:isEquipped(item) then
        if player:getPrimaryHandItem() == item then player:setPrimaryHandItem(nil) end
        if player:getSecondaryHandItem() == item then player:setSecondaryHandItem(nil) end
        if player:getWornItems():contains(item) then
            player:removeWornItem(item)
            pcall(triggerEvent, "OnClothingUpdated", player)
        end
    end
    local from = item:getContainer()
    if from then from:DoRemoveItem(item) end
    inv:AddItem(item)
    if place == "hands" then
        her():setPrimaryHandItem(item)
        if item:isTwoHandWeapon() then her():setSecondaryHandItem(item) end
    else
        her():setWornItem(place, item)
    end
    pcall(triggerEvent, "OnClothingUpdated", her())
    pcall(function() her():resetModelNextFrame() end)
    pcall(ISInventoryPage.dirtyUI)
    L.noteExchange("the player put " .. item:getDisplayName() .. (place == "hands" and " in your hands" or " on you"))
    return true, nil
end

local function undressHer(item)
    local ok, why = mayDress()
    if not ok then return false, why end
    if not item then return false, nil end
    local held = her():getPrimaryHandItem() == item or her():getSecondaryHandItem() == item
    if held then
        if her():getPrimaryHandItem() == item then her():setPrimaryHandItem(nil) end
        if her():getSecondaryHandItem() == item then her():setSecondaryHandItem(nil) end
    elseif her():getWornItems() and her():getWornItems():contains(item) then
        her():removeWornItem(item)
    else
        return false, nil
    end
    pcall(triggerEvent, "OnClothingUpdated", her())
    pcall(function() her():resetModelNextFrame() end)
    pcall(ISInventoryPage.dirtyUI)
    L.noteExchange("the player " .. (held and "took " .. item:getDisplayName() .. " out of your hands" or "took off your "
        .. item:getDisplayName()) .. "; it is in your things")
    return true, nil
end

-- Her backpack used (2026-12-14): a worn bag makes what is in it lighter, so when she has nothing else to do she
-- packs her loose things into her worn bags, heaviest first, while they have room. At hand stay what she reaches
-- for in a hurry or what her body looks for only in her pockets: weapons, two-way radios and her smokes, first aid,
-- her journal, and anything in her hands or on her. One item a time, every few seconds, never during a job.
local PACK_EVERY_MS = 4000
local packedAt = 0

local function keptAtHand(item, smokes)
    if her():isEquipped(item) or (her():getWornItems() and her():getWornItems():contains(item)) then return true end
    if instanceof(item, "HandWeapon") or instanceof(item, "InventoryContainer") then return true end
    if instanceof(item, "Radio") or item:getCategory() == "FirstAid" or item:isCanBandage() then return true end
    if item:hasModData() and item:getModData().llmnpcJournal then return true end
    if smokes and smokes[item:getFullType()] then return true end
    local t = item:getType() or ""
    return t:find("Lighter", 1, true) ~= nil or t:find("Matches", 1, true) ~= nil
end

local function packBag()
    local npc = her()
    if not npc or npc:isDead() or npc:isAsleep() or npc:downPhase() == "down" or npc:getVehicle() then return end
    local now = getTimestampMs()
    if now - packedAt < PACK_EVERY_MS then return end
    packedAt = now
    if LLMNPC_Work and LLMNPC_Work.busy and LLMNPC_Work.busy() then return end
    if npc:getCharacterActions() and npc:getCharacterActions():size() > 0 then return end
    local bags = {}
    for _, bag in ipairs(herBags()) do
        local reduce = bag.getWeightReduction and bag:getWeightReduction() or 0
        if reduce > 0 then bags[#bags + 1] = bag end
    end
    if #bags == 0 then return end
    table.sort(bags, function(a, b) return a:getWeightReduction() > b:getWeightReduction() end)
    local best, bestWeight
    local smokes = LLMNPC_Packs and LLMNPC_Packs.current and LLMNPC_Packs.current().SMOKES
    local items = npc:getInventory():getItems()
    for i = 0, items:size() - 1 do
        local item = items:get(i)
        if not keptAtHand(item, smokes) and (not bestWeight or item:getUnequippedWeight() > bestWeight) then
            best, bestWeight = item, item:getUnequippedWeight()
        end
    end
    if not best or bestWeight < 0.05 then return end
    for _, bag in ipairs(bags) do
        local box = bag:getInventory()
        if box:hasRoomFor(npc, best) then
            npc:getInventory():DoRemoveItem(best)
            box:AddItem(best)
            pcall(ISInventoryPage.dirtyUI)
            return
        end
    end
end

-- Her submenu on an item's right-click (2026-12-16: "Amy" in inventories, as on a right-click in the world).
-- These act at once, with no word from her brain first; the transfer hook tells her what changed hands.
local function giveToHer(list)
    local player = LLMNPC_Base.player()
    if not player or not herInReach() then return end
    for _, it in ipairs(list) do
        if not isHers(it:getContainer()) then
            ISTimedActionQueue.add(ISInventoryTransferAction:new(player, it, it:getContainer(), her():getInventory()))
        end
    end
end

local function giveToMe(list)
    local player = LLMNPC_Base.player()
    if not player or not herInReach() then return end
    for _, it in ipairs(list) do
        if isHers(it:getContainer()) then
            ISTimedActionQueue.add(ISInventoryTransferAction:new(player, it, it:getContainer(), player:getInventory()))
        end
    end
end

-- Hers put down at her feet. What she wears or holds comes off first.
local function dropHers(list)
    if not her() or her():isDead() or not herInReach() then return end
    local square = her():getCurrentSquare()
    if not square then return end
    local names = {}
    for _, it in ipairs(list) do
        if isHers(it:getContainer()) then
            if her():getPrimaryHandItem() == it then her():setPrimaryHandItem(nil) end
            if her():getSecondaryHandItem() == it then her():setSecondaryHandItem(nil) end
            if her():getWornItems() and her():getWornItems():contains(it) then her():removeWornItem(it) end
            it:getContainer():DoRemoveItem(it)
            square:AddWorldInventoryItem(it, 0.2 + ZombRand(60) / 100, 0.2 + ZombRand(60) / 100, 0)
            names[#names + 1] = it:getDisplayName()
        end
    end
    if #names == 0 then return end
    pcall(triggerEvent, "OnClothingUpdated", her())
    pcall(function() her():resetModelNextFrame() end)
    pcall(ISInventoryPage.dirtyUI)
    L.noteExchange("the player had you put down " .. table.concat(names, ", ") .. "; it lies at your feet")
end

-- One of her own things put on her or in her hands.
local function wearHers(item)
    local ok, why = mayDress()
    if not ok then return false, why end
    if not item or not isHers(item:getContainer()) then return false, nil end
    local place = wearPlace(item)
    if not place then return false, LLMNPC_T("%1 is not something to wear or hold.", item:getDisplayName()) end
    local inv = her():getInventory()
    if item:getContainer() ~= inv then
        item:getContainer():DoRemoveItem(item)
        inv:AddItem(item)
    end
    if place == "hands" then
        her():setPrimaryHandItem(item)
        if item:isTwoHandWeapon() then her():setSecondaryHandItem(item) end
    else
        her():setWornItem(place, item)
    end
    pcall(triggerEvent, "OnClothingUpdated", her())
    pcall(function() her():resetModelNextFrame() end)
    pcall(ISInventoryPage.dirtyUI)
    L.noteExchange("the player had you " .. (place == "hands" and "take your " .. item:getDisplayName() .. " in your hands"
        or "put on your " .. item:getDisplayName()))
    return true, nil
end

-- What the item's right-click offers about her, added to her submenu. list: the items clicked.
local function itemMenu(menu, list)
    local player = LLMNPC_Base.player()
    local item = list[1]
    if not player or not item or not her() or her():isDead() then return end
    local many = #list > 1
    local function tell(ok, why)
        if not ok and why and HaloTextHelper then HaloTextHelper.addBadText(player, why) end
    end
    if isHers(item:getContainer()) then
        if not herInReach() then return end
        menu:addOption(LLMNPC_T(many and "Give these to me" or "Give this to me"), list, giveToMe)
        menu:addOption(LLMNPC_T(many and "Drop these" or "Drop this"), list, dropHers)
        if not many then
            local held = her():getPrimaryHandItem() == item or her():getSecondaryHandItem() == item
            local worn = her():getWornItems() and her():getWornItems():contains(item)
            if held or worn then
                menu:addOption(LLMNPC_T(held and "Put it away" or "Take it off"), item, function(it) tell(undressHer(it)) end)
            elseif wearPlace(item) then
                menu:addOption(LLMNPC_T(wearPlace(item) == "hands" and "Hold this" or "Wear this"), item, function(it) tell(wearHers(it)) end)
            end
        end
        return
    end
    if not item:isInPlayerInventory() or not herInReach() then return end
    local name = L.name()
    menu:addOption(LLMNPC_T(many and "Give these to %1" or "Give this to %1", name), list, giveToHer)
    local same = true
    for _, it in ipairs(list) do if it:getFullType() ~= item:getFullType() then same = false end end
    if same and not player:isEquipped(item) and not item:isFavorite() then
        menu:addOption(LLMNPC_T(many and "Give one as a gift" or "Give as a gift"), player, giveAsGift, item)
    end
end

LLMNPC_Items = { herInReach = herInReach, isHers = isHers, mayDress = mayDress, dress = dressHer, wearPlace = wearPlace, undress = undressHer,
    watchReach = watchReach, packBag = packBag, itemMenu = itemMenu, flushMoved = flushMoved, markKeepsakes = markKeepsakes }
