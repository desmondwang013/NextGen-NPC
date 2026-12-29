-- Jobs done with the game's own timed actions (2026-11-20: "Everything else she should be able to learn and
-- do"): barricading windows and doors, chopping trees, scrapping furniture, filling water containers, reading.
--
-- Her brain's step names the job ("work <kind> <hex arg> <count>", from NativeBody). This file picks each target
-- (the next window, the nearest tree...), fetches what she lacks from the containers nearby (NpcJobs fetchFor, as
-- crafting and building do), walks her beside it (NpcJobs workAt) and runs the game's own action on her: its
-- animation, time, sounds, XP and result, exactly as the player's. Another order of her brain's, a fight or a meal
-- ends or pauses it on the Java side (NpcJobs WORK), and her brain hears how it went ("work=" in her state).

LLMNPC_Work = LLMNPC_Work or {}
local Work = LLMNPC_Work
-- Each job section below runs inside section(): Kahlua (as the game loads mod files) counts every local the main chunk
-- ever declares, do-blocks included, and stops at 200 (2026-12-08: the file failed to load and no job ran).
local function section(body) body() end

local FETCH_INDOOR, FETCH_OUTDOOR = 20, 30   -- as crafting's fetch: her building inside, any container outside
local TRIES_MOST = 3                         -- the same target failed this often: skip it
local ACT_MOST_HOURS = 6                     -- one action running longer than this (game hours): give up on it

local seq = 0
local report = ""        -- "<seq>|<event>|<kind>|<done>|<wanted>|<detail>"
local cur = nil          -- { kind, def, done, wanted, arg, unit, skip = {}, fetched, fetching, x, y, z, notes }

local function her()
    return LLMNPC_Link and LLMNPC_Link.npc and LLMNPC_Link.npc() or nil
end

local function clean(text)
    return (tostring(text or ""):gsub("[|\r\n=]", " "))
end

local function tell(event, detail)
    if not cur then return end
    seq = seq + 1
    report = seq .. "|" .. event .. "|" .. cur.kind .. "|" .. cur.done .. "|" .. cur.wanted .. "|" .. clean(detail)
end

function Work.state()
    return report
end

function Work.busy()
    return cur ~= nil
end

-- ---------------------------------------------------------------- helpers

local function itemsOf(npc, test)
    local out = {}
    local list = npc:getInventory():getAllEvalRecurse(function(item) return test(item) end)
    for i = 0, list:size() - 1 do out[#out + 1] = list:get(i) end
    return out
end

-- The game's fluid lists (water sources, containers that take a fluid) look only at the container asked, and she
-- stows what she is given in her bag: her bags are asked too (2026-12-19: with the water bottle and the bucket in
-- her schoolbag she watered and milked no animal, "I carry no water").
local function fluidList(npc, method, arg)
    local out = ArrayList.new()
    local inv = npc:getInventory()
    local first = inv[method](inv, arg)
    if first then out:addAll(first) end
    local bags = inv:getAllEvalRecurse(function(item) return instanceof(item, "InventoryContainer") end)
    for i = 0, bags:size() - 1 do
        local c = bags:get(i):getInventory()
        local more = c and c[method](c, arg)
        if more then out:addAll(more) end
    end
    return out
end

local function countOf(npc, test)
    return #itemsOf(npc, test)
end

-- Up to n items passing test in the containers nearby (not hers), nearest first (as LLMNPC_Build's findNear).
local function findNear(npc, test, n, taken)
    local out = {}
    if not npc:getCurrentSquare() or n <= 0 then return out end
    -- Where she may fetch from, nearest first (NpcJobs.fetchBoxes: her floor, the other floors of her building, all
    -- of HOME when she is at home, and the bags lying in those containers).
    local boxes = npc:fetchBoxes()
    for b = 0, boxes:size() - 1 do
        local items = boxes:get(b):getItems()
        for k = 0, items:size() - 1 do
            local item = items:get(k)
            if #out < n and not taken[item] and test(item) then
                out[#out + 1] = item
                taken[item] = true
            end
        end
        if #out >= n then break end
    end
    return out
end

-- The free squares around one (to work beside it), as "x,y,z;...".
local function standsAround(sq, diagonal)
    local out = {}
    for dx = -1, 1 do
        for dy = -1, 1 do
            if (dx ~= 0 or dy ~= 0) and (diagonal or dx == 0 or dy == 0) then
                local s = getCell():getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
                if s and s:isFree(false) and not s:getTree() and not sq:isBlockedTo(s) then
                    out[#out + 1] = s:getX() .. "," .. s:getY() .. "," .. s:getZ()
                end
            end
        end
    end
    return table.concat(out, ";")
end

local function hasWords(name, words)
    if not words or words == "" then return true end
    name = string.lower(name or "")
    -- what her lists add after a name is not part of it (NpcHands.bareName)
    words = string.lower(words):gsub("%(rotten%)", ""):gsub("%(stale%)", ""):gsub("%(his%)", "")
    for w in string.gmatch(words, "%a+") do
        if #w > 2 and not name:find(w, 1, true) then
            local stem = w:gsub("s$", "")
            if not name:find(stem, 1, true) then return false end
        end
    end
    return true
end

local function equip(npc, primary, secondary)
    if primary and npc:getPrimaryHandItem() ~= primary then npc:setPrimaryHandItem(primary) end
    if secondary ~= nil and npc:getSecondaryHandItem() ~= secondary then npc:setSecondaryHandItem(secondary) end
    if secondary == nil and primary and primary:isTwoHandWeapon() then npc:setSecondaryHandItem(primary) end
    npc:resetEquippedHandsModels()
end

-- An item from one of her bags into her main inventory (the game's actions want it at hand).
-- The game's item transfer, run by her: it reopens the transferring player's loot window on the container, and she
-- has none (getPlayerLoot of her number is nil): every frame an error, and the action never finished (a car trunk,
-- 2026-11-25). Hers skips that.
local function transfer(npc, item, from, to)
    local a = ISInventoryTransferAction:new(npc, item, from, to)
    local startAnim = a.startActionAnim
    a.startActionAnim = function(self)
        startAnim(self)
        self.selectedContainer = nil
    end
    return a
end

local function toHand(npc, item)
    local from = item:getContainer()
    if from and from ~= npc:getInventory() then
        from:Remove(item)
        npc:getInventory():AddItem(item)
    end
end

local function inBuildingOrNear(npc, sq)
    local mine = npc:getCurrentSquare()
    if not mine or not sq or sq:getZ() ~= mine:getZ() then return false end
    if mine:getBuilding() then return sq:getBuilding() == mine:getBuilding() end
    return true
end

-- ---------------------------------------------------------------- barricading
-- Planks nailed over windows and doors (ISBarricadeAction): a hammer, a plank and 2 nails each. Asked for one (a D
-- handle), that one; else the windows of the building she is in, on her floor, nearest first. From inside.

local function isHammer(item) return item:hasTag(ItemTag.HAMMER) and not item:isBroken() end
local function isPlank(item) return item:getFullType() == "Base.Plank" end
local function isNails(item) return item:getFullType() == "Base.Nails" end

local function portalNorth(o)
    if instanceof(o, "IsoWindow") then return o:isNorth() end
    if instanceof(o, "IsoDoor") then return o:getNorth() end
    if instanceof(o, "IsoThumpable") then return o:getNorth() end
    return false
end

-- Her side of it: the square inside the building (the other side faces out), or the one nearest her.
local function insideOf(npc, o)
    local a = o:getSquare()
    local b = portalNorth(o) and getCell():getGridSquare(a:getX(), a:getY() - 1, a:getZ())
        or getCell():getGridSquare(a:getX() - 1, a:getY(), a:getZ())
    if not b then return a end
    local ina, inb = a:getRoom() ~= nil, b:getRoom() ~= nil
    if ina ~= inb then return ina and a or b end
    local da = (a:getX() - npc:getX()) ^ 2 + (a:getY() - npc:getY()) ^ 2
    local db = (b:getX() - npc:getX()) ^ 2 + (b:getY() - npc:getY()) ^ 2
    return da <= db and a or b
end

local function planksOn(o, side)
    local bar = side == o:getSquare() and o:getBarricadeOnSameSquare() or o:getBarricadeOnOppositeSquare()
    if not bar then return 0, true end
    if bar:isMetal() or bar:isMetalBar() then return 4, false end
    return bar:getNumPlanks(), bar:canAddPlank()
end

local function portalFromKey(key)
    local x, y, z, what, n = tostring(key or ""):match("^d(%-?%d+)_(%-?%d+)_(%-?%d+)_(%a+)(%d+)$")
    if not x then return nil end
    local sq = getCell():getGridSquare(tonumber(x), tonumber(y), tonumber(z))
    if not sq then return nil end
    local seen, wanted = 0, tonumber(n)
    local objects = sq:getObjects()
    for i = 0, objects:size() - 1 do
        local o = objects:get(i)
        local isDoor = instanceof(o, "IsoDoor") or (instanceof(o, "IsoThumpable") and o:isDoor())
        local isWindow = instanceof(o, "IsoWindow") or (instanceof(o, "IsoThumpable") and o:isWindow())
        if (what == "window" and isWindow) or (what == "door" and isDoor) then
            seen = seen + 1
            if seen == wanted then return o end
        end
    end
    return nil
end

local Barricade = { noun = "openings", countsItself = true }   -- a plank each time; done counts openings

function Barricade.start(c, npc)
    c.planks = math.max(1, math.min(4, c.extra or 2))
    c.targets = {}
    if c.arg ~= "" then
        local o = portalFromKey(c.arg)
        if not o or not instanceof(o, "BarricadeAble") then return "that door or window is gone" end
        c.targets[1] = o
        c.wanted = 1
        return nil
    end
    local mine = npc:getCurrentSquare()
    if not mine or not mine:getBuilding() then return "you are not inside a building: say which window or door" end
    local found = {}
    for dx = -FETCH_INDOOR, FETCH_INDOOR do
        for dy = -FETCH_INDOOR, FETCH_INDOOR do
            local sq = getCell():getGridSquare(mine:getX() + dx, mine:getY() + dy, mine:getZ())
            local w = sq and sq:getWindow()
            if w then
                local side = insideOf(npc, w)
                if side:getBuilding() == mine:getBuilding() or w:getSquare():getBuilding() == mine:getBuilding() then
                    local n, more = planksOn(w, side)
                    if more and n < c.planks then found[#found + 1] = { o = w, gap = dx * dx + dy * dy } end
                end
            end
        end
    end
    table.sort(found, function(a, b) return a.gap < b.gap end)
    for _, f in ipairs(found) do c.targets[#c.targets + 1] = f.o end
    if #c.targets == 0 then return "every window of this building on your floor is already boarded up" end
    c.wanted = math.min(c.wanted, #c.targets)
    return nil
end

function Barricade.next(c, npc)
    while c.targets[1] do
        local o = c.targets[1]
        if o:getObjectIndex() == -1 or c.skip[o] then
            table.remove(c.targets, 1)
        else
            local side = insideOf(npc, o)
            local n, more = planksOn(o, side)
            if n >= c.planks or not more then
                table.remove(c.targets, 1)
                c.done = c.done + 1
                tell("working", "")
                if c.done >= c.wanted then return nil, "" end
            else
                return { o = o, side = side, before = n, stands = side:getX() .. "," .. side:getY() .. "," .. side:getZ(),
                    lacks = { { "a hammer", isHammer, 1 }, { "a plank", isPlank, 1 }, { "2 nails", isNails, 2 } } }
            end
        end
    end
    return nil, c.done > 0 and "" or "you could not get to any of them"
end

function Barricade.action(c, npc, u)
    local hammer = itemsOf(npc, isHammer)[1]
    local plank = itemsOf(npc, isPlank)[1]
    if not hammer or not plank or countOf(npc, isNails) < 2 then return nil, "lack" end
    toHand(npc, hammer)
    toHand(npc, plank)
    for _, nail in ipairs(itemsOf(npc, isNails)) do toHand(npc, nail) end
    equip(npc, hammer, plank)
    local a = ISBarricadeAction:new(npc, u.o, false, false)
    -- The game's own check asks for its hammer tag under a name it no longer has (ItemType.HAMMER, nil in 42.22):
    -- the same checks, with the tag it means.
    a.isValid = function(self)
        if self.item:getObjectIndex() == -1 then return false end
        local bar = self.item:getBarricadeForCharacter(self.character)
        if bar and not bar:canAddPlank() then return false end
        return self.character:hasEquippedTag(ItemTag.HAMMER) and self.character:hasEquipped("Plank")
            and self.character:getInventory():getItemCount("Base.Nails", true) >= 2
    end
    return a
end

function Barricade.check(c, npc, u)
    local n = planksOn(u.o, u.side)
    return n > u.before
end

-- ---------------------------------------------------------------- chopping trees
-- With an axe (ISChopTreeAction: swing after swing until it falls; its logs stay where it fell). The nearest trees
-- within tiles of where she stood when asked.

local function isAxe(item) return item:hasTag(ItemTag.CHOP_TREE) and not item:isBroken() end

local Chop = { noun = "trees", countIsTarget = true }

function Chop.start(c, npc)
    c.tiles = math.max(3, math.min(20, c.extra or 10))
    return nil
end

function Chop.next(c, npc)
    if not npc:isEnduranceSufficientForAction() then return nil, "you are too worn out to swing an axe any more" end
    local best, bestGap
    for dx = -c.tiles, c.tiles do
        for dy = -c.tiles, c.tiles do
            local gap = dx * dx + dy * dy
            if gap <= c.tiles * c.tiles and (not bestGap or gap < bestGap) then
                local sq = getCell():getGridSquare(c.x + dx, c.y + dy, c.z)
                local tree = sq and sq:getTree()
                if tree and not c.skip[tree] then
                    local stands = standsAround(sq, true)
                    if stands ~= "" then best, bestGap = { o = tree, stands = stands }, gap end
                end
            end
        end
    end
    if not best then return nil, c.done > 0 and "" or "there are no trees you can get to around here" end
    best.lacks = { { "an axe", isAxe, 1 } }
    return best
end

function Chop.action(c, npc, u)
    local axe = itemsOf(npc, isAxe)[1]
    if not axe then return nil, "lack" end
    toHand(npc, axe)
    equip(npc, axe, axe)
    return ISChopTreeAction:new(npc, u.o)
end

function Chop.check(c, npc, u)
    return u.o:getObjectIndex() == -1
end

-- ---------------------------------------------------------------- scrapping furniture
-- Taking furniture apart for its materials (ISMoveablesAction "scrap", with the tools the game asks for that piece).
-- The O handle she was given, and more of the same kind beside it when asked for more.

local function scrapProps(o)
    local ok, props = pcall(ISMoveableSpriteProps.fromObject, o)
    if not ok or not props or not props.isMoveable then return nil end
    if props.isMultiSprite then
        local okGrid, grid = pcall(props.getSpriteGridInfo, props, o:getSquare(), true)
        if not okGrid or not grid then return nil end
    end
    return props
end

local function scrapOn(sq, name)
    local objects = sq:getObjects()
    for i = objects:size() - 1, 0, -1 do
        local o = objects:get(i)
        local props = scrapProps(o)
        if props and (not name or props.name == name) then return o, props end
    end
    return nil
end

local Scrap = { noun = "pieces of furniture", countIsTarget = true }

function Scrap.start(c, npc)
    local key, z = c.arg:match("^(.-)@(%-?%d+)$")
    local x, y = tostring(key or ""):match("^o.-_(%-?%d+)_(%-?%d+)$")
    if not x then x, y = tostring(key or ""):match("^c(%-?%d+)_(%-?%d+)_") end   -- a container: c<x>_<y>_<z>_<type><n>
    if not x then return "that is not a piece of furniture you can see" end
    local sq = getCell():getGridSquare(tonumber(x), tonumber(y), tonumber(z))
    local o, props = nil, nil
    if sq then o, props = scrapOn(sq) end
    if not o then
        -- The handle is the corner of a group: the piece may stand on a square beside it.
        for dx = -1, 1 do
            for dy = -1, 1 do
                local s = not o and getCell():getGridSquare(tonumber(x) + dx, tonumber(y) + dy, tonumber(z))
                if s then o, props = scrapOn(s) end
            end
        end
    end
    if not o then return "there is nothing there that can be taken apart" end
    c.name = props.name
    print("[LLMNPC] work: scrap " .. tostring(props.name) .. " at " .. o:getSquare():getX() .. "," .. o:getSquare():getY())
    c.cx, c.cy, c.cz = o:getSquare():getX(), o:getSquare():getY(), o:getSquare():getZ()
    return nil
end

function Scrap.next(c, npc)
    local best, bestGap
    for dx = -6, 6 do
        for dy = -6, 6 do
            local gap = dx * dx + dy * dy
            if not bestGap or gap < bestGap then
                local sq = getCell():getGridSquare(c.cx + dx, c.cy + dy, c.cz)
                local o, props = nil, nil
                if sq then o, props = scrapOn(sq, c.name) end
                if o and not c.skip[o] then best, bestGap = { o = o, props = props, sq = sq }, gap end
            end
        end
    end
    if not best then
        print("[LLMNPC] work: scrap found no " .. tostring(c.name) .. " around " .. c.cx .. "," .. c.cy .. "," .. c.cz)
        return nil, c.done > 0 and "" or "there is nothing of that kind left to take apart"
    end
    local result = best.props:canScrapObject(npc)
    if not result or not result.craftValid then
        c.skip[best.o] = true
        return nil, "that cannot be taken apart"
    end
    best.stands = standsAround(best.sq, false)
    if best.stands == "" then best.stands = standsAround(best.sq, true) end
    -- The tools the game wants for its material: one of the first list and one of the second (a hammer and a saw
    -- for wood), fetched from the containers nearby when she lacks them.
    best.lacks = {}
    local def = ISMoveableDefinitions:getInstance().getScrapDefinition(best.props.material)
    for _, list in ipairs({ def and def.tools or {}, def and def.tools2 or {} }) do
        if #list > 0 then
            local set = {}
            for _, t in ipairs(list) do set[t] = true end
            local words = {}
            for i = 1, math.min(2, #list) do
                local script = getScriptManager():FindItem(list[i])
                words[#words + 1] = "a " .. string.lower(script and script:getDisplayName() or list[i])
            end
            best.lacks[#best.lacks + 1] = { table.concat(words, " or "), function(item)
                return (set[item:getFullType()] or set[item:getType()])
                    and (item:getType() ~= "BlowTorch" or item:getCurrentUsesFloat() >= 0.1)
            end, 1 }
        end
    end
    return best
end

-- The game takes apart only empty furniture: what is inside goes on the floor first, as a player would empty it.
local function emptyOut(props)
    local parts = {}
    if props.isMultiSprite then
        for _, m in ipairs(props:getSpriteGridInfo(props.object:getSquare(), true) or {}) do
            if m.object then parts[#parts + 1] = m.object end
        end
    else
        parts[1] = props.object
    end
    local moved = 0
    for _, o in ipairs(parts) do
        for i = 0, o:getContainerCount() - 1 do
            local box = o:getContainerByIndex(i)
            local items = box and box:getItems()
            for j = (items and items:size() or 0) - 1, 0, -1 do
                local item = items:get(j)
                box:DoRemoveItem(item)
                o:getSquare():AddWorldInventoryItem(item, ZombRandFloat(0.2, 0.8), ZombRandFloat(0.2, 0.8), 0)
                moved = moved + 1
            end
            if box then box:setDrawDirty(true) end
        end
    end
    return moved
end

function Scrap.action(c, npc, u)
    local props = u.props
    local first = props:canScrapObject(npc)
    if first and first.containerFull then
        local moved = emptyOut(props)
        c.spilled = (c.spilled or 0) + moved
        c.summary = "put the " .. c.spilled .. " thing" .. (c.spilled ~= 1 and "s" or "") .. " that were inside on the floor first"
        print("[LLMNPC] work: scrap emptied " .. moved .. " things onto the floor")
    end
    local result = props:canScrapObject(npc)
    if not result or not result.canScrap then return nil, "tools" end
    local tool = props:hasScrapTool(npc, false)
    if tool and tool ~= true then
        toHand(npc, tool)
        equip(npc, tool, nil)
    end
    local tool2 = props:hasScrapTool(npc, true)
    if tool2 and tool2 ~= true and not instanceof(tool2, "Clothing") then
        toHand(npc, tool2)
        npc:setSecondaryHandItem(tool2)
        npc:resetEquippedHandsModels()
    end
    local direction = props:getFaceDirectionFromSpriteName(props.sprite:getName())
    local object = props:findOnSquare(u.sq, props.spriteName)
    return ISMoveablesAction:new(npc, u.sq, "scrap", nil, object or u.o, direction, nil, nil)
end

function Scrap.check(c, npc, u)
    return u.o:getObjectIndex() == -1
end

-- ---------------------------------------------------------------- picking up placed things
-- A thing that stands placed and that the game lets a player pick up whole (a sleeping bag laid out, a chair, a lamp):
-- ISMoveablesAction "pickup", under the game's own conditions (room for its weight, empty, a tool or skill for some).
-- 2026-12-20: asked to take a laid-out sleeping bag, she had no step for it, and "Got it." was said all the same.
-- Done only when the thing is gone from its square and something new is in what she carries.

local Lift = { noun = "placed things", countIsTarget = true }

local function carriedCount(npc)
    return npc:getInventory():getAllEvalRecurse(function() return true end):size()
end

function Lift.start(c, npc)
    local key, z = c.arg:match("^(.-)@(%-?%d+)$")
    local x, y = tostring(key or ""):match("^o.-_(%-?%d+)_(%-?%d+)$")
    if not x then x, y = tostring(key or ""):match("^c(%-?%d+)_(%-?%d+)_") end
    if not x then return "that is not a placed thing you can see" end
    local o, props = nil, nil
    for _, d in ipairs({ { 0, 0 }, { -1, 0 }, { 1, 0 }, { 0, -1 }, { 0, 1 }, { -1, -1 }, { 1, -1 }, { -1, 1 }, { 1, 1 } }) do
        local s = not o and getCell():getGridSquare(tonumber(x) + d[1], tonumber(y) + d[2], tonumber(z))
        if s then o, props = scrapOn(s) end
    end
    if not o then return "that is fixed in place: the game has no way to pick it up" end
    c.name = props.name
    c.got = {}
    print("[LLMNPC] work: lift " .. tostring(props.name) .. " at " .. o:getSquare():getX() .. "," .. o:getSquare():getY())
    c.cx, c.cy, c.cz = o:getSquare():getX(), o:getSquare():getY(), o:getSquare():getZ()
    return nil
end

function Lift.next(c, npc)
    local best, bestGap
    for dx = -6, 6 do
        for dy = -6, 6 do
            local gap = dx * dx + dy * dy
            if not bestGap or gap < bestGap then
                local sq = getCell():getGridSquare(c.cx + dx, c.cy + dy, c.cz)
                local o, props = nil, nil
                if sq then o, props = scrapOn(sq, c.name) end
                if o and not c.skip[o] then best, bestGap = { o = o, props = props, sq = sq }, gap end
            end
        end
    end
    if not best then return nil, c.done > 0 and "" or (c.why or "there is nothing of that kind left to pick up") end
    local props = best.props
    local what = string.lower(tostring(c.name))
    if not props.canPickUpMoveable then
        c.skip[best.o] = true
        return nil, "the " .. what .. " cannot be picked up"
    end
    if not npc:getInventory():hasRoomFor(npc, props.weight) then
        c.skip[best.o] = true
        return nil, string.format("the %s weighs %.1f and you have no room for that with what you carry: drop or hand over something first", what, props.weight)
    end
    local okSkill, hasSkill = pcall(props.hasRequiredSkill, props, npc, "pickup")
    if okSkill and hasSkill == false then
        c.skip[best.o] = true
        return nil, "you lack the skill the game asks for to move the " .. what
    end
    best.stands = standsAround(best.sq, false)
    if best.stands == "" then best.stands = standsAround(best.sq, true) end
    best.lacks = {}
    if props.pickUpTool then
        local def = ISMoveableDefinitions:getInstance().getToolDefinition(props.pickUpTool)
        local set, words = {}, {}
        for i, t in ipairs(def and def.items or {}) do
            set[t] = true
            if i <= 2 then
                local script = getScriptManager():FindItem(t)
                words[#words + 1] = "a " .. string.lower(script and script:getDisplayName() or t)
            end
        end
        if #words > 0 then
            best.lacks[1] = { table.concat(words, " or "), function(item) return set[item:getFullType()] or set[item:getType()] end, 1 }
        end
    end
    return best
end

function Lift.action(c, npc, u)
    local props = u.props
    if not u.o:isObjectNoContainerOrEmpty() then
        local moved = emptyOut(props)
        c.spilled = (c.spilled or 0) + moved
        print("[LLMNPC] work: lift emptied " .. moved .. " things onto the floor")
    end
    if props.pickUpTool and not props:hasTool(npc, "pickup") then return nil, "tools" end
    if not props:canPickUpMoveable(npc, u.sq, u.o) then
        c.why = "the game does not let the " .. string.lower(tostring(c.name)) .. " be picked up as it stands"
        return nil, c.why
    end
    u.before = carriedCount(npc)
    local direction = props:getFaceDirectionFromSpriteName(props.sprite:getName())
    local object = props:findOnSquare(u.sq, props.spriteName)
    return ISMoveablesAction:new(npc, u.sq, "pickup", props.spriteName, object or u.o, direction, nil, nil)
end

-- Gone from its square and more in what she carries: both, or it is not picked up.
function Lift.check(c, npc, u)
    if u.o:getObjectIndex() ~= -1 or carriedCount(npc) <= (u.before or 0) then
        c.why = "you tried, and the " .. string.lower(tostring(c.name)) .. " is still where it was: it is not in what you carry"
        return false
    end
    c.got[#c.got + 1] = string.lower(tostring(c.name))
    c.summary = "picked up the " .. table.concat(c.got, ", the ")
        .. ((c.spilled or 0) > 0 and (" (the " .. c.spilled .. " things that were inside are on the floor)") or "")
    return true
end

-- ---------------------------------------------------------------- filling water
-- Her bottles, pots and the like (empty, or holding water and not full) at the nearest tap, sink, barrel or well
-- with water (ISTakeWaterAction). Clean water first; tainted water when there is no other (boil it before drinking).

local function waterIn(fc)
    if fc:isEmpty() then return true end
    local f = fc:getPrimaryFluid()
    return f == Fluid.Water or f == Fluid.TaintedWater
end

local function fillable(item)
    local fc = item:getFluidContainer()
    return fc ~= nil and not fc:isFull() and waterIn(fc)
end

local function waterSource(npc, skip)
    local mine = npc:getCurrentSquare()
    if not mine then return nil end
    local best, bestGap, bestClean
    for dx = -FETCH_INDOOR, FETCH_INDOOR do
        for dy = -FETCH_INDOOR, FETCH_INDOOR do
            local sq = getCell():getGridSquare(mine:getX() + dx, mine:getY() + dy, mine:getZ())
            if sq and inBuildingOrNear(npc, sq) then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    local o = objects:get(i)
                    -- Not an animal trough (2026-11-26: she filled her bottles back out of the trough she had just filled).
                    if not skip[o] and o:hasWater() and o:getFluidAmount() > 0.1 and not instanceof(o, "IsoFeedingTrough") then
                        local clean = not o:isTaintedWater()
                        local gap = dx * dx + dy * dy
                        if not best or (clean and not bestClean) or (clean == bestClean and gap < bestGap) then
                            best, bestGap, bestClean = o, gap, clean
                        end
                    end
                end
            end
        end
    end
    return best
end

local Fill = { noun = "containers" }

function Fill.start(c, npc)
    local items = itemsOf(npc, fillable)
    if #items == 0 then return "you carry nothing empty to put water in" end
    c.wanted = #items
    return nil
end

function Fill.next(c, npc)
    local item
    for _, it in ipairs(itemsOf(npc, fillable)) do
        if not c.skip[it] then item = it break end
    end
    if not item then return nil, "" end
    local source = waterSource(npc, c.skip)
    if not source then return nil, c.done > 0 and "the water ran out" or "there is no tap, sink, barrel or well with water near you" end
    c.tainted = c.tainted or source:isTaintedWater()
    local stands = standsAround(source:getSquare(), false)
    if stands == "" then stands = standsAround(source:getSquare(), true) end
    return { item = item, o = source, stands = stands, lacks = {} }
end

function Fill.action(c, npc, u)
    toHand(npc, u.item)
    return ISTakeWaterAction:new(npc, u.item, u.o, u.o:isTaintedWater())
end

function Fill.check(c, npc, u)
    local fc = u.item:getFluidContainer()
    if fc and fc:isFull() then return true end
    if u.o:getFluidAmount() <= 0.1 then c.skip[u.o] = true end
    return fc and not fc:isEmpty()
end

-- ---------------------------------------------------------------- reading
-- A book or magazine she carries (ISReadABook): skill books raise how fast she learns that skill, recipe
-- magazines teach their recipes, the rest pass the time. A skill book takes hours; she reads where she stands.

local function isReadable(item)
    if not instanceof(item, "Literature") then return false end
    if item:hasModData() and item:getModData().printMedia then return false end   -- flyers open a window for him
    return true
end

local function finished(npc, item)
    local pages = item:getNumberOfPages()
    if pages and pages > 0 then return npc:getAlreadyReadPages(item:getFullType()) >= pages end
    local recipes = item:getLearnedRecipes()
    if recipes and recipes:size() > 0 then
        for i = 0, recipes:size() - 1 do
            if not npc:isRecipeActuallyKnown(recipes:get(i)) then return false end
        end
        return true
    end
    return false
end

local Read = { noun = "books" }

function Read.start(c, npc)
    local pick
    for _, item in ipairs(itemsOf(npc, isReadable)) do
        if hasWords(item:getDisplayName(), c.arg) and not finished(npc, item) then pick = item break end
    end
    if not pick and c.arg ~= "" then
        -- Read already (2026-12-14: "read the generator magazine, then hook it up" failed on the reading, and her
        -- brain dropped the hooking up): she knows what it says, so that step is done, not failed.
        for _, item in ipairs(itemsOf(npc, isReadable)) do
            if hasWords(item:getDisplayName(), c.arg) then
                return { done = "you had read the " .. item:getDisplayName() .. " already: you know what it teaches" }
            end
        end
    end
    if not pick then
        return c.arg ~= "" and ("you carry nothing to read called \"" .. c.arg .. "\" that you have not read already")
            or "you carry no book or magazine you have not read already"
    end
    c.item = pick
    c.wanted = 1
    c.what = pick:getDisplayName()
    return nil
end

function Read.next(c, npc)
    if c.done >= 1 then return nil, "" end
    if npc:tooDarkToRead() then return nil, "it is too dark to read here" end
    return { item = c.item, stands = "", lacks = {} }
end

function Read.action(c, npc, u)
    if not npc:getInventory():containsRecursive(u.item) then return nil, "gone" end
    toHand(npc, u.item)
    return ISReadABook:new(npc, u.item)
end

function Read.check(c, npc, u)
    -- Reading stops when it is done (or too dark): a finished book counts; a novel counts once read through.
    return finished(npc, u.item) or not (u.item:getNumberOfPages() and u.item:getNumberOfPages() > 0)
end

-- ---------------------------------------------------------------- fishing
-- With a rod from the shore. The player's rod fishing is a hand-played minigame (FishingManager), not a timed action,
-- so her wait for a bite is an action of ours (LLMNPC_FishAction); what bites is the game's own catch (Fishing.Fish:
-- its fish tables by lure, river or lake, her skill and the fish left there; trash too), and the XP is the game's
-- (2 per cm of fish, 1 for trash, as ISPickupFishAction). Bait or a lure goes on with the game's AIAttachLureAction.

local function isRod(item) return item:getType():find("FishingRod", 1, true) ~= nil and not item:isBroken() end
local function isLure(item) return Fishing and Fishing.lure and Fishing.lure.All[item:getFullType()] ~= nil end
local FISH_MOST_HOURS = 4

-- A rod in hand starts the player's fishing minigame for whoever holds it. On her body it reads his mouse, sees nobody
-- aiming at the water, and ends the game's fishing state every tick: her fishing is ours, so it is not started for her
-- (2026-12-25).
if Fishing and Fishing.Handler and Fishing.Handler.handleFishing then
    local handleFishing = Fishing.Handler.handleFishing
    function Fishing.Handler.handleFishing(player, item)
        if player and player.setHoldAim then return end      -- one of our bodies, not a player
        return handleFishing(player, item)
    end
end

LLMNPC_FishAction = ISBaseTimedAction:derive("LLMNPC_FishAction")

function LLMNPC_FishAction:isValid()
    return self.character:getInventory():containsRecursive(self.rod) and self.rod:getModData().fishing_Lure ~= nil
end

function LLMNPC_FishAction:waitToStart()
    self.character:faceLocationF(self.wx + 0.5, self.wy + 0.5)
    return self.character:shouldBeTurning()
end

-- Her moves are the game's own fishing ones: cast, wait, play the fish, lift it out. They live in the game's fishing
-- state, entered by its event as a player's are; with the stages named but no event she only ever held the rod
-- (seen in the footage, 2026-12-25). Lengths in action time, about 50 to the second.
local CAST_TIME, REEL_TIME, FISH_UP_TIME, TRASH_UP_TIME, LEAST_WAIT = 105, 260, 267, 187, 200

function LLMNPC_FishAction:stage(name)
    if self.stageNow == name then return end
    self.stageNow = name
    self.character:setFishingStage(name)
end

function LLMNPC_FishAction:hush()
    if self.sound then self.character:stopOrTriggerSound(self.sound) end
    self.sound = nil
end

function LLMNPC_FishAction:start()
    self.character:setPrimaryHandItem(self.rod)
    self.character:setSecondaryHandItem(nil)
    self.character:resetEquippedHandsModels()
    self.character:setVariable("FishingFinished", false)
    self:stage("Cast")
    self.character:reportEvent("EventFishing")
    self.sound = self.character:playSound("CastFishingLine")
end

-- What bit, by the game's own roll. The roll sets the game speed to normal for the player's reeling; the speed he
-- chose is kept.
function LLMNPC_FishAction:roll()
    if self.item then return end
    local speed = getGameSpeed()
    local fish = Fishing.Fish:new(self.character, self.rod:getModData().fishing_Lure, true, self.wx, self.wy)
    local config, trash = fish:getFishByLure()
    if speed and speed ~= getGameSpeed() then setGameSpeed(speed) end
    self.trash = trash
    if trash then
        self.item = instanceItem(config)
    else
        self.item = fish:createFish(config)
    end
end

-- The fish pulls one way and another while she plays it; a bigger one pulls the game's harder way.
function LLMNPC_FishAction:play(since)
    local size = self.item and self.item:getModData().fishing_FishSize or 0
    self:stage(size > 30 and "StrikeHard" or size > 15 and "StrikeMedium" or "Strike")
    self.character:setVariable("FishingX", tostring(0.8 * math.sin(since / 38)))
    self.character:setVariable("FishingY", tostring(0.6 * math.sin(since / 23)))
end

function LLMNPC_FishAction:lift(left)
    self:stage(self.trash and "PickUpTrash" or "PickUp")
    local delta = 1 - left / self.upTime
    -- in hand and put away at the same moments as the game's own pick-up (ISPickupFishAction)
    if delta >= (self.trash and 0.17 or 0.12) and not self.shown and self.item then
        self.shown = true
        local model = self.item:getModData().fishing_FishHandItem
        if model then
            self:setOverrideHandModels(self.rod, model)
        else
            self:setOverrideHandModels(self.rod:getStaticModel(), getItemStaticModel("Base.FishingTrash"))
        end
    end
    if delta >= (self.trash and 0.7 or 0.8) and self.shown and not self.stowed then
        self.stowed = true
        self:setOverrideHandModels(self.rod, nil)
    end
end

function LLMNPC_FishAction:update()
    self.character:faceLocationF(self.wx + 0.5, self.wy + 0.5)
    if self.character.setHoldAim then self.character:setHoldAim(true) end
    local gone = self:getJobDelta() * self.maxTime
    local left = self.maxTime - gone
    if left <= self.upTime then
        if not self.lifting then
            self.lifting = true
            self:roll()
            self:hush()
            self.character:playSound("PickUpFish")
        end
        self:lift(left)
    elseif self.bite or left <= self.upTime + REEL_TIME then
        if not self.bite then
            self.bite = true
            self:roll()
            if self.trash then self.upTime = TRASH_UP_TIME end
            self:hush()
            self.sound = self.character:playSound("ReelFishingLineMedium")
            local sq = getCell():getGridSquare(self.wx, self.wy, 0)
            if sq then pcall(sq.startWaterSplash, sq, true, 0, 0) end
        end
        self:play(self.upTime + REEL_TIME - left)
    elseif gone > CAST_TIME then
        self:stage("Idle")
    end
    self.character:setMetabolicTarget(Metabolics.LightDomestic)
end

function LLMNPC_FishAction:finishPose()
    self:hush()
    if self.shown and not self.stowed then self:setOverrideHandModels(self.rod, nil) end
    if self.character.setHoldAim then self.character:setHoldAim(false) end
    self.character:setFishingStage("")
    self.character:clearVariable("FishingStage")
    self.character:clearVariable("FishingX")
    self.character:clearVariable("FishingY")
    self.character:setVariable("FishingFinished", true)
end

function LLMNPC_FishAction:stop()
    self:finishPose()
    ISBaseTimedAction.stop(self)
end

function LLMNPC_FishAction:perform()
    self:finishPose()
    ISBaseTimedAction.perform(self)
end

function LLMNPC_FishAction:complete()
    local npc = self.character
    local lure = self.rod:getModData().fishing_Lure
    self:roll()
    local item, trash = self.item, self.trash
    if item and not trash then FishSchoolManager.getInstance():catchFish(self.wx, self.wy) end
    if not item then return true end
    local size = item:getModData().fishing_FishSize
    addXp(npc, Perks.Fishing, size and 2 * size or 1)
    if npc:getInventory():hasRoomFor(npc, item) then
        npc:getInventory():AddItem(item)
    else
        npc:getCurrentSquare():AddWorldInventoryItem(item, ZombRandFloat(0.2, 0.8), ZombRandFloat(0.2, 0.8), 0)
    end
    self.caught = item
    -- The bait may be eaten (as FishingRod:consumeLure): a lure lasts longer than bait.
    if lure then
        local level = npc:getPerkLevel(Perks.Fishing)
        local gone
        if Fishing.lure.ArtificalLure and Fishing.lure.ArtificalLure[lure] then
            gone = ZombRand(30 * (level + 1)) == 0 and not trash
        else
            gone = ZombRand(20) > level and not trash
        end
        if gone then
            self.rod:getModData().fishing_Lure = nil
            self.rod:setName(self.rod:getScriptItem():getDisplayName())
        end
    end
    return true
end

function LLMNPC_FishAction:getDuration()
    -- A bite comes sooner with skill: half a minute to two minutes of waiting at level 0, at normal speed.
    local level = self.character:getPerkLevel(Perks.Fishing)
    return math.max(CAST_TIME + LEAST_WAIT + REEL_TIME + self.upTime,
        math.floor(ZombRand(1500, 6000) / (1 + level * 0.15)))
end

function LLMNPC_FishAction:new(character, rod, wx, wy)
    local o = ISBaseTimedAction.new(self, character)
    o.rod = rod
    o.wx, o.wy = wx, wy
    o.stopOnWalk = true
    o.stopOnRun = true
    o.upTime = FISH_UP_TIME
    o.maxTime = o:getDuration()
    return o
end

-- The nearest shore: a free land square beside water she can stand on, and the water square she casts to.
local function shoreNear(npc, tiles, skip)
    local mine = npc:getCurrentSquare()
    if not mine then return nil end
    local best, bestGap
    for dx = -tiles, tiles do
        for dy = -tiles, tiles do
            local gap = dx * dx + dy * dy
            if gap <= tiles * tiles and (not bestGap or gap < bestGap) then
                local sq = getCell():getGridSquare(mine:getX() + dx, mine:getY() + dy, 0)
                if sq and not sq:isWaterSquare() and sq:isFree(false) and not skip[sq] then
                    for _, d in ipairs({ { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) do
                        local w = getCell():getGridSquare(sq:getX() + d[1], sq:getY() + d[2], 0)
                        local far = getCell():getGridSquare(sq:getX() + 3 * d[1], sq:getY() + 3 * d[2], 0)
                        if w and w:isWaterSquare() then
                            local wx, wy = sq:getX() + d[1], sq:getY() + d[2]
                            if far and far:isWaterSquare() then wx, wy = far:getX(), far:getY() end
                            best, bestGap = { sq = sq, wx = wx, wy = wy }, gap
                            break
                        end
                    end
                end
            end
        end
    end
    return best
end

local FishKind = { noun = "fish" }

function FishKind.start(c, npc)
    c.tiles = math.max(5, math.min(30, c.extra or 20))
    c.shore = shoreNear(npc, c.tiles, {})
    if not c.shore then return "there is no water to fish in near you" end
    c.since = getGameTime():getWorldAgeHours()
    c.caught = {}
    return nil
end

function FishKind.next(c, npc)
    if getGameTime():getWorldAgeHours() - c.since > FISH_MOST_HOURS then return nil, "after hours of fishing" end
    if not npc:isEnduranceSufficientForAction() then return nil, "you are too tired to keep fishing" end
    local rod = itemsOf(npc, isRod)[1]
    local lacks = { { "a fishing rod", isRod, 1 } }
    if rod and not rod:getModData().fishing_Lure then lacks[2] = { "bait or a lure (worms, insects, a lure...)", isLure, 1 } end
    local s = c.shore
    return { o = s.sq, stands = s.sq:getX() .. "," .. s.sq:getY() .. "," .. s.sq:getZ(), lacks = lacks }
end

function FishKind.action(c, npc, u)
    local rod = itemsOf(npc, isRod)[1]
    if not rod then return nil, "lack" end
    toHand(npc, rod)
    if not rod:getModData().fishing_Lure then
        local lure = itemsOf(npc, isLure)[1]
        if not lure then return nil, "lack" end
        toHand(npc, lure)
        u.attaching = true
        return AIAttachLureAction:new(npc, rod, lure)
    end
    u.attaching = false
    u.action = LLMNPC_FishAction:new(npc, rod, c.shore.wx, c.shore.wy)
    return u.action
end

function FishKind.check(c, npc, u)
    if u.attaching then return "again" end
    local item = u.action and u.action.caught
    if not item then return false end
    c.caught[#c.caught + 1] = u.action.trash and ("junk (" .. item:getDisplayName() .. ")") or item:getDisplayName()
    c.what = table.concat(c.caught, ", ")
    c.summary = "caught " .. c.what
    tell("working", c.summary)
    return true
end

-- ---------------------------------------------------------------- gardening
-- The garden plots around her (the game's farming system): harvest what is ripe (ISHarvestPlantAction), sow the seeds
-- she carries in empty furrows (ISSeedActionNew, only seeds she knows how to grow, as the game's menu asks), water
-- what is dry (ISWaterPlantAction, with a watering can or any water she carries). Asked to, she digs new furrows
-- (ISPlowAction: with a trowel or shovel she carries, else by hand, as the game lets the player) and pulls up tall
-- grass (ISRemoveGrass). 2026-11-20: furrows by hand are part of gardening, not the digging she never does.
local Garden   -- made in the block below (Kahlua: keeps the main chunk under 200 locals)
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local function plotsNear(c)
    local out = {}
    if not CFarmingSystem or not CFarmingSystem.instance then return out end
    for dx = -c.tiles, c.tiles do
        for dy = -c.tiles, c.tiles do
            local sq = getCell():getGridSquare(c.x + dx, c.y + dy, c.z)
            local plant = sq and CFarmingSystem.instance:getLuaObjectOnSquare(sq)
            if plant then out[#out + 1] = { plant = plant, sq = sq, gap = dx * dx + dy * dy } end
        end
    end
    table.sort(out, function(a, b) return a.gap < b.gap end)
    return out
end

local function goodSeed(item)
    if not item:hasTag(ItemTag.IS_SEED) then return false end
    if not instanceof(item, "Food") then return true end
    return not item:isRotten() and not item:isCooked() and not item:isBurnt()
end

-- A seed she carries and knows how to grow (and that the words name, if any): item and the game's plant type.
local function seedFor(c, npc)
    if not farming_vegetableconf or not farming_vegetableconf.props then return nil end
    local unknown
    for typeOfSeed, props in pairs(farming_vegetableconf.props) do
        local name = getText("Farming_" .. typeOfSeed)
        for _, seedName in ipairs(props.seedTypes or { props.seedName }) do
            local seed = npc:getInventory():getFirstTypeEvalRecurse(seedName, goodSeed)
            if seed and (c.seed == "" or hasWords(name, c.seed) or hasWords(seed:getDisplayName(), c.seed)) then
                local knows = npc:isRecipeActuallyKnown(props.seasonRecipe) or CFarmingSystem.instance:getXp(npc) >= 6
                if knows then return seed, typeOfSeed end
                unknown = name
            end
        end
    end
    return nil, nil, unknown
end

local function waterCan(npc)
    local best, most = nil, 0
    for _, item in ipairs(itemsOf(npc, function(i) return ISFarmingMenu.getWaterUsesInteger(i) > 0 end)) do
        local uses = ISFarmingMenu.getWaterUsesInteger(item)
        if uses > most then best, most = item, uses end
    end
    return best, most
end

local function plantState(p)
    pcall(p.updateFromIsoObject, p)
    return p.state
end

local function isDigTool(item) return item:hasTag(ItemTag.DIG_PLOW) and not item:isBroken() end

local function handsHurt(npc)
    local bd = npc:getBodyDamage()
    return bd:getBodyPart(BodyPartType.Hand_L):HasInjury() or bd:getBodyPart(BodyPartType.Hand_R):HasInjury()
end

local function hasGrass(sq)
    local objects = sq:getObjects()
    for i = 0, objects:size() - 1 do
        local sprite = objects:get(i):getSprite()
        if sprite and sprite:getProperties() and sprite:getProperties():has(IsoFlagType.canBeRemoved) then return true end
    end
    return false
end

-- Ground she may dig a furrow in: the game's own test (natural dirt or grass, free, no plant, no grave), outdoors.
local function diggable(sq)
    if not sq or sq:getBuilding() or not sq:isOutside() or sq:getTree() then return false end
    local ok, yes = pcall(ISFarmingMenu.canDigHereSquare, sq)
    return ok and yes == true
end

-- The next square for a new furrow or for grass to pull, nearest to where she was asked; for a furrow, one beside a
-- plot counts 3 tiles nearer (a bed grows in rows).
local function nextGround(c, test, rows)
    local plots = {}
    for _, p in ipairs(rows and plotsNear(c) or {}) do plots[p.sq:getX() .. "," .. p.sq:getY()] = true end
    local best, bestScore
    for dx = -c.tiles, c.tiles do
        for dy = -c.tiles, c.tiles do
            local gap = dx * dx + dy * dy
            if gap <= c.tiles * c.tiles then
                local x, y = c.x + dx, c.y + dy
                local sq = getCell():getGridSquare(x, y, c.z)
                if sq and not c.skip[sq] and test(sq) then
                    local beside = plots[(x + 1) .. "," .. y] or plots[(x - 1) .. "," .. y] or plots[x .. "," .. (y + 1)]
                        or plots[x .. "," .. (y - 1)]
                    local score = math.sqrt(gap) - (beside and 3 or 0)   -- beside a plot: up to 3 tiles further is fine
                    if not bestScore or score < bestScore then
                        local stands = standsAround(sq, true)
                        if stands ~= "" then best, bestScore = { o = sq, sq = sq, stands = stands, lacks = {} }, score end
                    end
                end
            end
        end
    end
    return best
end

Garden = { noun = "garden jobs" }

function Garden.start(c, npc)
    c.tiles = math.max(3, math.min(20, c.extra or 10))
    -- "<task>:<seed words>": all, harvest, sow, water, dig (new furrows) or grass (pull up tall grass), and which
    -- seeds (none: any she has)
    local task, words = tostring(c.arg or ""):match("^(%a*):?(.*)$")
    local tasks = { harvest = true, sow = true, water = true, dig = true, grass = true }
    c.task = tasks[task] and task or "all"
    c.seed = words or ""
    c.counts = { harvest = 0, sow = 0, water = 0, dig = 0, grass = 0 }
    if c.task == "dig" or c.task == "grass" then
        c.countsItself = true
        return nil
    end
    if #plotsNear(c) == 0 then return "there are no garden plots near you: dig furrows first (task dig)" end
    -- For one task alone, a count is how many plots at most ("plant exactly three"): before, a count was read only
    -- for dig and grass, and five furrows asked for three were all sown. 50 is "no number given" (NativeBody).
    c.limit = (c.task ~= "all" and c.wanted < 50) and c.wanted or nil
    c.wanted = 99
    return nil
end

local function groundSummary(c)
    local n = c.counts[c.task]
    if n == 0 then return "" end
    return (c.task == "dig" and ("dug " .. n .. (n == 1 and " furrow" or " furrows"))
        or ("pulled up the grass on " .. n .. (n == 1 and " square" or " squares")))
end

local function groundNext(c, npc)
    c.summary = groundSummary(c)
    if c.counts[c.task] >= c.wanted then return nil, "" end
    if not npc:isEnduranceSufficientForAction() then return nil, "you are too worn out to keep at it" end
    if c.task == "dig" then
        if not itemsOf(npc, isDigTool)[1] and handsHurt(npc) then
            return nil, "your hands are hurt, and you carry no trowel or shovel to dig with"
        end
        local u = nextGround(c, diggable, true)
        if not u then return nil, "there is no more open dirt or grass to dig here" end
        u.task = "dig"
        return u
    end
    local u = nextGround(c, hasGrass)
    if not u then return nil, c.counts.grass > 0 and "" or "there is no tall grass to pull up around here" end
    u.task = "grass"
    return u
end

function Garden.next(c, npc)
    if c.task == "dig" or c.task == "grass" then return groundNext(c, npc) end
    local lackSeed, lackWater, unknown, anyFurrow = false, false, nil, false
    local capped = c.limit ~= nil and c.counts[c.task] >= c.limit   -- as many as he asked for: no more
    for _, p in ipairs(capped and {} or plotsNear(c)) do
        local plant = p.plant
        local state = plantState(plant)
        local done = c.skip[p.sq]
        local dead = state == "dead" or state == "rotten" or state == "destroyed" or state == "harvested"
        if not done and not dead then
            local stands = p.sq:getX() .. "," .. p.sq:getY() .. "," .. p.sq:getZ()
            local around = standsAround(p.sq, true)
            if around ~= "" then stands = stands .. ";" .. around end
            if (c.task == "all" or c.task == "harvest") and plant:canHarvest() then
                return { o = p.sq, plant = plant, sq = p.sq, task = "harvest", stands = stands, lacks = {} }
            end
            if state == "plow" then anyFurrow = true end
            if (c.task == "all" or c.task == "sow") and state == "plow" then
                local seed, typeOfSeed, notKnown = seedFor(c, npc)
                if seed then
                    return { o = p.sq, plant = plant, sq = p.sq, task = "sow", seed = seed, typeOfSeed = typeOfSeed,
                        stands = stands, lacks = {} }
                end
                lackSeed = true
                unknown = unknown or notKnown
            end
            if (c.task == "all" or c.task == "water") and state == "seeded" and (plant.waterLvl or 100) < 80 then
                if waterCan(npc) then
                    return { o = p.sq, plant = plant, sq = p.sq, task = "water", before = plant.waterLvl, stands = stands, lacks = {} }
                end
                lackWater = true
            end
        end
    end
    local parts = {}
    for _, t in ipairs({ "harvest", "sow", "water" }) do
        local n = c.counts[t]
        if n > 0 then
            parts[#parts + 1] = (t == "harvest" and "harvested " or t == "sow" and "sowed " or "watered ") .. n
                .. (n == 1 and " plot" or " plots")
        end
    end
    c.summary = table.concat(parts, ", ")
    local why = ""
    if unknown then why = "you do not know how to grow " .. unknown .. " yet (its farming magazine teaches it)"
    elseif lackSeed and c.task ~= "water" and c.task ~= "harvest" then why = "you have no seeds for the empty furrows"
    elseif c.task == "sow" and not anyFurrow and not capped then why = "there is no empty furrow left to sow: dig new ones first (task dig)"
    elseif lackWater and c.task ~= "sow" and c.task ~= "harvest" then why = "you carry no water for the dry plants" end
    if c.done == 0 and why == "" then why = "nothing in the garden needs doing right now" end
    if c.done == 0 then return nil, why end
    return nil, why
end

function Garden.action(c, npc, u)
    if u.task == "dig" then
        local tool = itemsOf(npc, isDigTool)[1]
        if tool then
            toHand(npc, tool)
            equip(npc, tool, nil)
        elseif handsHurt(npc) then
            return nil, "hurt"
        end
        return ISPlowAction:new(npc, u.sq, tool)
    end
    if u.task == "grass" then return ISRemoveGrass:new(npc, u.sq) end
    if u.task == "harvest" then return ISHarvestPlantAction:new(npc, u.plant, 100) end
    if u.task == "sow" then
        if not npc:getInventory():containsRecursive(u.seed) then return nil, "lack" end
        toHand(npc, u.seed)
        return ISSeedActionNew:new(npc, u.seed, u.typeOfSeed, u.plant)
    end
    local can, uses = waterCan(npc)
    if not can then return nil, "lack" end
    toHand(npc, can)
    equip(npc, can, nil)
    local use = math.min(10, uses, math.ceil((100 - (u.plant.waterLvl or 0)) / 10))
    local action = ISWaterPlantAction:new(npc, can, use, u.sq, 20 + 6 * use)
    -- The game's action sends each pour to the farming system under the pouring player's slot, and hers is none
    -- of the game's (SinglePlayerServer: "receiveGlobalObjects: player is null"): every pour was dropped, her can
    -- ran dry and the plants stayed as they were (found 2026-12-24). Her pours go to the plant itself, as the
    -- action's own end does for the pours left over.
    action.update = function(self)
        local progress = self:getJobDelta() - (self.usesUsed * self.deltaPerUse)
        if progress >= self.deltaPerUse and self.uses > 0 and ISFarmingMenu.getWaterUsesInteger(self.item) > 0 then
            local plant = SFarmingSystem and SFarmingSystem.instance and SFarmingSystem.instance:getLuaObjectOnSquare(self.sq)
            if plant then plant:water(nil, 1) end
            self.uses = self.uses - 1
            self.usesUsed = self.usesUsed + 1
            self:useItemOneUnit()
        end
        self.item:setJobDelta(self:getJobDelta())
        self.character:faceLocation(self.sq:getX(), self.sq:getY())
        self.character:setMetabolicTarget(Metabolics.LightWork)
    end
    return action
end

function Garden.check(c, npc, u)
    if u.task == "dig" or u.task == "grass" then
        local ok
        if u.task == "dig" then
            local plant = CFarmingSystem.instance:getLuaObjectOnSquare(u.sq)
            ok = plant ~= nil and plantState(plant) == "plow"
        else
            ok = not hasGrass(u.sq)
        end
        if ok then
            c.counts[u.task] = c.counts[u.task] + 1
            c.done = c.counts[u.task]
            c.skip[u.sq] = true
            c.summary = groundSummary(c)
            tell("working", c.summary)
        end
        return ok
    end
    local state = plantState(u.plant)
    local ok
    if u.task == "harvest" then ok = not u.plant:canHarvest()
    elseif u.task == "sow" then ok = state ~= "plow"
    else ok = (u.plant.waterLvl or 0) > (u.before or 0) end
    if ok then
        c.counts[u.task] = c.counts[u.task] + 1
        if u.task ~= "water" or (u.plant.waterLvl or 0) >= 80 then c.skip[u.sq] = c.skip[u.sq] or (u.task ~= "sow") end
    end
    return ok
end
end)

-- ---------------------------------------------------------------- trapping
-- (2026-11-21, job list) The game's own traps and actions: she sets the traps she carries (the game's build
-- action with its trap object, TrapBO, as his trap cursor does) on the best ground near where she was asked, baits
-- them with food she carries (ISAddBaitAction), checks them (ISCheckTrapAction: the catch comes to her), kills a
-- catch that comes out alive (ISKillAnimalInInventory, as his "Kill Animal"; it needs no weapon) and sets the bait
-- again, or takes traps up (ISRemoveTrapAction). The game decides what is caught, by the trap, the bait, the ground
-- (forest beats town) and her Trapping, and only while nobody is near the trap.
local liveInArms, TrapKind   -- made in the block below (Kahlua: keeps the main chunk under 200 locals)
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local TRAP_TILES, TRAP_GAP = 15, 3   -- how far from where she was asked she sets traps; traps at least this far apart

local function trapDef(item)
    if not Traps then return nil end
    local t = item:getFullType()
    for _, def in ipairs(Traps) do
        if def.type == t then return def end
    end
    return nil
end

local function isTrapItem(item) return trapDef(item) ~= nil end

-- How well this food baits that trap: the most any animal the trap holds wants it (the game's bait table), else a
-- little for any filling raw food (the game takes those too).
local function baitValue(item, trapType)
    if not instanceof(item, "Food") or item:isCooked() or item:haveExtraItems() then return 0 end
    if item:getCustomMenuOption() == "Drink" then return 0 end
    local best = 0
    for _, a in ipairs(TrapAnimals or {}) do
        if (not trapType or (a.traps and a.traps[trapType])) and a.baits and a.baits[item:getFullType()] then
            best = math.max(best, a.baits[item:getFullType()])
        end
    end
    if best == 0 and item:getHungerChange() <= -0.05 then best = 1 end
    return best
end


local function baitFor(npc, trapType)
    local best, bestScore
    for _, item in ipairs(itemsOf(npc, function(i) return baitValue(i, trapType) > 0 end)) do
        local score = baitValue(item, trapType)
        if not bestScore or score > bestScore then best, bestScore = item, score end
    end
    return best
end

-- The traps set around (x, y): the game's trap objects within tiles.
local function trapsNear(x, y, z, tiles)
    local out = {}
    local sys = CTrapSystem and CTrapSystem.instance
    if not sys then return out end
    for i = 1, (sys:getLuaObjectCount() or 0) do
        local t = sys:getLuaObjectByIndex(i)
        if t and t.z == z and math.abs(t.x - x) <= tiles and math.abs(t.y - y) <= tiles then out[#out + 1] = t end
    end
    return out
end

-- How good this ground is for that trap: the best chance any animal it holds has in the zones here.
local function groundValue(sq, trapType)
    local zones = TrapSystem.getTrapZones(sq)
    local best = 0
    for _, a in ipairs(TrapAnimals or {}) do
        if a.traps and a.traps[trapType] then
            for zone in pairs(zones) do best = math.max(best, a.zone[zone] or 0) end
        end
    end
    return best
end

-- Where the game lets a trap stand (TrapBO:isValid's rules), outdoors and away from other traps.
local function trapGround(sq, near)
    if not sq or sq:getBuilding() or not sq:isOutside() or sq:getTree() or sq:isWaterSquare() then return false end
    if sq:getMovingObjects():size() > 0 or not sq:has(IsoFlagType.solidfloor) then return false end
    if sq:has(IsoFlagType.solid) or sq:has(IsoFlagType.solidtrans) then return false end
    if CTrapGlobalObject.checkForWallExploit(nil, sq) then return false end
    for _, t in ipairs(near) do
        if math.abs(t.x - sq:getX()) < TRAP_GAP and math.abs(t.y - sq:getY()) < TRAP_GAP then return false end
    end
    return true
end

-- What is in a trap now: the game's own record of it (single player: the server side is here too), which the
-- client copy follows a little later (a catch put in a moment ago showed in one and not the other).
local function trapNow(t)
    local s = STrapSystem and STrapSystem.instance and STrapSystem.instance:getLuaObjectAt(t.x, t.y, t.z) or t
    return (s.animal and s.animal.type) or nil, s.bait, (s.animal and s.animal.canBeAlive) and true or false
end

-- A live animal in her arms (a live catch, or one she carries to the pen).
function liveInArms(npc)
    local item = npc:getPrimaryHandItem()
    if item and instanceof(item, "AnimalInventoryItem") then return item end
    return nil
end

local function trapName(trapType)
    local script = getScriptManager():FindItem(trapType)
    return script and string.lower(script:getDisplayName()) or "trap"
end

TrapKind = { noun = "traps" }

function TrapKind.start(c, npc)
    c.tiles = math.max(3, math.min(30, c.extra or TRAP_TILES))
    -- "<task>": set (the traps she carries), check (catches and bait), take (traps up), all (check, then set)
    local task = tostring(c.arg or ""):match("^(%a*)")
    local tasks = { set = true, check = true, take = true }
    c.task = tasks[task] and task or "all"
    -- A live catch is killed on the spot (2026-12-14: a live rabbit in her arms weighs 18 and she would not
    -- set it down); kept alive in her arms only when he wants it so (":alive").
    c.keepAlive = tostring(c.arg or ""):find(":alive", 1, true) ~= nil
    c.caught, c.set, c.baited, c.taken = {}, 0, 0, 0
    c.placed = {}
    local carried = #itemsOf(npc, isTrapItem)
    local near = #trapsNear(c.x, c.y, c.z, c.tiles)
    if c.task == "set" and carried == 0 then return "you carry no traps to set (make one, or take one from the player)" end
    if (c.task == "check" or c.task == "take") and near == 0 then return "there are no traps set near here" end
    if c.task == "all" and carried == 0 and near == 0 then return "you carry no traps and there are none set near here" end
    if c.task == "set" then
        c.wanted = math.min(c.wanted, carried)
    else
        c.wanted = 99
    end
    c.countsItself = true
    return nil
end

local function trapSummary(c)
    local parts = {}
    if #c.caught > 0 then parts[#parts + 1] = "caught " .. table.concat(c.caught, ", ") end
    if c.set > 0 then parts[#parts + 1] = "set " .. c.set .. (c.set == 1 and " trap" or " traps") end
    if c.baited > 0 then parts[#parts + 1] = "baited " .. c.baited end
    if c.taken > 0 then parts[#parts + 1] = "took up " .. c.taken .. (c.taken == 1 and " trap" or " traps") end
    local out = table.concat(parts, "; ")
    if c.set > 0 then out = out .. " (traps catch only while nobody is near them: leave them a day or so)" end
    if c.live then
        out = out .. "; you hold the live " .. string.lower(c.live) .. " in your arms: never set it down until it is in an"
            .. " animal pen (herd_animals, task pen) or in the player's hands (give)"
    end
    if (c.leftLive or 0) > 0 then
        out = out .. "; " .. c.leftLive .. " more caught alive left in " .. (c.leftLive == 1 and "its trap" or "their traps")
            .. " (your arms are full): check again once your arms are free"
    end
    return out
end

-- A trap's square and where she stands beside it.
local function trapUnit(t, task)
    local sq = getCell():getGridSquare(t.x, t.y, t.z)
    if not sq then return nil end
    local stands = standsAround(sq, true)
    if stands == "" then return nil end
    return { o = sq, sq = sq, trap = t, task = task, stands = stands, lacks = {} }
end

function TrapKind.next(c, npc)
    c.summary = trapSummary(c)
    -- Traps first (check, take): the nearest one with something to do.
    if c.task ~= "set" then
        local best, bestGap
        for _, t in ipairs(trapsNear(c.x, c.y, c.z, c.tiles)) do
            local sq = getCell():getGridSquare(t.x, t.y, t.z)
            if sq and not c.skip[sq] then
                local task
                local animal, bait, alive = trapNow(t)
                -- A live catch comes out into both hands: with one in her arms already, the next stays in its trap
                -- (taking it would make her drop the first, 2026-11-26).
                if animal and alive and c.keepAlive and liveInArms(npc) then
                    c.skip[sq] = true
                    c.leftLive = (c.leftLive or 0) + 1
                    animal = nil
                elseif animal then task = "collect" end
                if animal then task = "collect"
                elseif c.task == "take" then task = "take"
                elseif not bait and baitFor(npc, t.trapType) then task = "bait" end
                local gap = (t.x - npc:getX()) ^ 2 + (t.y - npc:getY()) ^ 2
                if task and (not bestGap or gap < bestGap) then
                    local u = trapUnit(t, task)
                    if u then best, bestGap = u, gap end
                end
            end
        end
        if best then return best end
        if c.task == "check" or c.task == "take" then return nil, "" end
    end
    -- Then the traps she carries (set, all).
    if c.set >= c.wanted then return nil, "" end
    local item = itemsOf(npc, isTrapItem)[1]
    if not item then return nil, "" end
    local def = trapDef(item)
    local near = trapsNear(c.x, c.y, c.z, c.tiles + TRAP_GAP)
    for _, p in ipairs(c.placed) do near[#near + 1] = p end
    local best, bestScore
    for dx = -c.tiles, c.tiles do
        for dy = -c.tiles, c.tiles do
            local gap = dx * dx + dy * dy
            if gap <= c.tiles * c.tiles then
                local sq = getCell():getGridSquare(c.x + dx, c.y + dy, c.z)
                if sq and not c.skip[sq] and trapGround(sq, near) then
                    local score = groundValue(sq, def.type) - math.sqrt(gap)   -- good ground is worth a short walk
                    if not bestScore or score > bestScore then
                        local stands = standsAround(sq, true)
                        if stands ~= "" then best, bestScore = { o = sq, sq = sq, task = "set", item = item, stands = stands, lacks = {} }, score end
                    end
                end
            end
        end
    end
    if not best then return nil, "there is no open ground left for a trap around here" end
    return best
end

function TrapKind.action(c, npc, u)
    if u.task == "set" then
        if not npc:getInventory():containsRecursive(u.item) then return nil, "lack" end
        toHand(npc, u.item)
        local bo = TrapBO:new(npc, u.item)
        if not bo then return nil, "no" end
        bo.player = npc:getPlayerNum()
        local time = math.max(50, 200 - npc:getPerkLevel(Perks.Woodwork) * 5)
        return ISBuildAction:new(npc, bo, u.sq:getX(), u.sq:getY(), u.sq:getZ(), false, bo:getSprite(), time)
    end
    local t = CTrapSystem.instance:getLuaObjectAt(u.sq:getX(), u.sq:getY(), u.sq:getZ())
    if u.task == "kill" then
        local live = u.live
        if not live or not npc:getInventory():contains(live) then return nil, "no" end
        return ISKillAnimalInInventory:new(npc, live)
    end
    if not t then return nil, "no" end
    u.trap = t
    if u.task == "collect" then
        u.had = {}
        local items = npc:getInventory():getItems()
        for i = 0, items:size() - 1 do u.had[items:get(i)] = true end
        return ISCheckTrapAction:new(npc, t)
    end
    if u.task == "take" then return ISRemoveTrapAction:new(npc, t) end
    -- bait
    local bait = baitFor(npc, t.trapType)
    if not bait then return nil, "no" end
    toHand(npc, bait)
    u.bait = bait:getDisplayName()
    return ISAddBaitAction:new(npc, bait, t)
end

-- What came into her hands from the trap (a live animal, or the dead one).
local function newCatch(npc, u)
    local items = npc:getInventory():getItems()
    for i = 0, items:size() - 1 do
        local item = items:get(i)
        if not u.had[item] then return item end
    end
    return nil
end

-- Hands free again after a catch (the game puts it in both hands).
local function handsOff(npc, item)
    if npc:getPrimaryHandItem() == item then npc:setPrimaryHandItem(nil) end
    if npc:getSecondaryHandItem() == item then npc:setSecondaryHandItem(nil) end
    npc:resetEquippedHandsModels()
end

function TrapKind.check(c, npc, u)
    local t = CTrapSystem.instance:getLuaObjectAt(u.sq:getX(), u.sq:getY(), u.sq:getZ())
    if u.task == "set" then
        if not t then return false end
        c.set = c.set + 1
        c.done = c.done + 1
        c.placed[#c.placed + 1] = { x = u.sq:getX(), y = u.sq:getY() }
        c.summary = trapSummary(c)
        tell("working", c.summary)
        if baitFor(npc, t.trapType) then
            u.task = "bait"
            return "again"
        end
        c.skip[u.sq] = true
        return true
    end
    local animal, bait = nil, nil
    if t then animal, bait = trapNow(t) end
    if u.task == "collect" then
        if animal then return false end
        local got = newCatch(npc, u)
        if got and instanceof(got, "AnimalInventoryItem") and not c.keepAlive then
            u.task = "kill"   -- the game's "Kill Animal" on the one in her arms, then the trap is baited again
            u.live = got
            return "again"
        end
        if got and instanceof(got, "AnimalInventoryItem") then
            -- Caught alive and wanted alive: kept in her arms until it is in a pen or in his hands (2026-11-26).
            c.live = got:getDisplayName()
            c.caught[#c.caught + 1] = "a live " .. string.lower(got:getDisplayName())
            c.done = c.done + 1
            c.summary = trapSummary(c)
            tell("working", c.summary)
            c.skip[u.sq] = true
            return true
        end
        if got then
            handsOff(npc, got)
            c.caught[#c.caught + 1] = string.lower(got:getDisplayName())
        end
        c.done = c.done + 1
    elseif u.task == "kill" then
        if u.live and npc:getInventory():contains(u.live) then return false end
        local corpse = npc:getPrimaryHandItem()
        if corpse then
            handsOff(npc, corpse)
            c.caught[#c.caught + 1] = string.lower(corpse:getDisplayName())
        end
        c.done = c.done + 1
    elseif u.task == "take" then
        if t then return false end
        c.taken = c.taken + 1
        c.done = c.done + 1
        c.skip[u.sq] = true
    else   -- bait
        if not t or not bait then return false end
        c.baited = c.baited + 1
        if not animal then c.skip[u.sq] = true end   -- a catch in it after all: emptied next
    end
    c.summary = trapSummary(c)
    tell("working", c.summary)
    -- A trap emptied of its catch is set again, with bait if she has some.
    if (u.task == "collect" or u.task == "kill") and t and not bait and baitFor(npc, t.trapType) then
        u.task = "bait"
        return "again"
    end
    if u.task ~= "bait" then c.skip[u.sq] = true end
    return true
end
end)

-- ---------------------------------------------------------------- animal care
-- (2026-11-25, job list: animal care first, herding next) The farm animals around her, with the game's own
-- actions as his animal menu runs them: water a thirsty one from water she carries (ISGiveWaterToAnimal) and fill
-- the troughs (water poured into their fluid container, animal feed into the trough), feed a hungry one from her hand (ISFeedAnimalFromHand,
-- what that animal eats from a hand), take the eggs from the hutch nests (ISHutchGrabEgg), milk (ISMilkAnimal, into a
-- bucket she carries), shear (ISShearAnimal, with shears), pet (ISPetAnimal, only when asked). The animal is held
-- still from the moment she picks it, as his menu does, and let go after.
local animalsNear, AnimalKind, wants, letGo, animalUnit   -- made in the block below (Kahlua: keeps the main chunk under 200 locals)
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

-- The squares her animal care looks over: all of home when she is at home (2026-12-10: home is the property,
-- its yard and pens too; LLMNPC_Home), else the square of c.tiles round where she stood.
local function forSquares(c, fn)
    local cell = getCell()
    if c.home then
        local done = {}
        for _, p in ipairs(c.home) do
            if p.from == "house" or p.z == c.z then
                for x = p.x1, p.x2 - 1 do
                    for y = p.y1, p.y2 - 1 do
                        local k = x * 100000 + y
                        if not done[k] then
                            done[k] = true
                            local sq = cell:getGridSquare(x, y, c.z)
                            if sq then fn(sq) end
                        end
                    end
                end
            end
        end
        return
    end
    for dx = -c.tiles, c.tiles do
        for dy = -c.tiles, c.tiles do
            local sq = cell:getGridSquare(c.x + dx, c.y + dy, c.z)
            if sq then fn(sq) end
        end
    end
end

function animalsNear(c)
    local out = {}
    forSquares(c, function(sq)
            local list = sq and sq:getAnimals()
            for i = 0, (list and list:size() or 0) - 1 do
                local a = list:get(i)
                -- His companion dog eats and drinks from its bowls (the dog mod's own needs), not from her hand.
                local dog = CompanionDogs and CompanionDogs.isDog and CompanionDogs.isDog(a)
                if a and not dog and not a:isDead() and a:isExistInTheWorld() and not a:isWild() and not a:isOnHook()
                        and hasWords(a:getAnimalType() .. " " .. a:getFullName() .. " " .. tostring(a:getAdef() and a:getAdef():getGroup() or ""), c.which) then
                    out[#out + 1] = a
                end
            end
    end)
    return out
end

local function hutchesNear(c)
    local out, seen = {}, {}
    forSquares(c, function(sq)
            local objects = sq and sq:getObjects()
            for i = 0, (objects and objects:size() or 0) - 1 do
                local o = objects:get(i)
                -- A coop is several linked pieces; only the main one keeps its dirt, nests and hens (2026-12-11: she
                -- cleaned a side piece, and a side piece is what threw on its nest count).
                local main = instanceof(o, "IsoHutch") and (o:getHutch() or o) or nil
                if main and not seen[main] then
                    seen[main] = true
                    out[#out + 1] = main
                end
            end
    end)
    return out
end

-- The trough's water: in 42.22 it lives in the trough's fluid container (the Lua side's own count no longer reaches
-- the trough; 2026-11-26: her pour went into that count and the trough stayed dry). nil when it holds no water.
local function troughWater(t)
    local fc = t:getFluidContainer()
    if not fc then return nil end
    return fc:getAmount(), fc:getCapacity()
end

-- Of the water she carries, one the trough takes (plain or tainted water: 2026-11-26 she picked a bottle of
-- carbonated water and the trough refused it).
local function troughWaterItem(npc, trough)
    local to = trough:getFluidContainer()
    if not to then return nil end
    local list = fluidList(npc, "getAllWaterFluidSources", true)
    for i = 0, list:size() - 1 do
        local item = list:get(i)
        if FluidContainer.CanTransfer(item:getFluidContainer(), to) then return item end
    end
    return nil
end

local function troughsNear(c)
    local out, seen = {}, {}
    local sys = CFeedingTroughSystem and CFeedingTroughSystem.instance
    if not sys then return out end
    for i = 1, (sys:getLuaObjectCount() or 0) do
        local t = sys:getLuaObjectByIndex(i)
        local inReach = t and (c.home and LLMNPC_Home.contains(t.x, t.y, t.z, c.home)
            or (not c.home and math.abs(t.x - c.x) <= c.tiles and math.abs(t.y - c.y) <= c.tiles))
        if t and t.z == c.z and inReach then
            local iso = t:getIsoObject()
            if iso and not seen[iso] then
                seen[iso] = true
                out[#out + 1] = { lua = t, iso = iso }
            end
        end
    end
    return out
end

-- The bowls of the Companion Dogs mod around her (2026-12-10: she keeps his dog's bowls filled). Empty when
-- that mod is not installed. A bowl holds food or water, not both (the mod's rule), like a trough.
local function dogBowlsNear(c)
    local out = {}
    local CD = CompanionDogs
    if not (CD and CD.DISH_TYPE and ISCDFillDish) then return out end
    forSquares(c, function(sq)
            local wobs = sq and sq:getWorldObjects()
            for i = 0, (wobs and wobs:size() or 0) - 1 do
                local item = wobs:get(i):getItem()
                if item and item:getFullType() == CD.DISH_TYPE then out[#out + 1] = { item = item, sq = sq } end
            end
    end)
    return out
end

-- Of a dog bowl's unit and a trough's, the one nearer her (either may be nil).
local function nearer(npc, a, b)
    if not a then return b end
    if not b then return a end
    local function d(u)
        local sq = u.bowl and u.bowl.sq or u.o:getSquare()
        return sq and npc:DistToSquared(sq:getX() + 0.5, sq:getY() + 0.5) or 1e9
    end
    return d(a) <= d(b) and a or b
end

-- A sealed can of dog food goes in opened (2026-12-10): the dog mod takes only opened dog food, as the game's
-- "Open Canned Food" makes it with a can opener.
local function canOpener(npc)
    return itemsOf(npc, function(i) return i:hasTag(ItemTag.CAN_OPENER) and not i:isBroken() end)[1]
end

local function openDogCan(npc, can)
    local box = can:getContainer()
    if not box or not canOpener(npc) then return nil end
    local open = instanceItem("Base.DogfoodOpen")
    if not open then return nil end
    box:Remove(can)
    box:AddItem(open)
    pcall(function() npc:playSound("OpenCannedFoodWithCanOpener") end)
    print("[LLMNPC] work: opened a can of dog food for the bowl")
    return open
end

-- Dog food she may put in a bowl: what the dog mod counts as trough food (dog food, kibble, animal feed), never
-- food for people and never his.
local function bowlFood(npc)
    local CD = CompanionDogs
    local list = itemsOf(npc, function(i)
        return CD.isTroughFood(i) and not (CD.isBadDogFood and CD.isBadDogFood(i))
    end)
    for _, i in ipairs(list) do   -- dog food first, animal feed if that is all she has
        if i:getFullType():lower():find("dog") then return i end
    end
    if list[1] then return list[1] end
    if canOpener(npc) then
        return itemsOf(npc, function(i) return i:getFullType() == "Base.Dogfood" end)[1]
    end
end

-- What an animal eats from a hand (his animal menu's rule), of what she carries: animal feed of his is for this;
-- his food for people stays his.
local function handFood(npc, animal)
    local wants = animal:getEatTypePossibleFromHand()
    if not wants then return nil end
    for _, item in ipairs(itemsOf(npc, function(i)
        if i:isAnimalFeed() then return true end
        return instanceof(i, "Food") and (i:getFoodType() == "Fruits" or i:getFoodType() == "Vegetables")
            and i:getHungerChange() < 0 and not i:isRotten() and not i:isSpice()
    end)) do
        local kind = item:isAnimalFeed() and item:getAnimalFeedType() or item:getFullType()
        local kind2 = instanceof(item, "Food") and item:getFoodType() or nil
        if wants:contains(kind) or (kind2 and wants:contains(kind2)) then return item end
    end
    return nil
end

local function waterItem(npc)
    local list = fluidList(npc, "getAllWaterFluidSources", true)
    for i = 0, list:size() - 1 do
        local item = list:get(i)
        if not item:getFluidContainer():isEmpty() then return item end
    end
    return nil
end

-- Of what she carries that takes this milk (the game's own list), the one with the most room: a bucket before the
-- bottle she just emptied watering them (2026-11-25: 1 litre into a bottle, the bucket left empty).
local function milkBucket(npc, animal)
    local list = fluidList(npc, "getAvailableFluidContainer", animal:getData():getBreed():getMilkType())
    local best, bestRoom
    for i = 0, (list and list:size() or 0) - 1 do
        local item = list:get(i)
        local fc = item:getFluidContainer()
        local room = fc and (fc:getCapacity() - fc:getAmount()) or 0
        if room > 0.05 and (not bestRoom or room > bestRoom) then best, bestRoom = item, room end
    end
    return best
end

local function shears(npc)
    local list = npc:getInventory():getAllTagRecurse(ItemTag.SHEAR, ArrayList.new())
    for i = 0, list:size() - 1 do
        local s = list:get(i)
        if not (instanceof(s, "DrainableComboItem") and s:getCurrentUsesFloat() <= 0) then return s end
    end
    return nil
end

-- The wool the game drops on the ground as she shears (IsoAnimal.shearAnimal): into her things up to her carry
-- limit (her own pickups stop there, as looting's do); how many she took, and how many she left lying.
local function gatherWool(npc)
    local got, left = 0, 0
    local here = npc:getCurrentSquare()
    if not here then return 0 end
    for dx = -2, 2 do
        for dy = -2, 2 do
            local sq = getCell():getGridSquare(here:getX() + dx, here:getY() + dy, here:getZ())
            local list = sq and sq:getWorldObjects()
            for i = (list and list:size() or 0) - 1, 0, -1 do
                local wo = list:get(i)
                local item = wo and wo:getItem()
                local fits = item and npc:getInventory():getCapacityWeight() + item:getUnequippedWeight() <= npc:getMaxWeight()
                if item and item:getType():find("Wool", 1, true) and not fits then left = left + 1 end
                if item and item:getType():find("Wool", 1, true) and fits then
                    sq:transmitRemoveItemFromSquare(wo)
                    wo:removeFromWorld()
                    wo:removeFromSquare()
                    item:setWorldItem(nil)
                    npc:getInventory():AddItem(item)
                    got = got + 1
                end
            end
        end
    end
    return got, left
end

-- His dog's wounds and sickness (2026-12-11: she saw to the dog's bowls but left his wound alone): the Companion
-- Dogs mod's own vet care. That mod's treat and medicate commands take only the owner, so she does what they do
-- (CD.vetApplyTreatment, CD.vetApplyMedicine) with her own bandage or medicine; he hears it from the mod as he would
-- from his own care. Global LLMNPC_DogVet: character packs use it to notice a hurt dog.
LLMNPC_DogVet = LLMNPC_DogVet or {}
local DV = LLMNPC_DogVet

function DV.enabled()
    local CD = CompanionDogs
    return CD and CD.isDog and CD.isCompanion and CD.vetCareEnabled and CD.vetCareEnabled() and ISCDTreatDog ~= nil
end

-- His companion dogs in the job's area.
function DV.dogsNear(c)
    local out = {}
    if not DV.enabled() then return out end
    forSquares(c, function(sq)
            local list = sq and sq:getAnimals()
            for i = 0, (list and list:size() or 0) - 1 do
                local a = list:get(i)
                if a and CompanionDogs.isDog(a) and CompanionDogs.isCompanion(a) and not a:isDead() and a:isExistInTheWorld() then
                    out[#out + 1] = a
                end
            end
    end)
    return out
end

-- The dog mod's extra health rows that name something wrong (2026-12-28). A row it marks good is no trouble (the
-- cover a dewormer dose leaves for days), and the hours left in brackets are dropped: with them a well dog read as
-- hurt, and each passing hour as a new hurt.
local function vetRows(info)
    local out = {}
    for _, row in ipairs(info and info.extras or {}) do
        if row.text and row.text ~= "" and not row.good then
            local text = tostring(row.text):gsub("%s*%b()%s*$", "")
            out[#out + 1] = text
        end
    end
    return out
end

-- What is wrong with the dog, in the mod's own words ("Open cut (front paw): bleeding; dress it"), or nil when well.
function DV.describe(dog, npc)
    if not DV.enabled() or not CompanionDogs.vetInfo then return nil end
    local ok, info = pcall(CompanionDogs.vetInfo, dog, npc)
    if not ok or not info then return nil end
    local parts = {}
    if info.title then
        local t = info.title
        if info.symptom then t = t .. ": " .. info.symptom end
        if info.todo then t = t .. "; what helps: " .. info.todo end
        parts[#parts + 1] = t
    end
    for _, text in ipairs(vetRows(info)) do parts[#parts + 1] = text end
    if #parts == 0 then return nil end
    return table.concat(parts, "; ")
end

-- Something wrong that still wants care: not a clean dressed cut that only has to heal.
function DV.needsCare(dog, npc)
    local text = DV.describe(dog, npc)
    if not text then return nil end
    local d = CompanionDogs.data(dog)
    local ok, info = pcall(CompanionDogs.vetInfo, dog, npc)
    local extras = ok and #vetRows(info) or 0
    if d.vetKind == "cut" and (d.vetDress or 0) >= 1 and (d.vetStage or 0) == 0 and d.vetBroken == nil and extras == 0 then
        return nil
    end
    return text
end

-- Each thing wrong with the dog, as short keys ("cut-open", "infected", "Heartworm disease"): a new one is news.
function DV.problems(dog, npc)
    local out = {}
    if not DV.enabled() then return out end
    local d = CompanionDogs.data(dog)
    if d.vetKind == "cut" and (d.vetDress or 0) == 0 then out[#out + 1] = "cut-open" end
    if d.vetKind == "sprain" then out[#out + 1] = "sprain" end
    if d.vetBroken ~= nil then out[#out + 1] = "fracture" end
    if (d.vetStage or 0) >= 1 then out[#out + 1] = "infected" end
    local ok, info = pcall(CompanionDogs.vetInfo, dog, npc)
    for _, text in ipairs(ok and vetRows(info) or {}) do out[#out + 1] = text end
    return out
end

-- An open cut with no dressing on it.
function DV.needsDressing(dog)
    if not DV.enabled() then return false end
    local d = CompanionDogs.data(dog)
    return d.vetKind == "cut" and (d.vetDress or 0) == 0
end

-- Her bandage for the dog (a sterile one first, then the cleanest), never his.
function DV.bandage(npc)
    local best
    for _, i in ipairs(itemsOf(npc, function(i) return i:isCanBandage() end)) do
        if not best or (i:isAlcoholic() and not best:isAlcoholic())
                or (i:isAlcoholic() == best:isAlcoholic() and i:getBandagePower() > best:getBandagePower()) then
            best = i
        end
    end
    return best
end

function DV.disinfectant(npc)
    return itemsOf(npc, function(i) return CompanionDogs.isDisinfectant(i) end)[1]
end

-- Medicine of hers that treats what the dog has (not a dose for a well dog: that waits until he asks).
function DV.medicine(npc, dog)
    if not DV.describe(dog, npc) then return nil end
    for _, i in ipairs(itemsOf(npc, function(i) return true end)) do
        local ft = i:getFullType()
        local def = CompanionDogs.vetMedicineDef(ft)
        if def and not def.prophylactic and CompanionDogs.vetMedicineApplies(dog, ft) then return i end
    end
    return nil
end

-- What a dose takes from the item, as the mod's own medicate does.
local function useUpMedical(item)
    local fc = item.getFluidContainer and item:getFluidContainer()
    if fc then
        fc:removeFluid(0.15, false)
        return
    end
    if instanceof(item, "Food") then pcall(function() item:setHungChange(0) end) end
    if instanceof(item, "DrainableComboItem") or instanceof(item, "Food") then
        item:UseAndSync()
    else
        local box = item:getContainer()
        if box then box:Remove(item) end
    end
end

if ISCDTreatDog and ISCDMedicateDog then
    LLMNPC_DogDress = ISCDTreatDog:derive("LLMNPC_DogDress")
    function LLMNPC_DogDress:doEffect()
        if self.cdDone then return end
        self.cdDone = true
        self.animal:getBehavior():setBlockMovement(false)
        local inv = self.character:getInventory()
        local b = self.bandage
        if not inv:containsRecursive(b) then return end
        local dis = self.disinfect and inv:containsRecursive(self.disinfect) and self.disinfect or nil
        local dirty = b:getBandagePower() < 1
        local sterile = not dirty and (b:isAlcoholic() or dis ~= nil)
        local owner = LLMNPC_Base.player()
        local ok, why = CompanionDogs.vetApplyTreatment(self.animal, owner, sterile, dirty, b:getReplaceOnUseFullType() or b:getFullType())
        if not ok then
            print("[LLMNPC] work: the dog's wound would not take the dressing: " .. tostring(why))
            return
        end
        local box = b:getContainer() or inv
        box:Remove(b)
        if sterile and dis and not b:isAlcoholic() then useUpMedical(dis) end
        if self.unit then self.unit.done = true end
    end

    LLMNPC_DogMedicate = ISCDMedicateDog:derive("LLMNPC_DogMedicate")
    function LLMNPC_DogMedicate:doEffect()
        if self.cdDone then return end
        self.cdDone = true
        self.animal:getBehavior():setBlockMovement(false)
        if not self.character:getInventory():containsRecursive(self.item) then return end
        local CD = CompanionDogs
        local owner = LLMNPC_Base.player()
        local ok, key = CD.vetApplyMedicine(self.animal, self.item, owner)
        local info = { id = self.animal:getOnlineID(), name = CD.data(self.animal).name, breed = CD.getBreed(self.animal) }
        if key then pcall(CD.notifyOwner, owner, key, info) end
        if not ok then return end
        useUpMedical(self.item)
        if self.unit then self.unit.done = true end
    end
end

AnimalKind = { noun = "animal jobs" }
LLMNPC_BadHutch = LLMNPC_BadHutch or setmetatable({}, { __mode = "k" })   -- hutches whose nest count throws
AnimalKind.release = function(c) letGo(c) end   -- after a look for work (Work.pending): the animal it picked is let go

local ANIMAL_TASKS = { "eggs", "water", "feed", "milk", "shear" }   -- "all", in this order; pet only when asked

function AnimalKind.start(c, npc)
    c.tiles = math.max(3, math.min(20, c.extra or 10))
    -- "<task>:<which animals>": all, water, feed, eggs, milk, shear or pet; which: words from their kind ("cow")
    local task, words = tostring(c.arg or ""):match("^(%a*):?(.*)$")
    local tasks = { water = true, feed = true, eggs = true, milk = true, shear = true, pet = true, treat = true, clean = true }
    c.task = tasks[task] and task or "all"
    c.which = words or ""
    -- "which: trough" is the trough, not a kind of animal (2026-11-26: "fill the trough" found no animals).
    if c.which:lower():find("trough") then c.which = "" end
    c.counts = { water = 0, feed = 0, eggs = 0, milk = 0, shear = 0, pet = 0, trough = 0, troughfeed = 0, bowlwater = 0, bowlfood = 0,
        dogdress = 0, dogmed = 0, hutchnest = 0, hutchfloor = 0 }
    c.held = {}
    local troughs = (c.task == "all" or c.task == "water" or c.task == "feed") and #troughsNear(c) > 0
    local bowls = (c.task == "all" or c.task == "water" or c.task == "feed") and #dogBowlsNear(c) > 0
    local dogs = (c.task == "all" or c.task == "treat") and #LLMNPC_DogVet.dogsNear(c) > 0
    if c.task == "treat" and not dogs then return "his dog is not near you" end
    if #animalsNear(c) == 0 and not troughs and not bowls and not dogs and (c.task ~= "eggs" and c.task ~= "all" and c.task ~= "clean" or #hutchesNear(c) == 0) then
        return "there are no farm animals near you" .. (c.which ~= "" and (" (" .. c.which .. ")") or "")
    end
    c.wanted = 99
    c.countsItself = true
    return nil
end

local function animalSummary(c)
    local words = { eggs = "took eggs from %d nest%s", water = "watered %d animal%s", feed = "fed %d animal%s",
        milk = "milked %d animal%s", shear = "sheared %d animal%s", pet = "petted %d animal%s",
        trough = "filled %d trough%s with water", troughfeed = "put animal feed in %d trough%s",
        bowlwater = "filled %d dog bowl%s with water", bowlfood = "put food in %d dog bowl%s",
        dogdress = "dressed %d wound%s on his dog", dogmed = "gave his dog %d dose%s of medicine",
        hutchnest = "cleaned the nest boxes of %d coop%s", hutchfloor = "cleaned %d coop floor%s" }
    local parts = {}
    for _, k in ipairs({ "dogdress", "dogmed", "hutchnest", "hutchfloor", "eggs", "trough", "troughfeed", "bowlwater", "bowlfood", "water", "feed", "milk", "shear", "pet" }) do
        local n = c.counts[k]
        if n > 0 then parts[#parts + 1] = string.format(words[k], n, n == 1 and "" or "s") end
    end
    if (c.wool or 0) > 0 then parts[#parts + 1] = "picked up " .. c.wool .. " raw wool" end
    if (c.woolLeft or 0) > 0 then parts[#parts + 1] = "left " .. c.woolLeft .. " raw wool on the ground (too much to carry)" end
    return table.concat(parts, "; ")
end

function wants(c, task)
    return c.task == task or (c.task == "all" and task ~= "pet")
end

function letGo(c)
    for a in pairs(c.held) do pcall(function() a:getBehavior():setBlockMovement(false) end) end
    c.held = {}
end

function animalUnit(c, a, task, extra)
    local sq = a:getSquare()
    if not sq then return nil end
    local stands = standsAround(sq, true)
    if stands == "" then return nil end
    a:getBehavior():setBlockMovement(true)   -- held still for her, as his menu does
    c.held[a] = true
    local u = { o = a, animal = a, sq = sq, task = task, stands = stands, lacks = {} }
    for k, v in pairs(extra or {}) do u[k] = v end
    return u
end

function AnimalKind.next(c, npc)
    c.summary = animalSummary(c)
    letGo(c)
    if not npc:isEnduranceSufficientForAction() then return nil, "you are too worn out to keep at it" end
    local lacks = {}
    -- His dog first: a wound bleeds (2026-12-11).
    if wants(c, "treat") then
        for _, dog in ipairs(LLMNPC_DogVet.dogsNear(c)) do
            if not c.skip[dog] then
                if LLMNPC_DogVet.needsDressing(dog) then
                    local b = LLMNPC_DogVet.bandage(npc)
                    if b then
                        local u = animalUnit(c, dog, "dogdress", { item = b, disinfect = LLMNPC_DogVet.disinfectant(npc) })
                        if u then return u end
                    end
                    lacks.dogdress = true
                end
                local med = LLMNPC_DogVet.medicine(npc, dog)
                if med then
                    local u = animalUnit(c, dog, "dogmed", { item = med })
                    if u then return u end
                end
                if not LLMNPC_DogVet.needsDressing(dog) and not med and LLMNPC_DogVet.needsCare(dog, npc) then
                    lacks.dogother = LLMNPC_DogVet.needsCare(dog, npc)
                end
            end
        end
    end
    -- Eggs in the hutch nests.
    if wants(c, "eggs") then
        for _, h in ipairs(hutchesNear(c)) do
            -- A hutch without its definition throws (and the game prints the trace even when caught): tried once.
            local okMax, maxNest = false, 0
            if not LLMNPC_BadHutch[h] then
                okMax, maxNest = pcall(function() return h:getMaxNestBox() end)
                if not okMax then LLMNPC_BadHutch[h] = true end
            end
            for i = 0, (okMax and type(maxNest) == "number" and maxNest or 0) - 1 do
                local nest = h:getNestBox(i)
                local entry = h:getEntrySq()
                if nest and nest:getEggsNb() > 0 and entry and not c.skip[nest] then
                    local stands = standsAround(entry, true)
                    stands = entry:getX() .. "," .. entry:getY() .. "," .. entry:getZ() .. (stands ~= "" and (";" .. stands) or "")
                    return { o = nest, nest = nest, hutch = h, task = "eggs", stands = stands, lacks = {} }
                end
            end
        end
    end
    -- A dirty hutch makes the animals in it sick and keeps them from getting better (the game: floor or nests over 20 dirt
    -- hurt them, over 40 they stop healing; 2026-12-11: farm animals have no other treatment). The nests take
    -- nothing; the floor takes water (bleach cleans faster, a mop is used if she has one).
    if wants(c, "clean") then
        for _, h in ipairs(hutchesNear(c)) do
            local entry = h:getEntrySq()
            if entry and not c.skip[h] then
                local stands = standsAround(entry, true)
                stands = entry:getX() .. "," .. entry:getY() .. "," .. entry:getZ() .. (stands ~= "" and (";" .. stands) or "")
                if h:getNestBoxDirt() > 20 then
                    return { o = h, hutch = h, task = "hutchnest", stands = stands, before = h:getNestBoxDirt(), lacks = {} }
                end
                if h:getHutchDirt() > 20 then
                    local w = waterItem(npc)
                    if w then return { o = h, hutch = h, task = "hutchfloor", item = w, stands = stands, before = h:getHutchDirt(), lacks = {} } end
                    lacks.hutchfloor = true
                end
            end
        end
    end
    local bowlUnit = nil
    -- His dog's bowls (first, so the nearer of a bowl and a trough is done first): one with water topped up when under half, one with food when under a third; an empty one gets
    -- water unless another bowl nearby already holds water (then food).
    if wants(c, "water") or wants(c, "feed") then
        local bowls = dogBowlsNear(c)
        local wetBowl = false
        for _, b in ipairs(bowls) do if (b.item:getModData().cdWater or 0) > 0 then wetBowl = true end end
        for _, b in ipairs(bowls) do
            if not c.skip[b.item] then
                local md = b.item:getModData()
                local food, water = md.cdFoodMeals or 0, md.cdWater or 0
                local wantWater = water > 0 and water < CompanionDogs.DISH_MAX_WATER * 0.5 or (food == 0 and water == 0 and not wetBowl)
                local wantFood = food > 0 and food < CompanionDogs.DISH_MAX_MEALS / 3 or (food == 0 and water == 0 and wetBowl)
                local stands = standsAround(b.sq, true)
                if wantWater and wants(c, "water") and stands ~= "" then
                    local w = nil
                    local list = fluidList(npc, "getAllWaterFluidSources", true)
                    for i = 0, list:size() - 1 do
                        local it = list:get(i)
                        if not w then w = it end
                    end
                    if w and not bowlUnit then bowlUnit = { o = b.item, bowl = b, task = "bowlwater", item = w, stands = stands, before = water, lacks = {} } end
                    lacks.bowlwater = true
                end
                if wantFood and wants(c, "feed") and stands ~= "" then
                    local f = bowlFood(npc)
                    if f and not bowlUnit then bowlUnit = { o = b.item, bowl = b, task = "bowlfood", item = f, stands = stands, before = food, lacks = {} } end
                    lacks.bowlfood = true
                end
            end
        end
    end
    -- Troughs: water up, animal feed in.
    if wants(c, "water") or wants(c, "feed") then
        -- "all" with feed in hand: an empty trough gets the feed when another one nearby already holds water (a
        -- trough holds one or the other; 2026-11-26 both got water and the feed had nowhere to go).
        local troughs = troughsNear(c)
        local wet = false
        for _, t in ipairs(troughs) do if (troughWater(t.iso) or 0) > 0 then wet = true end end
        local feedFirst = c.task == "all" and wet and itemsOf(npc, function(i) return i:isAnimalFeed() end)[1] ~= nil
        for _, t in ipairs(troughs) do
            if not c.skip[t.iso] then
                local sq = t.iso:getSquare()
                local stands = sq and standsAround(sq, true) or ""
                local water = troughWaterItem(npc, t.iso)
                local have, room = troughWater(t.iso)
                local dry = (have or 0) == 0 and feedFirst
                if wants(c, "water") and have and room > 0 and have < room * 0.5 and water and stands ~= "" and not dry then
                    return nearer(npc, bowlUnit, { o = t.iso, trough = t, task = "trough", water = water, stands = stands, lacks = {} })
                end
                if wants(c, "water") and have and room > 0 and have < room * 0.5 and not water then lacks.trough = true end
                local feed = itemsOf(npc, function(i) return i:isAnimalFeed() end)[1]
                local box = t.iso:getContainer()
                if wants(c, "feed") and not feed and box and box:getItems():isEmpty() then lacks.troughfeed = true end
                if c.task == "feed" and feed and not box then lacks.troughwet = true end
                if wants(c, "feed") and feed and box and box:getItems():isEmpty() and stands ~= "" then
                    return nearer(npc, bowlUnit, { o = t.iso, trough = t, task = "troughfeed", feed = feed, stands = stands, lacks = {} })
                end
            end
        end
    end
    if bowlUnit then return bowlUnit end
    -- The animals themselves, nearest first.
    local list = animalsNear(c)
    table.sort(list, function(a, b) return npc:DistToSquared(a) < npc:DistToSquared(b) end)
    for _, a in ipairs(list) do
        if not c.skip[a] then
            local stats = a:getStats()
            if wants(c, "water") and stats:get(CharacterStat.THIRST) >= 0.1 then
                local w = waterItem(npc)
                if w then return animalUnit(c, a, "water", { item = w }) end
                lacks.water = true
            end
            if wants(c, "feed") and stats:get(CharacterStat.HUNGER) >= 0.1 then
                local f = handFood(npc, a)
                if f then return animalUnit(c, a, "feed", { item = f }) end
                lacks.feed = true
            end
            if wants(c, "milk") and a:canBeMilked() and a:getData():getMilkQuantity() > 0.1 then
                local b = milkBucket(npc, a)
                if b then return animalUnit(c, a, "milk", { item = b }) end
                lacks.milk = true
            end
            if wants(c, "shear") and a:canBeSheared() and a:getData():getWoolQuantity() > 1 then
                local s = shears(npc)
                if s then return animalUnit(c, a, "shear", { item = s }) end
                lacks.shear = true
            end
            if wants(c, "pet") and a:canBePet() and not c.skip["pet" .. tostring(a:getAnimalID())] then
                return animalUnit(c, a, "pet")
            end
        end
    end
    -- Nothing left to do: what stopped her, if anything did.
    local why = {}
    if lacks.hutchfloor then why[#why + 1] = "a coop floor is dirty (it makes the animals sick) but you carry no water to clean it" end
    if lacks.dogdress then why[#why + 1] = "his dog has an open wound but you carry no bandage" end
    if lacks.dogother then why[#why + 1] = "his dog: " .. lacks.dogother .. " (you carry nothing that treats it)" end
    if lacks.trough then why[#why + 1] = "a trough is low on water but you carry no plain water for it (soda or juice will not go in)" end
    if lacks.troughfeed then why[#why + 1] = "a trough is empty but you carry no animal feed" end
    if lacks.troughwet then why[#why + 1] = "the troughs hold water, and feed goes only into a trough without water" end
    if lacks.bowlwater then why[#why + 1] = "the dog's bowl needs water but you carry none" end
    if lacks.bowlfood then why[#why + 1] = "the dog's bowl needs food but you carry no dog food or animal feed" end
    if lacks.water then why[#why + 1] = "some are thirsty but you carry no water" end
    if lacks.feed then why[#why + 1] = "some are hungry but you carry nothing they eat from a hand" end
    if lacks.milk then why[#why + 1] = "some could be milked but you carry no empty bucket or pail" end
    if lacks.shear then why[#why + 1] = "some could be sheared but you carry no shears" end
    local total = 0
    for _, n in pairs(c.counts) do total = total + n end
    if total == 0 and #why == 0 then
        if c.failed == "trough" then return nil, "the water or feed would not go into the trough" end
        if c.failed == "eggs" then return nil, "you could not get at the eggs in the hutch" end
        if c.failed == "bowl" then return nil, "the food or water would not go into the dog's bowl" end
        if c.failed then return nil, "the animals would not let you (they pulled away; petting them first helps them trust you)" end
        return nil, "the animals need nothing now"
    end
    return nil, table.concat(why, "; ")
end

function AnimalKind.action(c, npc, u)
    if u.task == "eggs" then
        equip(npc, nil, nil)
        npc:setPrimaryHandItem(nil)
        npc:setSecondaryHandItem(nil)
        u.before = u.nest:getEggsNb()
        return ISHutchGrabEgg:new(npc, u.nest, u.hutch)
    end
    if u.task == "hutchnest" then
        equip(npc, nil, nil)
        return ISHutchCleanNest:new(npc, u.hutch, nil)
    end
    if u.task == "hutchfloor" then
        if not npc:getInventory():containsRecursive(u.item) then return nil, "no" end
        local mop = itemsOf(npc, function(i) return i:hasTag(ItemTag.CLEAN_STAINS) and not i:isBroken() end)[1]
        local bleach = npc:getInventory():getFirstCleaningFluidSources()
        equip(npc, mop, nil)
        return ISHutchCleanFloor:new(npc, u.hutch, u.item, mop, bleach)
    end
    if u.task == "trough" then
        if not npc:getInventory():containsRecursive(u.water) then return nil, "no" end
        toHand(npc, u.water)
        equip(npc, u.water, nil)
        local have, room = troughWater(u.o)
        local from = u.water:getFluidContainer()
        if not have or not from then return nil, "no" end
        local amount = math.min(from:getAmount(), room - have)
        if amount <= 0 then return nil, "no" end
        u.before = have
        local src, dst = ISFluidContainer:new(from), ISFluidContainer:new(u.o:getFluidContainer())
        return ISFluidTransferAction:new(npc, src, from, dst, u.o:getFluidContainer(), amount)
    end
    if u.task == "bowlwater" or u.task == "bowlfood" then
        if not npc:getInventory():containsRecursive(u.item) then return nil, "no" end
        if u.task == "bowlfood" and u.item:getFullType() == "Base.Dogfood" then
            u.item = openDogCan(npc, u.item)
            if not u.item then return nil, "no" end
        end
        local sq = u.bowl.sq
        npc:faceLocation(sq:getX(), sq:getY())
        if u.task == "bowlwater" then
            return ISCDFillDish:new(npc, sq:getX(), sq:getY(), sq:getZ(), u.item, "dishaddwater", "waterId", u.o:getID())
        end
        return ISCDFillDish:new(npc, sq:getX(), sq:getY(), sq:getZ(), u.item, "dishaddfood", "foodId", u.o:getID())
    end
    if u.task == "troughfeed" then
        if not npc:getInventory():containsRecursive(u.feed) then return nil, "no" end
        return transfer(npc, u.feed, u.feed:getContainer(), u.o:getContainer())
    end
    local a = u.animal
    if not a or a:isDead() or not a:isExistInTheWorld() then return nil, "no" end
    if u.item and not npc:getInventory():containsRecursive(u.item) then return nil, "no" end
    if u.task == "dogdress" or u.task == "dogmed" then
        npc:faceThisObject(a)
        local act = u.task == "dogdress" and LLMNPC_DogDress:new(npc, a, u.item, u.disinfect, "vettreat")
            or LLMNPC_DogMedicate:new(npc, a, u.item)
        act.unit = u
        return act
    end
    if u.item then toHand(npc, u.item) end
    npc:faceThisObject(a)
    local stats = a:getStats()
    if u.task == "water" then
        u.before = stats:get(CharacterStat.THIRST)
        equip(npc, u.item, nil)
        return ISGiveWaterToAnimal:new(npc, a, u.item)
    elseif u.task == "feed" then
        u.before = stats:get(CharacterStat.HUNGER)
        return ISFeedAnimalFromHand:new(npc, a, u.item)
    elseif u.task == "milk" then
        u.before = a:getData():getMilkQuantity()
        return ISMilkAnimal:new(npc, a, u.item, true, false)
    elseif u.task == "shear" then
        u.before = a:getData():getWoolQuantity()
        equip(npc, u.item, nil)
        return ISShearAnimal:new(npc, a, u.item)
    end
    return ISPetAnimal:new(npc, a)
end

function AnimalKind.check(c, npc, u)
    local ok
    if u.task == "eggs" then ok = u.nest:getEggsNb() < (u.before or 0)
    elseif u.task == "trough" then ok = (troughWater(u.o) or 0) > (u.before or 0)
    elseif u.task == "troughfeed" then ok = not u.o:getContainer():getItems():isEmpty()
    elseif u.task == "bowlwater" then ok = (u.o:getModData().cdWater or 0) > (u.before or 0)
    elseif u.task == "bowlfood" then ok = (u.o:getModData().cdFoodMeals or 0) > (u.before or 0)
    elseif u.task == "water" then ok = u.animal:getStats():get(CharacterStat.THIRST) < (u.before or 1)
    elseif u.task == "feed" then ok = u.animal:getStats():get(CharacterStat.HUNGER) < (u.before or 1)
    elseif u.task == "dogdress" or u.task == "dogmed" then ok = u.done == true
    elseif u.task == "hutchnest" then ok = u.hutch:getNestBoxDirt() < (u.before or 0)
    elseif u.task == "hutchfloor" then ok = u.hutch:getHutchDirt() < (u.before or 0)
    elseif u.task == "milk" then ok = u.animal:getData():getMilkQuantity() < (u.before or 0)
    elseif u.task == "shear" then
        local wool, left = gatherWool(npc)
        c.wool = (c.wool or 0) + wool
        c.woolLeft = math.max(c.woolLeft or 0, left)
        ok = wool > 0 or left > 0 or u.animal:getData():getWoolQuantity() < (u.before or 0)
    else ok = true end
    if u.animal then pcall(function() u.animal:getBehavior():setBlockMovement(false) end) end
    c.held[u.animal or 0] = nil
    if not ok then
        c.failed = (u.task == "trough" or u.task == "troughfeed") and "trough" or (u.task == "eggs" and "eggs")
            or ((u.task == "bowlwater" or u.task == "bowlfood") and "bowl") or "animal"
        if u.task == "bowlwater" or u.task == "bowlfood" then c.skip[u.o] = true end
        if u.task == "dogdress" or u.task == "dogmed" then c.skip[u.animal] = true end   -- not again this round
        if u.task == "hutchnest" or u.task == "hutchfloor" then c.skip[u.o] = true end
    end
    if ok then
        c.counts[u.task] = c.counts[u.task] + 1
        c.done = c.done + 1
        if u.task == "pet" then c.skip["pet" .. tostring(u.animal:getAnimalID())] = true end
        if u.task == "dogmed" then c.skip[u.animal] = true end   -- one dose a round; the next round sees what is left
        if u.task == "hutchfloor" or u.task == "hutchnest" then c.skip[u.o] = (u.task == "hutchfloor") or nil end
        if u.task == "milk" or u.task == "shear" or u.task == "trough" or u.task == "troughfeed" or u.task == "eggs"
                or u.task == "bowlwater" or u.task == "bowlfood" then
            c.skip[u.o] = true
        end
        c.summary = animalSummary(c)
        tell("working", c.summary)
    end
    return ok
end
end)

-- ---------------------------------------------------------------- herding
-- (2026-11-25, job list: animal care, then herding) With the game's own actions, as his animal menu runs them:
-- a rope on an animal (ISAttachAnimalToPlayer; one rope she carries for each animal she leads, the rope stays in her
-- things), tied to a tree or a post (ISAttachAnimalToTree; the rope stays on the tree until she unties it), untied
-- onto her rope again, let go; animals too small for a rope (hens, rabbits) she carries in her arms (ISPickupAnimal)
-- and puts down (ISUnequipAction drops a held animal). The pen is the nearest animal zone he marked. A led animal
-- walks after her only every few seconds and the rope comes off at 15 tiles, so to a pen she goes in short legs and
-- waits at the end of each for them to catch up.
local shortName, squareStands, HerdKind   -- made in the block below (Kahlua: keeps the main chunk under 200 locals)
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local HERD_LEG_TILES = 6          -- the longest walk before she waits for the animals she leads
local HERD_CLOSE_TILES = 4        -- led animals this near count as caught up
local HERD_PEN_TILES = 60         -- the pen she uses is at most this far

LLMNPC_HerdWait = ISBaseTimedAction:derive("LLMNPC_HerdWait")

local function ledAnimals(npc)
    local out, list = {}, npc:getAttachedAnimals()
    for i = 0, (list and list:size() or 0) - 1 do out[#out + 1] = list:get(i) end
    return out
end

local function caughtUp(npc)
    for _, a in ipairs(ledAnimals(npc)) do
        if a:DistTo(npc) > HERD_CLOSE_TILES then return false end
    end
    return true
end

function LLMNPC_HerdWait:isValid() return true end
function LLMNPC_HerdWait:waitToStart() return false end
function LLMNPC_HerdWait:update()
    if caughtUp(self.character) then self:forceComplete() end
end
function LLMNPC_HerdWait:start() end
function LLMNPC_HerdWait:stop() ISBaseTimedAction.stop(self) end
function LLMNPC_HerdWait:perform() ISBaseTimedAction.perform(self) end
function LLMNPC_HerdWait:new(character)
    local o = ISBaseTimedAction.new(self, character)
    o.maxTime = 400
    o.stopOnWalk = false
    o.stopOnRun = false
    return o
end

local function isRope(item) return item:getFullType() == "Base.Rope" end

-- A short pause where she stands (a carcass to appear after a kill).
LLMNPC_BodyWait = ISBaseTimedAction:derive("LLMNPC_BodyWait")
function LLMNPC_BodyWait:isValid() return true end
function LLMNPC_BodyWait:waitToStart() return false end
function LLMNPC_BodyWait:update() end
function LLMNPC_BodyWait:start() end
function LLMNPC_BodyWait:stop() ISBaseTimedAction.stop(self) end
function LLMNPC_BodyWait:perform() ISBaseTimedAction.perform(self) end
function LLMNPC_BodyWait:new(character)
    local o = ISBaseTimedAction.new(self, character)
    o.maxTime = 90
    o.stopOnWalk = false
    o.stopOnRun = false
    return o
end

local function inPen(x, y, z)
    return DesignationZoneAnimal.getZone(math.floor(x), math.floor(y), math.floor(z)) ~= nil
end

-- The game's own type names, in words her brain and he read easily (2026-11-26: "carried the rabdoe into the pen").
local ANIMAL_WORDS = { rabdoe = "rabbit (doe)", rabbuck = "rabbit (buck)", rabkitten = "young rabbit",
    turkeyhen = "turkey hen", turkeypoult = "turkey poult", gobblers = "turkey (gobbler)", cowcalf = "calf",
    mousefemale = "mouse (female)", mousepups = "young mice", ratfemale = "rat (female)", ratbaby = "young rat",
    raccoonboar = "raccoon (male)", raccoonsow = "raccoon (female)", raccoonkit = "young raccoon",
    buck = "deer (buck)", doe = "deer (doe)", fawn = "fawn", boar = "boar (male pig)", sow = "sow (pig)" }
function shortName(a)
    local t = tostring(a:getAnimalType() or "animal")
    return ANIMAL_WORDS[t] or t
end

-- The nearest animal zone he marked (within HERD_PEN_TILES), and a free square in it near its middle.
local function penNear(npc)
    local zones = DesignationZoneAnimal.getAllZones()
    local best, bestD
    local hx, hy, hz = npc:getX(), npc:getY(), math.floor(npc:getZ())
    for i = 0, (zones and zones:size() or 0) - 1 do
        local z = zones:get(i)
        if z:getZ() == hz then
            local cx = math.max(z:getX(), math.min(z:getX() + z:getW() - 1, hx))
            local cy = math.max(z:getY(), math.min(z:getY() + z:getH() - 1, hy))
            local d = math.sqrt((cx - hx) ^ 2 + (cy - hy) ^ 2)
            if d <= HERD_PEN_TILES and (not bestD or d < bestD) then best, bestD = z, d end
        end
    end
    if not best then return nil end
    local mx, my = best:getX() + math.floor(best:getW() / 2), best:getY() + math.floor(best:getH() / 2)
    for r = 0, math.max(best:getW(), best:getH()) do
        for dx = -r, r do
            for dy = -r, r do
                if math.max(math.abs(dx), math.abs(dy)) == r then
                    local sq = getCell():getGridSquare(mx + dx, my + dy, hz)
                    if sq and sq:isFree(false) and not sq:getTree() and inPen(sq:getX(), sq:getY(), hz) then
                        return best, sq
                    end
                end
            end
        end
    end
    return nil
end

function squareStands(sq)
    local around = standsAround(sq, true)
    return sq:getX() .. "," .. sq:getY() .. "," .. sq:getZ() .. (around ~= "" and (";" .. around) or "")
end

-- The next stop on the way to the goal square: the goal itself when it is near, else a free square about
-- HERD_LEG_TILES along the straight line to it.
local function legToward(npc, goal)
    local hx, hy, z = npc:getX(), npc:getY(), goal:getZ()
    local gx, gy = goal:getX() + 0.5, goal:getY() + 0.5
    local d = math.sqrt((gx - hx) ^ 2 + (gy - hy) ^ 2)
    if d <= HERD_LEG_TILES + 1 then return squareStands(goal), true end
    local px, py = math.floor(hx + (gx - hx) * HERD_LEG_TILES / d), math.floor(hy + (gy - hy) * HERD_LEG_TILES / d)
    for r = 0, 2 do
        for dx = -r, r do
            for dy = -r, r do
                local sq = getCell():getGridSquare(px + dx, py + dy, z)
                if sq and sq:isFree(false) and not sq:getTree() then return sq:getX() .. "," .. sq:getY() .. "," .. z, false end
            end
        end
    end
    return squareStands(goal), true
end

-- The nearest tree or post to tie to (a tile the game lets animals be tied to), within tiles of her.
local function tiePoint(npc, tiles)
    local here = npc:getCurrentSquare()
    if not here then return nil end
    local best, bestD
    for dx = -tiles, tiles do
        for dy = -tiles, tiles do
            local sq = getCell():getGridSquare(here:getX() + dx, here:getY() + dy, here:getZ())
            local objects = sq and sq:getObjects()
            for i = 0, (objects and objects:size() or 0) - 1 do
                local o = objects:get(i)
                local props = o:getProperties()
                if instanceof(o, "IsoTree") or (props and props:has("CanAttachAnimal")) then
                    local d = dx * dx + dy * dy
                    if (not bestD or d < bestD) and standsAround(sq, true) ~= "" then best, bestD = o, d end
                end
            end
        end
    end
    return best
end

local function heldAnimal(npc)
    local item = npc:getPrimaryHandItem()
    if item and instanceof(item, "AnimalInventoryItem") then return item end
    return nil
end

HerdKind = { noun = "animals" }

function HerdKind.start(c, npc)
    c.tiles = math.max(3, math.min(30, c.extra or 15))
    -- "<task>:<which animals>": lead, pen, tie, untie or release
    local task, words = tostring(c.arg or ""):match("^(%a*):?(.*)$")
    local tasks = { lead = true, pen = true, tie = true, untie = true, release = true }
    c.task = tasks[task] and task or "lead"
    c.which = words or ""
    c.counts = { roped = 0, penned = 0, carried = 0, tied = 0, untied = 0, released = 0, lost = 0 }
    c.named = { roped = {}, penned = {}, carried = {}, tied = {}, untied = {}, released = {}, lost = {} }
    c.held = {}
    c.leading = {}
    for _, a in ipairs(ledAnimals(npc)) do c.leading[a] = true end
    c.countsItself = true
    if c.task == "pen" then
        c.pen, c.goal = penNear(npc)
        if not c.pen then
            return "there is no animal pen near you (he marks one with the animal zone tool)"
        end
    end
    if c.task == "release" and #ledAnimals(npc) == 0 then return "you are not leading any animals" end
    return nil
end

local function herdSummary(c, npc)
    -- Each named ("tied the ewe to a tree"), so her brain knows which are done (2026-11-25: "tied 1 animal up"
    -- and it planned the same tie again).
    local parts = {}
    local function add(list, text)
        if #list == 0 then return end
        local names, count, order = {}, {}, {}
        for _, n in ipairs(list) do
            if not count[n] then order[#order + 1] = n end
            count[n] = (count[n] or 0) + 1
        end
        local function plural(n)
            local head, tail = n:match("^(.-)( %(.*%))$")
            if head then return head .. "s" .. tail end
            return n .. "s"
        end
        for i, n in ipairs(order) do names[i] = count[n] == 1 and ("the " .. n) or (count[n] .. " " .. plural(n)) end
        local joined = #names == 1 and names[1] or (table.concat(names, ", ", 1, #names - 1) .. " and " .. names[#names])
        parts[#parts + 1] = string.format(text, joined)
    end
    add(c.named.untied, "untied %s")
    add(c.named.roped, "put a rope on %s")
    add(c.named.penned, "led %s into the pen")
    add(c.named.carried, "carried %s into the pen")
    add(c.named.tied, "tied %s to " .. (c.tiedTo or "a tree"))
    add(c.named.released, "let go of %s")
    add(c.named.lost, "the rope came off %s on the way")
    local led = ledAnimals(npc)
    if #led > 0 and c.task ~= "pen" then
        local names = {}
        for _, a in ipairs(led) do names[#names + 1] = shortName(a) end
        parts[#parts + 1] = "now leading " .. table.concat(names, ", ") .. " on a rope"
    end
    return table.concat(parts, "; ")
end

-- Animals she could put a rope on (or pick up, when small): near where the job began, his own, tied or led by
-- nobody; for a pen, those not in one already.
local function herdable(c, npc)
    local out = {}
    for _, a in ipairs(animalsNear(c)) do
        local data = a:getData()
        if not c.skip[a] and not data:getAttachedPlayer() and not data:getAttachedTree()
                and not (c.task == "pen" and inPen(a:getX(), a:getY(), a:getZ())) then
            out[#out + 1] = a
        end
    end
    table.sort(out, function(a, b) return npc:DistToSquared(a) < npc:DistToSquared(b) end)
    return out
end

local function herdUnit(c, a, task, extra)
    local u = animalUnit(c, a, task, extra)
    if u then u.o = a end
    return u
end

-- A rope on the next one, while she has a rope to spare and more are wanted; nil when no more.
-- How many of the wanted ones she has so far: those on her rope now that he asked for (for lead, the ones roped
-- in this job are among them), and for the other tasks also those already done (penned, tied).
local function haveSoFar(c, npc)
    local n = 0
    for _, a in ipairs(ledAnimals(npc)) do
        if hasWords(a:getAnimalType() .. " " .. a:getFullName() .. " " .. tostring(a:getAdef() and a:getAdef():getGroup() or ""), c.which) then
            n = n + 1
        end
    end
    return n + (c.task == "lead" and 0 or c.done)
end

local function ropeNext(c, npc)
    local led = #ledAnimals(npc)
    if haveSoFar(c, npc) >= c.wanted then return nil end
    for _, a in ipairs(herdable(c, npc)) do
        if a:getBehavior():canBeAttached() then
            local u = herdUnit(c, a, "rope")
            if u then
                u.lacks = { { "a rope", isRope, led + 1 } }
                return u
            end
        end
    end
    return nil
end

function HerdKind.next(c, npc)
    letGo(c)
    c.summary = herdSummary(c, npc)
    -- Ropes that came off on the way.
    for a in pairs(c.leading) do
        if a:getData():getAttachedPlayer() ~= npc then
            c.leading[a] = nil
            c.counts.lost = c.counts.lost + 1
            table.insert(c.named.lost, shortName(a))
        end
    end
    -- A stop on the way to the pen she could not reach (the walk gave up): a few of those and she stops.
    if c.lastLeg and c.skip[c.lastLeg] then
        c.skip[c.lastLeg] = nil
        c.blocked = (c.blocked or 0) + 1
        if c.blocked >= 3 then return nil, "you could not find a way into the pen" end
    end
    c.lastLeg = nil
    local led = ledAnimals(npc)
    if c.task == "release" then
        local a = led[1]
        if not a then return nil, "" end
        return herdUnit(c, a, "free")
    end
    if c.task == "untie" then
        if c.done >= c.wanted then return nil, "" end
        for _, a in ipairs(animalsNear(c)) do
            local tree = a:getData():getAttachedTree()
            if tree and not c.skip[a] and tree:getSquare() then
                return { o = a, animal = a, tree = tree, task = "untie", stands = standsAround(tree:getSquare(), true), lacks = {} }
            end
        end
        return nil, c.done == 0 and "no animals are tied up near you" or ""
    end
    if c.task == "lead" then
        local u = ropeNext(c, npc)
        if u then return u end
        if haveSoFar(c, npc) >= c.wanted then return nil, "" end   -- already leading as many as he asked for
        if c.done == 0 then return nil, #herdable(c, npc) == 0 and "there are no loose animals near you to put a rope on"
            or "the animals near you are too small for a rope (you carry those)" end
        return nil, ""
    end
    if c.task == "tie" then
        if #led == 0 and c.done == 0 then
            local u = ropeNext(c, npc)
            if u then return u end
            return nil, "there are no loose animals near you to tie up"
        end
        local a = led[1]
        if not a then return nil, "" end
        local post = tiePoint(npc, c.tiles)
        if not post then return nil, "there is no tree or post near you to tie them to" end
        return { o = a, animal = a, tree = post, task = "tie", stands = standsAround(post:getSquare(), true),
            lacks = { { "a rope", isRope, #led } } }
    end
    -- To the pen: an animal in her arms first, then the ones on her rope, then more.
    local held = heldAnimal(npc)
    if held then
        if inPen(npc:getX(), npc:getY(), npc:getZ()) then
            return { o = held, item = held, task = "drop", stands = squareStands(npc:getCurrentSquare()), lacks = {},
                animalName = held:getAnimal() and shortName(held:getAnimal()) or nil }
        end
        c.legs = (c.legs or 0) + 1
        c.lastLeg = "leg" .. c.legs
        return { o = c.lastLeg, task = "leg", stands = squareStands(c.goal), lacks = {} }
    end
    if #led > 0 then
        local u = ropeNext(c, npc)    -- more to rope near where she stands first
        if u and npc:DistTo(u.animal) <= HERD_LEG_TILES * 2 then return u end
        if u then letGo(c) end
        if inPen(npc:getX(), npc:getY(), npc:getZ()) then
            -- Let go of each one that is in the pen with her; wait a little for the rest.
            for _, a in ipairs(led) do
                if a:DistTo(npc) <= HERD_CLOSE_TILES and inPen(a:getX(), a:getY(), a:getZ()) then
                    return herdUnit(c, a, "free")
                end
            end
            c.penWaits = (c.penWaits or 0) + 1
            if c.penWaits > 4 then return nil, "some would not follow you into the pen; they are still on your rope" end
            -- A led animal stops a tile short of her and stays put within 4 tiles, so one can wait just outside
            -- the edge: she goes to the far side of the pen from it, and it comes in after her.
            local stands = squareStands(npc:getCurrentSquare())
            local out = nil
            for _, a in ipairs(led) do
                if not inPen(a:getX(), a:getY(), a:getZ()) then out = a break end
            end
            if out then
                local far, farD = nil, -1
                for x = c.pen:getX(), c.pen:getX() + c.pen:getW() - 1 do
                    for y = c.pen:getY(), c.pen:getY() + c.pen:getH() - 1 do
                        local sq = getCell():getGridSquare(x, y, c.pen:getZ())
                        local d = (x - out:getX()) ^ 2 + (y - out:getY()) ^ 2
                        if sq and sq:isFree(false) and not sq:getTree() and d > farD then far, farD = sq, d end
                    end
                end
                if far then stands = far:getX() .. "," .. far:getY() .. "," .. far:getZ() end
            end
            c.legs = (c.legs or 0) + 1
            c.lastLeg = "leg" .. c.legs
            return { o = c.lastLeg, task = "leg", stands = stands, wait = true, lacks = {} }
        end
        local stands = legToward(npc, c.goal)
        c.legs = (c.legs or 0) + 1
        if c.legs > 60 then return nil, "the way to the pen is too long or blocked" end
        c.lastLeg = "leg" .. c.legs
        return { o = c.lastLeg, task = "leg", stands = stands, wait = true, lacks = {} }
    end
    if c.done >= c.wanted then return nil, "" end
    local u = ropeNext(c, npc)
    if u then return u end
    for _, a in ipairs(herdable(c, npc)) do
        if not a:getBehavior():canBeAttached() and a:canBePicked(npc) then
            local p = herdUnit(c, a, "pick")
            if p then return p end
        end
    end
    if c.done == 0 then
        if #herdable(c, npc) > 0 then return nil, "you need a rope for each animal you lead" end
        return nil, "there are no loose animals near you to bring in"
    end
    return nil, ""
end

function HerdKind.action(c, npc, u)
    if u.task == "leg" then
        if u.wait then return LLMNPC_HerdWait:new(npc) end
        local short = LLMNPC_HerdWait:new(npc)
        short.maxTime = 1
        return short
    end
    if u.task == "drop" then
        if not npc:getInventory():contains(u.item) then return nil, "no" end
        return ISUnequipAction:new(npc, u.item, 20)
    end
    local a = u.animal
    if not a or a:isDead() or not a:isExistInTheWorld() then return nil, "no" end
    npc:faceThisObject(a)
    if u.task == "rope" then return ISAttachAnimalToPlayer:new(npc, a, false) end
    if u.task == "free" then return ISAttachAnimalToPlayer:new(npc, a, true) end
    if u.task == "pick" then
        equip(npc, nil, nil)
        return ISPickupAnimal:new(npc, a)
    end
    if u.task == "tie" then
        -- the game takes the rope from her things, not the one in her hand: a spare one must be there
        return ISAttachAnimalToTree:new(npc, a, u.tree, false)
    end
    if u.task == "untie" then return ISAttachAnimalToTree:new(npc, a, u.tree, true) end
    return nil, "no"
end

function HerdKind.check(c, npc, u)
    if u.animal then
        pcall(function() u.animal:getBehavior():setBlockMovement(false) end)
        c.held[u.animal] = nil
    end
    local a = u.animal
    local ok
    if u.task == "leg" then
        return true
    elseif u.task == "drop" then
        ok = not npc:getInventory():contains(u.item)
        if ok then
            c.counts.carried = c.counts.carried + 1
            table.insert(c.named.carried, u.animalName or "animal")
            c.done = c.done + 1
        end
    elseif u.task == "pick" then
        ok = heldAnimal(npc) ~= nil
    elseif u.task == "rope" then
        ok = a:getData():getAttachedPlayer() == npc
        if ok then
            c.leading[a] = true
            c.counts.roped = c.counts.roped + 1
            table.insert(c.named.roped, shortName(a))
            if c.task == "lead" then c.done = c.done + 1 end
        end
    elseif u.task == "free" then
        ok = a:getData():getAttachedPlayer() ~= npc
        if ok then
            c.leading[a] = nil
            if c.task == "pen" then
                c.counts.penned = c.counts.penned + 1
            table.insert(c.named.penned, shortName(a))
            else
                c.counts.released = c.counts.released + 1
            table.insert(c.named.released, shortName(a))
            end
            c.done = c.done + 1
        end
    elseif u.task == "tie" then
        ok = a:getData():getAttachedTree() == u.tree
        if ok then
            c.leading[a] = nil
            c.tiedTo = instanceof(u.tree, "IsoTree") and "a tree" or "a post"
            c.counts.tied = c.counts.tied + 1
            table.insert(c.named.tied, shortName(a))
            c.done = c.done + 1
        end
    elseif u.task == "untie" then
        ok = a:getData():getAttachedPlayer() == npc
        if ok then
            c.leading[a] = true
            c.counts.untied = c.counts.untied + 1
            table.insert(c.named.untied, shortName(a))
            c.done = c.done + 1
        end
    end
    if not ok then c.failed = u.task end
    c.summary = herdSummary(c, npc)
    if ok then tell("working", c.summary) end
    return ok
end
end)

-- ---------------------------------------------------------------- slaughter and butchering
-- (2026-11-25, job list, animal stage 3: only when he asks) With the game's own actions, as his animal menu runs
-- them: kill a farm animal (ISKillAnimal; with a weapon the game allows for it, unless that animal needs none), and
-- butcher an animal carcass on the ground (ISButcherAnimal, with a butchering knife). Butchering puts every cut into
-- her things at once, a cow's far past what she can carry: she keeps what fits under her carry limit and leaves the
-- rest on the ground by the carcass. The hook (more meat, and the leather) is not used yet.
local SlaughterKind   -- made in the block below (Kahlua: keeps the main chunk under 200 locals)
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local function killWeapon(npc)
    return itemsOf(npc, function(i) return i:hasTag(ItemTag.KILL_ANIMAL) and not i:isBroken() end)[1]
end
local function isKillWeapon(i) return i:hasTag(ItemTag.KILL_ANIMAL) and not i:isBroken() end
local function isButcherKnife(i) return i:hasTag(ItemTag.BUTCHER_ANIMAL) and not i:isBroken() end

-- Animal carcasses near where she was asked; which animals by a word from their kind or group ("pig" finds a sow).
local function carcassesNear(c, anyKind)
    local out = {}
    for dx = -c.tiles, c.tiles do
        for dy = -c.tiles, c.tiles do
            local sq = getCell():getGridSquare(c.x + dx, c.y + dy, c.z)
            local list = sq and sq:getDeadBodys()
            for i = 0, (list and list:size() or 0) - 1 do
                local b = list:get(i)
                local def = b:isAnimal() and AnimalDefinitions.getDef(tostring(b:getAnimalType())) or nil
                local kind = tostring(b:getAnimalType()) .. " " .. tostring(def and def:getGroup() or "")
                if b:isAnimal() and b:hasAnimalParts() and not b:isAnimalSkeleton() and (anyKind or hasWords(kind, c.which)) then
                    out[#out + 1] = b
                end
            end
        end
    end
    return out
end

-- What butchering just added, beyond her carry limit, goes on the ground beside her: the heaviest pieces first.
local function keepWhatFits(npc, before)
    local inv = npc:getInventory()
    local new, items = {}, inv:getItems()
    for i = 0, items:size() - 1 do
        local item = items:get(i)
        if not before[item:getID()] then new[#new + 1] = item end
    end
    -- Dropped first: what is not food, heaviest first; then food, heaviest first. Her load is counted here: the
    -- game's own total only catches up a tick later, and re-reading it dropped every one of a hen's 89 parts, the
    -- meat too (2026-11-26).
    local function food(i) return instanceof(i, "Food") and 1 or 0 end
    table.sort(new, function(a, b)
        if food(a) ~= food(b) then return food(a) > food(b) end
        return a:getUnequippedWeight() < b:getUnequippedWeight()
    end)
    local left, sq = 0, npc:getCurrentSquare()
    local load = inv:getCapacityWeight()
    for i = #new, 1, -1 do
        if load <= npc:getMaxWeight() or not sq then break end
        local item = new[i]
        load = load - item:getUnequippedWeight()
        inv:Remove(item)
        sq:AddWorldInventoryItem(item, ZombRandFloat(0.2, 0.8), ZombRandFloat(0.2, 0.8), 0)
        left = left + 1
    end
    return #new - left, left
end

SlaughterKind = { noun = "animals" }

function SlaughterKind.start(c, npc)
    c.tiles = math.max(3, math.min(20, c.extra or 10))
    local task, words = tostring(c.arg or ""):match("^(%a*):?(.*)$")
    local tasks = { kill = true, butcher = true, all = true }
    c.task = tasks[task] and task or "all"
    c.which = words or ""
    c.named = { killed = {}, butchered = {} }
    c.kept, c.left = 0, 0
    c.killedAt = {}
    c.held = {}
    c.countsItself = true
    return nil
end

local function slaughterSummary(c)
    local parts = {}
    local function list(names)
        local count, order, out = {}, {}, {}
        for _, n in ipairs(names) do
            if not count[n] then order[#order + 1] = n end
            count[n] = (count[n] or 0) + 1
        end
        for i, n in ipairs(order) do out[i] = count[n] == 1 and ("the " .. n) or (count[n] .. " " .. n .. "s") end
        return #out == 1 and out[1] or (table.concat(out, ", ", 1, #out - 1) .. " and " .. out[#out])
    end
    if #c.named.killed > 0 then parts[#parts + 1] = "killed " .. list(c.named.killed) end
    if #c.named.butchered > 0 then
        parts[#parts + 1] = "butchered " .. list(c.named.butchered) .. " (" .. c.kept .. " cuts and parts in your things"
            .. (c.left > 0 and (", " .. c.left .. " left on the ground beside it: too much to carry") or "") .. ")"
    end
    return table.concat(parts, "; ")
end

function SlaughterKind.next(c, npc)
    letGo(c)
    c.summary = slaughterSummary(c)
    if not npc:isEnduranceSufficientForAction() then return nil, "you are too worn out to keep at it" end
    -- Butcher: the carcasses near (for all, those of the animals she just killed).
    if c.task ~= "kill" then
        for _, b in ipairs(carcassesNear(c, c.task == "all")) do
            local mine = c.task == "butcher"
            for _, k in ipairs(c.killedAt) do
                if math.abs(b:getX() - k.x) <= 2 and math.abs(b:getY() - k.y) <= 2 then mine = true end
            end
            if mine and not c.skip[b] and b:getSquare() then
                return { o = b, body = b, task = "butcher", stands = squareStands(b:getSquare()),
                    lacks = { { "a butchering knife", isButcherKnife, 1 } } }
            end
        end
    end
    -- Kill: the next living one, while more are wanted.
    if c.task ~= "butcher" and #c.named.killed < c.wanted then
        local list = animalsNear(c)
        table.sort(list, function(a, b) return npc:DistToSquared(a) < npc:DistToSquared(b) end)
        for _, a in ipairs(list) do
            if not c.skip[a] and not a:getData():getAttachedTree() then
                local u = animalUnit(c, a, "kill")
                if u then
                    u.o = a
                    if not a:canBeKilledWithoutWeapon() then u.lacks = { { "a knife or weapon to kill it with", isKillWeapon, 1 } } end
                    return u
                end
            end
        end
    end
    -- Killed, not yet butchered: the carcass comes a moment after the kill, so she waits for it a little (2026-11-26:
    -- "kill and butcher" ended at the kill, the carcass not there yet).
    if c.task == "all" and #c.named.killed > #c.named.butchered and (c.bodyWaits or 0) < 4 then
        c.bodyWaits = (c.bodyWaits or 0) + 1
        local sq = npc:getCurrentSquare()
        if sq then
            return { o = "bodywait" .. c.bodyWaits, task = "bodywait", stands = sq:getX() .. "," .. sq:getY() .. "," .. sq:getZ(), lacks = {} }
        end
    end
    if #c.named.killed == 0 and #c.named.butchered == 0 then
        if c.task == "butcher" then return nil, "there is no animal carcass near you to butcher" end
        return nil, "there are no farm animals near you" .. (c.which ~= "" and (" (" .. c.which .. ")") or "")
    end
    return nil, ""
end

function SlaughterKind.action(c, npc, u)
    if u.task == "bodywait" then return LLMNPC_BodyWait:new(npc) end
    if u.task == "butcher" then
        local knife = itemsOf(npc, isButcherKnife)[1]
        if not knife or not u.body:getSquare() then return nil, "lack" end
        toHand(npc, knife)
        equip(npc, knife, nil)
        u.before = {}
        local items = npc:getInventory():getItems()
        for i = 0, items:size() - 1 do u.before[items:get(i):getID()] = true end
        return ISButcherAnimal:new(npc, u.body)
    end
    local a = u.animal
    if not a or a:isDead() or not a:isExistInTheWorld() then return nil, "no" end
    if not a:canBeKilledWithoutWeapon() then
        local w = killWeapon(npc)
        if not w then return nil, "lack" end
        toHand(npc, w)
        equip(npc, w, nil)
    end
    npc:faceThisObject(a)
    u.x, u.y, u.type = a:getX(), a:getY(), shortName(a)
    return ISKillAnimal:new(npc, a)
end

function SlaughterKind.check(c, npc, u)
    if u.task == "bodywait" then return true end
    if u.animal then
        pcall(function() u.animal:getBehavior():setBlockMovement(false) end)
        c.held[u.animal] = nil
    end
    local ok
    if u.task == "kill" then
        ok = u.animal:isDead() or not u.animal:isExistInTheWorld()
        if ok then
            table.insert(c.named.killed, u.type)
            table.insert(c.killedAt, { x = u.x, y = u.y })
            c.skip[u.animal] = true
            if c.task == "kill" then c.done = c.done + 1 end
        end
    else
        ok = u.body:getStaticMovingObjectIndex() < 0 or not u.body:hasAnimalParts()
        if ok then
            local kept, left = keepWhatFits(npc, u.before or {})
            c.kept, c.left = c.kept + kept, c.left + left
            table.insert(c.named.butchered, tostring(u.body:getAnimalType() or "animal"))
            c.skip[u.body] = true
            c.done = c.done + 1
        end
    end
    c.summary = slaughterSummary(c)
    if ok then tell("working", c.summary) end
    return ok
end
end)

-- ---------------------------------------------------------------- hauling
-- (2026-11-25, job list) Things carried from one place to another in trips, with the game's own actions: out of
-- a container (ISInventoryTransferAction) or off the floor (ISGrabItemAction) into her things, as much as she carries
-- without a heavy load, then into the containers where he wants them (another transfer), or set down on the floor
-- there (ISDropWorldItemAction) for a place or when the containers are full. A vehicle's doors she opens as needed
-- (ISOpenVehicleDoor) and shuts again when she is done. From: a container, a building's containers, a vehicle, a
-- dead body, the things lying on a spot, or the floor around her; to: a container, a building's containers, a
-- vehicle, a named place or beside him.
local haulSpot, HaulKind   -- made in the block below (Kahlua: keeps the main chunk under 200 locals)
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local HAUL_FLOOR_TILES = 3        -- "the floor around" a spot: this far
local HAUL_SEEK_TILES = 12        -- named things not at her feet: the nearest lying this far away

function haulSpot(text)
    local x, y, z = tostring(text or ""):match("^@(%-?%d+),(%-?%d+),(%-?%d+)$")
    if not x then return nil end
    return getCell():getGridSquare(tonumber(x), tonumber(y), tonumber(z))
end

local function floorAround(sq, tiles)
    local out = {}
    if not sq then return out end
    for dx = -tiles, tiles do
        for dy = -tiles, tiles do
            local s = getCell():getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
            local list = s and s:getWorldObjects()
            for i = 0, (list and list:size() or 0) - 1 do out[#out + 1] = list:get(i) end
        end
    end
    return out
end

local function vehiclePartOf(box)
    local ok, part = pcall(function() return box:getVehiclePart() end)
    return ok and part or nil
end

-- Where she stands to reach a container: around its object, or at the vehicle part's area.
local function boxStands(box)
    local part = vehiclePartOf(box)
    if part then
        local v = part:getVehicle()
        local c = v and part:getArea() and v:getAreaCenter(part:getArea())
        if not c then return "" end
        return math.floor(c:getX()) .. "," .. math.floor(c:getY()) .. "," .. math.floor(v:getZ())
    end
    local parent = box:getParent()
    local sq = parent and parent:getSquare()
    if not sq then return "" end
    if instanceof(parent, "IsoDeadBody") then return squareStands(sq) end
    return standsAround(sq, true)
end

-- The door that shuts a vehicle part's container (as the game's own access check has it).
local function doorOf(part)
    local v, id = part:getVehicle(), tostring(part:getId())
    if id == "GloveBox" then return v:getPartById("DoorFrontRight") end
    if part:getContainerSeatNumber() >= 0 then return v:getPassengerDoor(part:getContainerSeatNumber()) end
    if id:find("^TruckBed") then return v:getPartById("TrunkDoor") or v:getPartById("DoorRear") end
    return nil
end

-- A closed door between her and this container: the unit that opens it, "locked", or nil.
local function doorFirst(c, box)
    local part = vehiclePartOf(box)
    local door = part and doorOf(part)
    if not door or not door:getDoor() or door:getDoor():isOpen() then return nil end
    if door:getDoor():isLocked() then return "locked" end
    local v = part:getVehicle()
    local c2 = door:getArea() and v:getAreaCenter(door:getArea())
    local stands = c2 and (math.floor(c2:getX()) .. "," .. math.floor(c2:getY()) .. "," .. math.floor(v:getZ())) or boxStands(box)
    return { o = door, task = "open", vehicle = v, door = door, stands = stands, lacks = {} }
end

-- What hauling picked up and has not set down yet, across jobs: a haul her brain started again (a zombie warning
-- made it plan anew) delivers what the one before had in hand (2026-11-25: two planks carried, then "too heavy").
local haulCarrying = {}
-- "The floor around you" is where the first of the same haul began: her brain plans the haul again after a zombie
-- (she stood in the house by then, and found nothing to take there, 2026-11-25).
local lastHaul = nil
local HAUL_AGAIN_HOURS = 2

local function fitsHer(npc, item)
    return npc:getInventory():getCapacityWeight() + item:getUnequippedWeight() <= npc:getMaxWeight()
        and npc:getInventory():hasRoomFor(npc, item)
end

-- What she carries and may put away: never what she wears, holds or has on her belt, her keepsakes or a marked
-- favourite; her walkie-talkie only when he names it (without it he cannot reach her from afar).
local function mayPutAway(npc, item, what)
    if npc:getWornItems() and npc:getWornItems():contains(item) then return false end
    if npc:isEquipped(item) or item:getAttachedSlot() >= 0 or item:isFavorite() then return false end
    if item:hasModData() and item:getModData()["LLMNPC_keepsake"] ~= nil then return false end
    if instanceof(item, "Radio") and item:getDeviceData() and item:getDeviceData():getIsTwoWay() then
        local w = what:lower()
        if not (w:find("radio") or w:find("walkie")) then return false end
    end
    return npc:haulWants(item, what)
end

-- Sorting (players asked for it, 2026-12-26): a haul "to sort" puts each thing where its kind is kept. The place
-- for a thing, of the containers she may use (NpcBody.storeBoxes: her building on every floor, all of HOME when she
-- is at home): the one that already holds the most of the very same thing; else the most of its kind; else the
-- usual furniture for that kind. Never back where it came from, never a stove or a bin.
local SORT_NEVER = { stove = true, microwave = true, campfire = true, barbecue = true, fireplace = true, woodstove = true,
    bin = true, toaster = true, clothingwasher = true, clothingdryer = true, clothingdryerbasic = true }
local SORT_VAGUE = { other = true, junk = true, ["rotten food"] = true, ["tainted drink"] = true }
local SORT_USUAL = { food = { "fridge", "freezer", "counter", "overhead" }, drink = { "fridge", "counter", "overhead" },
    clothing = { "wardrobe", "dresser" }, reading = { "shelves", "desk" }, medical = { "medicine" } }

local function sortPlaces(c, npc)
    if c.places then return c.places end
    local boxes, list = npc:storeBoxes(), {}
    for i = 0, boxes:size() - 1 do
        local box = boxes:get(i)
        local parent = box:getParent()
        if parent and parent:getSquare() and not instanceof(parent, "IsoDeadBody") and not SORT_NEVER[tostring(box:getType())]
                and not c.sortFrom[box] then
            local kinds, types = {}, {}
            local items = box:getItems()
            for k = 0, items:size() - 1 do
                local it = items:get(k)
                local kind, full = tostring(npc:itemKind(it)), it:getFullType()
                kinds[kind] = (kinds[kind] or 0) + 1
                types[full] = (types[full] or 0) + 1
            end
            list[#list + 1] = { box = box, kinds = kinds, types = types }
        end
    end
    c.places = list
    return list
end

local function noPlaceNames(c)
    local out = {}
    for name in pairs(c.noPlace or {}) do out[#out + 1] = name end
    table.sort(out)
    return table.concat(out, ", ", 1, math.min(#out, 6)) .. (#out > 6 and " and more" or "")
end

local function sortBox(c, npc, item)
    local kind, full = tostring(npc:itemKind(item)), item:getFullType()
    local best, bestScore
    for order, p in ipairs(sortPlaces(c, npc)) do
        if not (c.skip and c.skip[p.box]) and p.box ~= item:getContainer() and p.box:hasRoomFor(npc, item) then
            -- the same thing first, however many similar things another container holds
            local score = (p.types[full] or 0) * 1000000 + (SORT_VAGUE[kind] and 0 or (p.kinds[kind] or 0) * 10)
            if score == 0 then
                for rank, name in ipairs(SORT_USUAL[kind] or {}) do
                    if tostring(p.box:getType()) == name then score = 5 - rank end
                end
            end
            -- nearest first among equals: the list is in that order
            if score > 0 and (not bestScore or score > bestScore) then best, bestScore = p, score end
        end
    end
    return best
end

HaulKind = { noun = "things" }

function HaulKind.start(c, npc)
    local what, from, to = tostring(c.arg or ""):match("^(.-)|(.-)|(.*)$")
    if not what then return "something went wrong" end
    c.what, c.from, c.to = what, from, to
    c.load, c.moved, c.opened = {}, {}, {}
    c.countsItself = true
    -- Her own limit: the job's count would end it before she shuts the doors she opened.
    c.limit, c.wanted = c.wanted, 99
    for item in pairs(haulCarrying) do
        if npc:getInventory():containsRecursive(item) and npc:haulWants(item, what) then c.load[item] = true
        elseif not npc:getInventory():containsRecursive(item) then haulCarrying[item] = nil end
    end
    c.sorting = to == "sort"
    c.sortFrom, c.noPlace = {}, {}
    if c.sorting and from ~= "" and from ~= "me" and not haulSpot(from) then
        local own = npc:haulContainers(from)
        for i = 0, own:size() - 1 do c.sortFrom[own:get(i)] = true end
    end
    c.mine = from == "me"
    if c.mine then
        local n = 0
        for _, item in ipairs(itemsOf(npc, function(i) return mayPutAway(npc, i, what) end)) do
            -- Sorting her own things: the journal she writes in stays with her (2026-12-27: it went into a drawer).
            if c.sorting and instanceof(item, "Literature") and item:canBeWrite() and item:isCustomName() then
                n = n + 0
            elseif c.sorting and not sortBox(c, npc, item) then
                c.noPlace[item:getDisplayName()] = true
            elseif n < c.limit then
                c.load[item] = true
                n = n + 1
            end
        end
        if n == 0 and c.sorting and noPlaceNames(c) ~= "" then return "nothing you carry has a place to go here: no container here holds things like " .. noPlaceNames(c) end
        if n == 0 then return "you carry nothing " .. (what ~= "" and ("like that (" .. what .. ") ") or "") .. "you could put away" end
    end
    c.fromSpot = from == "" and npc:getCurrentSquare() or haulSpot(from)
    -- Named things not at her feet: the nearest that lie on the floor within HAUL_SEEK_TILES ("bring the logs lying
    -- outside into the house", said indoors, found nothing within 3 tiles, 2026-11-26).
    if from == "" and what ~= "" and c.fromSpot then
        local near = false
        for _, wo in ipairs(floorAround(c.fromSpot, HAUL_FLOOR_TILES)) do
            if wo:getItem() and npc:haulWants(wo:getItem(), what) then near = true break end
        end
        if not near then
            local best, bestGap
            for _, wo in ipairs(floorAround(c.fromSpot, HAUL_SEEK_TILES)) do
                local sq = wo:getSquare()
                if sq and wo:getItem() and npc:haulWants(wo:getItem(), what) then
                    local gap = (sq:getX() - c.fromSpot:getX()) ^ 2 + (sq:getY() - c.fromSpot:getY()) ^ 2
                    if not bestGap or gap < bestGap then best, bestGap = sq, gap end
                end
            end
            if best then c.fromSpot = best end
        end
    end
    local now = getGameTime():getWorldAgeHours()
    if from == "" then
        if lastHaul and lastHaul.what == what and lastHaul.to == to and now - lastHaul.at < HAUL_AGAIN_HOURS then
            c.fromSpot = lastHaul.spot
        end
        lastHaul = { what = what, to = to, spot = c.fromSpot, at = now }
    end
    if from ~= "" and not c.mine and not c.fromSpot then
        c.fromBoxes = npc:haulContainers(from)
        c.fromGround = from:sub(1, 1) == "i"
        if c.fromBoxes:size() == 0 and not c.fromGround then return "you cannot find the place to take them from" end
    end
    if c.sorting then return nil end
    c.toSpot = haulSpot(to)
    if not c.toSpot then
        c.toBoxes = npc:haulContainers(to)
        if c.toBoxes:size() == 0 then return "you cannot find where to take them" end
    end
    return nil
end

local function carriedLoad(c, npc)
    local out = {}
    for item in pairs(c.load) do
        if npc:getInventory():containsRecursive(item) then out[#out + 1] = item else c.load[item] = nil end
    end
    return out
end

-- The next thing to take that he wants: { item, box } or { item, wo }; and whether one was there that did not fit.
local function nextToTake(c, npc)
    local tooMuch = false
    local function ok(item)
        if not item or c.skip[item] or c.load[item] or c.moved[item] then return false end
        if not npc:haulWants(item, c.what) then return false end
        if c.sorting and not sortBox(c, npc, item) then
            c.noPlace[item:getDisplayName()] = true
            return false
        end
        if not fitsHer(npc, item) then
            tooMuch = item:getUnequippedWeight() > npc:getMaxWeight() and "heavy" or (tooMuch or "full")
            return false
        end
        return true
    end
    if c.fromBoxes then
        local boxes = {}
        for i = 0, c.fromBoxes:size() - 1 do boxes[#boxes + 1] = c.fromBoxes:get(i) end
        local function gap(b)
            local p = b:getParent() or (vehiclePartOf(b) and vehiclePartOf(b):getVehicle())
            return p and ((p:getX() - npc:getX()) ^ 2 + (p:getY() - npc:getY()) ^ 2) or 0
        end
        table.sort(boxes, function(a, b) return gap(a) < gap(b) end)
        for _, box in ipairs(boxes) do
            local items = box:getItems()
            for i = 0, items:size() - 1 do
                if ok(items:get(i)) then return { item = items:get(i), box = box }, tooMuch end
            end
        end
    end
    local ground = c.fromGround and npc:haulGround(c.from) or nil
    local list = {}
    if ground then
        for i = 0, ground:size() - 1 do list[#list + 1] = ground:get(i) end
    elseif c.fromSpot then
        list = floorAround(c.fromSpot, HAUL_FLOOR_TILES)
    end
    for _, wo in ipairs(list) do
        if ok(wo:getItem()) then return { item = wo:getItem(), wo = wo }, tooMuch end
    end
    -- A bag lying there that is not itself what he wants: what is inside it, taken where it lies (2026-12-28).
    if ground then
        for _, wo in ipairs(list) do
            local bag = wo:getItem()
            local inside = bag and instanceof(bag, "InventoryContainer") and bag:getInventory()
            local items = inside and wo:getSquare() and inside:getItems()
            for i = 0, (items and items:size() or 0) - 1 do
                if ok(items:get(i)) then return { item = items:get(i), box = inside, sq = wo:getSquare() }, tooMuch end
            end
        end
    end
    return nil, tooMuch
end

local function haulSummary(c)
    local count, order = {}, {}
    for _, n in ipairs(c.names or {}) do
        if not count[n] then order[#order + 1] = n end
        count[n] = (count[n] or 0) + 1
    end
    local parts = {}
    for _, n in ipairs(order) do parts[#parts + 1] = count[n] == 1 and n or (n .. " x" .. count[n]) end
    local text = #parts > 0 and ("moved " .. table.concat(parts, ", ", 1, math.min(#parts, 8)) .. (#parts > 8 and ", and more" or "")) or ""
    if c.sorting and text ~= "" then text = "put away " .. text:sub(7) .. ", each where things like it are kept" end
    if c.sorting and noPlaceNames(c) ~= "" then
        text = text .. (text ~= "" and "; " or "") .. "left where it was, no container here holds things like it: " .. noPlaceNames(c)
    end
    local kept = {}
    for name in pairs(c.kept or {}) do kept[#kept + 1] = name end
    if c.sorting and #kept > 0 then
        table.sort(kept)
        text = text .. (text ~= "" and "; " or "") .. "still on you, its place filled up or could not be reached: "
            .. table.concat(kept, ", ", 1, math.min(#kept, 6)) .. (#kept > 6 and " and more" or "")
    end
    if (c.onFloor or 0) > 0 then text = text .. "; " .. c.onFloor .. " set down on the floor there (no room left in the containers)" end
    return text
end

function HaulKind.next(c, npc)
    c.summary = haulSummary(c)
    local carried = carriedLoad(c, npc)
    local want, tooMuch = nil, false
    if not c.mine and c.done + #carried < c.limit then want, tooMuch = nextToTake(c, npc) end
    -- Take more while there is more and it fits.
    if want then
        if want.box then
            local door = doorFirst(c, want.box)
            if door == "locked" then return nil, "the vehicle is locked" end
            if door then return door end
            return { o = want.item, item = want.item, box = want.box, task = "take",
                stands = want.sq and squareStands(want.sq) or boxStands(want.box), lacks = {} }
        end
        local sq = want.wo:getSquare()
        if not sq then
            c.skip[want.item] = true
            return HaulKind.next(c, npc)
        end
        return { o = want.item, item = want.item, wo = want.wo, task = "grab", stands = squareStands(sq), lacks = {} }
    end
    -- Then take it there.
    local item = carried[1]
    if item then
        -- Where it goes cannot be reached (a container that cannot is skipped below, this is the place itself): she
        -- says so. Without this she picked the same thing again for ever (2026-12-26).
        if c.skip[item] then return nil, "you cannot get to where it should go; you still carry it" end
        if c.sorting then
            local p = sortBox(c, npc, item)
            if not p then   -- its place filled up or cannot be reached: she keeps it and says so
                c.load[item] = nil
                haulCarrying[item] = nil
                c.skip[item] = true          -- not picked again in this job
                c.kept = c.kept or {}
                c.kept[item:getDisplayName()] = true
                return HaulKind.next(c, npc)
            end
            return { o = p.box, item = item, box = p.box, place = p, task = "put", stands = boxStands(p.box), lacks = {} }
        end
        if c.toSpot then
            return { o = item, item = item, task = "drop", sq = c.toSpot, stands = squareStands(c.toSpot), lacks = {} }
        end
        local first
        for i = 0, c.toBoxes:size() - 1 do
            local box = c.toBoxes:get(i)
            first = first or box
            if not c.skip[box] and box:hasRoomFor(npc, item) then
                local door = doorFirst(c, box)
                if door == "locked" then return nil, "the vehicle is locked" end
                if door then return door end
                -- o = the container: one she cannot get to is left out, and the next one tried
                return { o = box, item = item, box = box, task = "put", stands = boxStands(box), lacks = {} }
            end
        end
        -- Nowhere with room: on the floor beside the first of them.
        local p = first:getParent()
        local sq = (p and p:getSquare()) or npc:getCurrentSquare()
        local stands = boxStands(first)
        local s1 = stands:match("^(%-?%d+,%-?%d+,%-?%d+)")
        if s1 then
            local x, y, z = s1:match("(%-?%d+),(%-?%d+),(%-?%d+)")
            sq = getCell():getGridSquare(tonumber(x), tonumber(y), tonumber(z)) or sq
        end
        return { o = item, item = item, task = "drop", sq = sq, full = true, stands = stands ~= "" and stands or squareStands(sq), lacks = {} }
    end
    -- Done: the doors she opened shut again.
    for door, v in pairs(c.opened) do
        c.opened[door] = nil
        if door:getDoor() and door:getDoor():isOpen() then
            local a = door:getArea() and v:getAreaCenter(door:getArea())
            if a then
                return { o = "close" .. tostring(door), task = "close", vehicle = v, door = door,
                    stands = math.floor(a:getX()) .. "," .. math.floor(a:getY()) .. "," .. math.floor(v:getZ()), lacks = {} }
            end
        end
    end
    local full = string.format("your things are too full to carry more (%.0f of the %.0f kg you carry without a heavy load)",
        npc:getInventory():getCapacityWeight(), npc:getMaxWeight())
    if c.done == 0 then
        if tooMuch == "heavy" then return nil, "it is too heavy for you to carry" end
        if tooMuch then return nil, full end
        if c.sorting and noPlaceNames(c) ~= "" then return nil, "nothing there has a place to go: no container here holds things like " .. noPlaceNames(c) end
        return nil, "there is nothing " .. (c.what ~= "" and ("like that (" .. c.what .. ") ") or "") .. "there to take"
    end
    if tooMuch == "heavy" and c.done < c.limit then return nil, "the rest is too heavy for you to carry" end
    if tooMuch and c.done < c.limit then return nil, full end
    return nil, ""
end

function HaulKind.action(c, npc, u)
    if u.task == "open" then return ISOpenVehicleDoor:new(npc, u.vehicle, u.door) end
    if u.task == "close" then return ISCloseVehicleDoor:new(npc, u.vehicle, u.door) end
    if u.task == "take" then
        if not u.box:contains(u.item) then return nil, "no" end
        return transfer(npc, u.item, u.box, npc:getInventory())
    end
    if u.task == "grab" then
        if not u.wo:getSquare() then return nil, "no" end
        -- A grab merges into a grab already in her queue (one left from a job her brain replaced), and then never
        -- runs: her queue is emptied first (2026-11-25).
        ISTimedActionQueue.clear(npc)
        return ISGrabItemAction:new(npc, u.wo, 20)
    end
    if not npc:getInventory():containsRecursive(u.item) then return nil, "no" end
    if npc:getPrimaryHandItem() == u.item then npc:setPrimaryHandItem(nil) end
    if npc:getSecondaryHandItem() == u.item then npc:setSecondaryHandItem(nil) end
    if u.task == "put" then return transfer(npc, u.item, u.item:getContainer(), u.box) end
    return ISDropWorldItemAction:new(npc, u.item, u.sq, ZombRandFloat(0.2, 0.8), ZombRandFloat(0.2, 0.8), 0, 0, false)
end

function HaulKind.check(c, npc, u)
    if u.task == "open" then
        local ok = u.door:getDoor() and u.door:getDoor():isOpen()
        if ok then c.opened[u.door] = u.vehicle end
        return ok
    end
    if u.task == "close" then return true end
    if u.task == "take" or u.task == "grab" then
        local ok = npc:getInventory():containsRecursive(u.item)
        if ok then
            c.load[u.item] = true
            haulCarrying[u.item] = true
            tell("working", "carrying " .. u.item:getDisplayName())
        end
        return ok
    end
    local ok
    if u.task == "put" then
        ok = u.box:contains(u.item)
        if not ok then c.skip[u.box] = true end
    else
        ok = not npc:getInventory():containsRecursive(u.item)
        if ok and u.full then c.onFloor = (c.onFloor or 0) + 1 end
    end
    if ok and u.place then   -- sorting: like draws like, so the next of its kind goes there too
        local kind, full = tostring(npc:itemKind(u.item)), u.item:getFullType()
        u.place.kinds[kind] = (u.place.kinds[kind] or 0) + 1
        u.place.types[full] = (u.place.types[full] or 0) + 1
    end
    if ok then
        c.load[u.item] = nil
        haulCarrying[u.item] = nil
        c.moved[u.item] = true
        c.names = c.names or {}
        table.insert(c.names, u.item:getDisplayName())
        c.done = c.done + 1
        c.summary = haulSummary(c)
        tell("working", c.summary)
    end
    return ok
end
end)

-- ---------------------------------------------------------------- siphoning and refuelling
-- (2026-11-25, job list) With the game's own actions. fill: the gas cans she carries filled at a gas pump
-- (ISTakeFuel) or from a vehicle's tank with a rubber hose (ISTakeGasolineFromVehicle). refuel: fuel into a vehicle,
-- from a pump beside it (ISRefuelFromGasPump) or from her cans (ISAddGasolineToVehicle), or into a generator
-- (ISAddFuel). Cans and the hose are fetched from the containers nearby when she has none.
local fuelObject, FuelKind   -- made in the block below (Kahlua: keeps the main chunk under 200 locals)
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local PUMP_TILES = 20

local function isHose(item) return item:hasTag(ItemTag.SIPHON_GAS) and not item:isBroken() end
local function petrolIn(item)
    local fc = item:getFluidContainer()
    return fc ~= nil and fc:contains(Fluid.Petrol) and fc:getAmount() > 0.01
end
-- A gas can with room: an empty one made for fuel, or one that holds fuel already (never his water bottles).
local function canTakesFuel(item)
    local fc = item:getFluidContainer()
    if not fc or item:isBroken() or fc:getFreeCapacity() <= 0.01 then return false end
    if fc:isEmpty() then return item:hasTag(ItemTag.PETROL) and not fc:isInputLocked() end
    return fc:contains(Fluid.Petrol) and fc:getPrimaryFluid() == Fluid.Petrol
end

local function litres(n) return string.format("%.0f", n) end

local function pumpFuelOf(o)
    local ok, n = pcall(function() return o:getPipedFuelAmount() end)
    return ok and n or 0
end

local function isPump(o)
    local npc = her()
    return npc ~= nil and npc:isGasPump(o)
end

local function pumpNear(npc)
    local mine = npc:getCurrentSquare()
    if not mine then return nil end
    local best, bestGap
    for dx = -PUMP_TILES, PUMP_TILES do
        for dy = -PUMP_TILES, PUMP_TILES do
            local sq = getCell():getGridSquare(mine:getX() + dx, mine:getY() + dy, mine:getZ())
            if sq then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    local o = objects:get(i)
                    local gap = dx * dx + dy * dy
                    if isPump(o) and (not bestGap or gap < bestGap) and pumpFuelOf(o) > 0 then best, bestGap = o, gap end
                end
            end
        end
    end
    return best
end

-- "ogaspump_x_y_z" / "ogenerator_x_y_z" (Surroundings.fuel): the object on that square.
function fuelObject(key)
    local what, x, y, z = tostring(key):match("^o(%a+)_(%-?%d+)_(%-?%d+)_(%-?%d+)$")
    local sq = what and getCell():getGridSquare(tonumber(x), tonumber(y), tonumber(z))
    if not sq then return nil, what end
    local objects = sq:getObjects()
    for i = 0, objects:size() - 1 do
        local o = objects:get(i)
        if what == "gaspump" and isPump(o) then return o, what end
        if what == "generator" and instanceof(o, "IsoGenerator") then return o, what end
    end
    return nil, what
end

local function tankArea(part)
    local v = part:getVehicle()
    local c = v and part:getArea() and v:getAreaCenter(part:getArea())
    if not c then return "" end
    return math.floor(c:getX()) .. "," .. math.floor(c:getY()) .. "," .. math.floor(v:getZ())
end

-- The gas pump within 2 tiles of a vehicle's filler (as the game's own pump option looks for one).
local function pumpBeside(vehicle)
    local ok, pump = pcall(function() return ISVehiclePartMenu.getNearbyFuelPump(vehicle) end)
    return ok and pump or nil
end

local function vehicleName(v)
    local script = v and v:getScript()
    local name = script and getTextOrNull("IGUI_VehicleName" .. script:getName())
    return name or "the vehicle"
end

FuelKind = { noun = "gas cans", countsItself = true }

function FuelKind.start(c, npc)
    local task, key = tostring(c.arg or ""):match("^(%a+)|(.*)$")
    if not task then return "something went wrong" end
    c.task = task
    c.limit, c.wanted = c.wanted, 99
    c.litres, c.cans = 0, 0
    if key:sub(1, 1) == "v" then
        c.vehicle = npc:vehicleByKey(key)
        if not c.vehicle then return "that vehicle is gone" end
        c.tank = c.vehicle:getPartById("GasTank")
        if not c.tank or c.tank:getContainerCapacity() <= 0 then return "it has no gas tank" end
        c.where = vehicleName(c.vehicle)
    elseif key ~= "" then
        local o, what = fuelObject(key)
        if not o then return what and ("that " .. (what == "gaspump" and "gas pump" or what) .. " is gone")
            or "that is not a gas pump, a generator or a vehicle" end
        if what == "gaspump" then c.pump = o else c.generator = o end
    elseif task == "fill" then
        c.pump = pumpNear(npc)
        if not c.pump then return "there is no gas pump with fuel near you (to siphon a car's tank, say which car)" end
    elseif Work.genNear and Work.genNear(npc) then
        -- No target named (her timetable at home: "refuel the generator", 2026-12-13): the nearest generator.
        c.generator = Work.genNear(npc)
    else
        return "say which vehicle or generator to fuel"
    end
    if task == "fill" then
        if c.generator then return "you cannot take fuel out of a generator" end
        c.from = c.vehicle and ("the " .. c.where .. "'s tank") or "the gas pump"
    else
        if c.pump then return "a gas pump is where fuel comes from: say which vehicle or generator to fuel" end
        c.into = c.vehicle and ("the " .. c.where) or "the generator"
    end
    return nil
end

local function fuelSummary(c)
    if c.litres <= 0 then return "" end
    if c.task == "fill" then
        return "filled " .. c.cans .. " gas can" .. (c.cans == 1 and "" or "s") .. " with " .. litres(c.litres) .. " litres from " .. c.from
    end
    local now
    if c.vehicle then
        now = litres(c.tank:getContainerContentAmount()) .. " of " .. litres(c.tank:getContainerCapacity()) .. " litres now"
    else
        now = string.format("%.0f%% full now", c.generator:getFuelPercentage())
    end
    return "put " .. litres(c.litres) .. " litres of fuel into " .. c.into .. " (" .. now .. ")"
end

local function fuelUnit(c, u)
    u.lacks = u.lacks or {}
    if c.vehicle then u.stands = tankArea(c.tank)
    else u.stands = standsAround((c.pump or c.generator):getSquare(), true) end
    return u
end

-- Whole litres of fuel she can still carry (about a kilo a litre) before her carry limit.
local function fuelRoom(npc)
    return math.max(0, math.floor(npc:getMaxWeight() - npc:getInventory():getCapacityWeight()))
end

function FuelKind.next(c, npc)
    c.summary = fuelSummary(c)
    if c.task == "fill" then
        if c.cans >= c.limit then return nil, "" end
        if c.vehicle and c.tank:getContainerContentAmount() < 1 then
            return nil, c.cans > 0 and "the tank is empty now" or "its tank is empty"
        end
        if c.pump and pumpFuelOf(c.pump) <= 0 then return nil, c.cans > 0 and "the pump ran dry" or "the pump is dry" end
        if npc:hasFullInventory() then return nil, "your things are too full to carry the fuel" end
        local can
        for _, it in ipairs(itemsOf(npc, canTakesFuel)) do
            if not c.skip[it] then can = it break end
        end
        -- Fuel weighs about a kilo a litre: a can filled over her carry limit left her overloaded, exhausted and
        -- unable to walk (2026-12-12). She fills only what she can carry (the action is cut to it): a full can or
        -- nothing made her refuse a siphon well under her limit (2026-12-14).
        if can and fuelRoom(npc) < 1 then
            return nil, c.cans > 0 and "more fuel would be too heavy for you to carry" or "you carry too much already to take any fuel: drop something first"
        end
        if not can then
            if c.cans > 0 then return nil, c.cans < c.limit and "you have no more empty gas cans" or "" end
            local lacks = { { "an empty gas can", canTakesFuel, 1 } }
            if c.vehicle then lacks[2] = { "a rubber hose", isHose, 1 } end
            return fuelUnit(c, { o = "can" .. c.cans, lacks = lacks })
        end
        return fuelUnit(c, { o = can, item = can, lacks = c.vehicle and { { "a rubber hose", isHose, 1 } } or {} })
    end
    -- refuel
    if c.vehicle then
        if c.tank:getContainerContentAmount() >= c.tank:getContainerCapacity() - 0.5 then
            return nil, c.litres > 0 and "" or "its tank is already full"
        end
        local pump = pumpBeside(c.vehicle)
        if pump and not c.skip[pump] and pumpFuelOf(pump) > 0 then
            return fuelUnit(c, { o = pump, pump = pump })
        end
    elseif c.generator:getFuel() >= c.generator:getMaxFuel() - 0.05 then
        return nil, c.litres > 0 and "" or "the generator is already full"
    end
    local can
    for _, it in ipairs(itemsOf(npc, petrolIn)) do
        if not c.skip[it] then can = it break end
    end
    if not can then
        if c.litres > 0 then return nil, "no fuel left in the gas cans you carry" end
        return fuelUnit(c, { o = "fuel" .. c.cans, lacks = { { "a gas can with fuel in it", petrolIn, 1 } } })
    end
    return fuelUnit(c, { o = can, item = can })
end

local function fuelBefore(c, u)
    if u.item then u.before = u.item:getFluidContainer():getAmount() end
    if c.vehicle then u.tankBefore = c.tank:getContainerContentAmount() end
    if c.generator then u.genBefore = c.generator:getFuel() end
end

function FuelKind.action(c, npc, u)
    if not u.item and not u.pump then return nil, "lack" end
    if u.item and not npc:getInventory():containsRecursive(u.item) then return nil, "lack" end
    if u.item then toHand(npc, u.item) end
    fuelBefore(c, u)
    if c.task == "fill" then
        if c.vehicle then
            local hose = itemsOf(npc, isHose)[1]
            if not hose then return nil, "lack" end
            toHand(npc, hose)
            equip(npc, hose, u.item)
            local a = ISTakeGasolineFromVehicle:new(npc, c.tank, u.item)
            local take = math.min(a.itemTarget - a.itemStart, fuelRoom(npc))
            if take < 1 then return nil, "no" end
            a.itemTarget, a.tankTarget = a.itemStart + take, a.tankStart - take
            a.maxTime = take * 50
            return a
        end
        equip(npc, nil, u.item)
        local a = ISTakeFuel:new(npc, c.pump, u.item)
        a.amount = math.min(a.amount, fuelRoom(npc))
        if a.amount < 1 then return nil, "no" end
        a.itemTarget = a.itemStart + a.amount
        a.maxTime = a.amount * 50
        return a
    end
    if u.pump then
        local a = ISRefuelFromGasPump:new(npc, c.tank, u.pump)
        -- The game's check wants her inside the filler's area, which is about a tile wide: she stood half a tile
        -- outside it, and the pump never ran (2026-11-25). Near the filler is enough.
        a.isValid = function(self)
            local at = self.vehicle:getAreaCenter(self.part:getArea())
            return at ~= nil and IsoUtils.DistanceTo(self.character:getX(), self.character:getY(), at:getX(), at:getY()) <= 1.6
        end
        return a
    end
    equip(npc, u.item, nil)
    if c.vehicle then return ISAddGasolineToVehicle:new(npc, c.tank, u.item) end
    return ISAddFuel:new(npc, c.generator, u.item)
end

-- Her hands free of the can and the hose again (her weapon comes back by itself when she needs it).
local function fuelHandsFree(npc)
    for _, hand in ipairs({ "Primary", "Secondary" }) do
        local item = npc["get" .. hand .. "HandItem"](npc)
        if item and (isHose(item) or (item:getFluidContainer() and item:hasTag(ItemTag.PETROL))) then
            npc["set" .. hand .. "HandItem"](npc, nil)
        end
    end
    npc:resetEquippedHandsModels()
end

function FuelKind.check(c, npc, u)
    local moved = 0
    if c.task == "fill" then
        moved = u.item:getFluidContainer():getAmount() - (u.before or 0)
        if moved > 0.01 then c.cans = c.cans + 1 end
    elseif c.vehicle then
        moved = c.tank:getContainerContentAmount() - (u.tankBefore or 0)
        if u.pump and moved <= 0.01 then c.skip[u.pump] = true end
    else
        moved = c.generator:getFuel() - (u.genBefore or 0)
    end
    if u.item and c.task == "refuel" and moved > 0.01 then c.cans = c.cans + 1 end
    if moved <= 0.01 then
        if u.item then c.skip[u.item] = true end
        fuelHandsFree(npc)
        return false
    end
    c.litres = c.litres + moved
    c.done = c.done + 1
    -- A can only part filled: the source ran dry or her load is full; this can is done either way.
    if u.item and c.task == "fill" then c.skip[u.item] = true end
    c.summary = fuelSummary(c)
    tell("working", c.summary)
    fuelHandsFree(npc)
    return true
end
end)

-- ---------------------------------------------------------------- generators
-- (2026-11-25, job list) With the game's own actions: on and off (ISActivateGenerator), connect and disconnect
-- (ISPlugGenerator), fix with electronics scrap (ISFixGenerator, which goes on by itself while the scrap lasts),
-- take it up in both hands (ISTakeGenerator) and move it: carried to the place and set down there, where the game
-- makes it a generator again. Connecting and fixing need what the player needs: Electrical 3, or the generator
-- recipe from its magazine.

local GEN_TILES = 20

local function isGenItem(item)
    return item ~= nil and (item:getFullType():find(".Generator", 1, true) ~= nil or item:hasTag(ItemTag.GENERATOR))
end

local function carriedGen(npc)
    local h = npc:getPrimaryHandItem()
    if isGenItem(h) then return h end
    h = npc:getSecondaryHandItem()
    if isGenItem(h) then return h end
    return nil
end

local function genNear(npc)
    local mine = npc:getCurrentSquare()
    if not mine then return nil end
    local best, bestGap
    for dx = -GEN_TILES, GEN_TILES do
        for dy = -GEN_TILES, GEN_TILES do
            local sq = getCell():getGridSquare(mine:getX() + dx, mine:getY() + dy, mine:getZ())
            if sq then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    local o = objects:get(i)
                    local gap = dx * dx + dy * dy
                    if instanceof(o, "IsoGenerator") and (not bestGap or gap < bestGap) then best, bestGap = o, gap end
                end
            end
        end
    end
    return best
end

Work.genNear = genNear

local function knowsGenerators(npc)
    return npc:getPerkLevel(Perks.Electricity) >= 3 or npc:isRecipeActuallyKnown("Generator")
end

local function isScrap(item) return item:getType() == "ElectronicsScrap" end

local GEN_UNKNOWN = "you do not know how to work on a generator's wiring: it takes Electrical level 3, or reading the magazine that teaches it"

local GenKind = { noun = "generator jobs", countsItself = true }

function GenKind.start(c, npc)
    local task, key, to = tostring(c.arg or ""):match("^(%a+)|(.-)|(.*)$")
    if not task then return "something went wrong" end
    c.task = task
    c.limit, c.wanted = 1, 99
    c.toSpot = haulSpot(to)
    if task == "move" and not c.toSpot then return "say where to move it" end
    if c.toSpot then
        -- Beside the spot, not on it: "next to me" put it on his own square (2026-11-25).
        local free = c.toSpot:isFree(false) and c.toSpot:getMovingObjects():size() == 0
        if not free then
            local around = standsAround(c.toSpot, false)
            if around == "" then around = standsAround(c.toSpot, true) end
            local x, y, z = around:match("^(%-?%d+),(%-?%d+),(%-?%d+)")
            if not x then return "there is no free spot there to set it down" end
            c.toSpot = getCell():getGridSquare(tonumber(x), tonumber(y), tonumber(z))
        end
    end
    local held = carriedGen(npc)
    if key ~= "" and not (task == "move" and held) then
        local o = fuelObject(key)
        if not o or not instanceof(o, "IsoGenerator") then return "that is not a generator, or it is gone" end
        c.gen = o
    elseif key ~= "" then
        -- Already in her hands (her plan took it up first): carried on from there.
    elseif not (task == "move" and carriedGen(npc)) then
        c.gen = genNear(npc)
        if not c.gen then return "there is no generator near you" end
    end
    if (task == "connect" or task == "fix") and not knowsGenerators(npc) then return GEN_UNKNOWN end
    if task == "on" and c.gen and c.gen:getFuel() <= 0 then return "the generator has no fuel: it needs fuel put in first (the fuel step, task refuel), from a gas can "
        .. "you carry, or one you know of and pick up first" end
    if task == "on" and c.gen and c.gen:getCondition() <= 0 then return "the generator is broken: it needs fixing first" end
    if task == "fix" and c.gen:getCondition() >= 100 then return "the generator is in perfect condition already" end
    c.condBefore = c.gen and c.gen:getCondition() or 0
    return nil
end

local function genUnit(c, task, extra)
    local u = extra or {}
    u.task, u.lacks = task, u.lacks or {}
    u.o = u.o or (tostring(c.gen) .. task)
    u.stands = u.stands or standsAround(c.gen:getSquare(), true)
    return u
end

function GenKind.next(c, npc)
    if c.done >= c.limit then return nil, "" end
    local g = c.gen
    -- Gone from the world: picked up (by her, to move it).
    if g and g:getObjectIndex() == -1 then g, c.gen = nil, nil end
    if c.task == "on" then
        if g:isActivated() then return nil, "" end
        if not g:isConnected() then
            if not knowsGenerators(npc) then return nil, "it is not connected, and " .. GEN_UNKNOWN end
            return genUnit(c, "connect")
        end
        return genUnit(c, "on")
    elseif c.task == "off" then
        if not g:isActivated() then return nil, c.done > 0 and "" or "it is off already" end
        return genUnit(c, "off")
    elseif c.task == "connect" then
        if g:isConnected() then return nil, c.done > 0 and "" or "it is connected already" end
        return genUnit(c, "connect")
    elseif c.task == "disconnect" then
        if g:isActivated() then return genUnit(c, "off") end
        if not g:isConnected() then return nil, c.done > 0 and "" or "it is not connected" end
        return genUnit(c, "disconnect")
    elseif c.task == "fix" then
        if g:isActivated() then return genUnit(c, "off") end
        if g:getCondition() >= 100 then return nil, "" end
        -- As far as the scrap she has goes (each piece adds 4% and a little more with skill); fetched only when she has none.
        if c.fixTries and countOf(npc, isScrap) == 0 then return nil, "you ran out of electronics scrap" end
        return genUnit(c, "fix", { o = tostring(g) .. "fix" .. tostring(c.fixTries or 0), lacks = { { "electronics scrap", isScrap, 1 } } })
    end
    -- take or move
    local held = carriedGen(npc)
    if not held then
        if c.carried then return nil, "you lost hold of it" end
        if not g then return nil, "the generator is gone" end
        if g:isActivated() then return genUnit(c, "off") end
        if g:isConnected() then return genUnit(c, "disconnect") end
        return genUnit(c, "take")
    end
    c.carried = true
    if c.task == "take" then
        c.done = c.done + 1
        return nil, ""
    end
    return { o = held, item = held, task = "drop", sq = c.toSpot, stands = squareStands(c.toSpot), lacks = {} }
end

function GenKind.action(c, npc, u)
    if u.task == "on" then return ISActivateGenerator:new(npc, c.gen, true) end
    if u.task == "off" then return ISActivateGenerator:new(npc, c.gen, false) end
    if u.task == "connect" then return ISPlugGenerator:new(npc, c.gen, true) end
    if u.task == "disconnect" then return ISPlugGenerator:new(npc, c.gen, false) end
    if u.task == "fix" then
        local scrap = itemsOf(npc, isScrap)[1]
        if not scrap then return nil, "lack" end
        toHand(npc, scrap)
        c.fixTries = (c.fixTries or 0) + 1
        return ISFixGenerator:new(npc, c.gen)
    end
    if u.task == "take" then
        npc:setPrimaryHandItem(nil)
        npc:setSecondaryHandItem(nil)
        return ISTakeGenerator:new(npc, c.gen)
    end
    -- drop: out of her hands onto the spot, where the game makes it a generator again
    if not npc:getInventory():contains(u.item) then return nil, "no" end
    npc:setPrimaryHandItem(nil)
    npc:setSecondaryHandItem(nil)
    return ISDropWorldItemAction:new(npc, u.item, u.sq, 0.5, 0.5, 0, 0, false)
end

local function genState(g)
    if not g then return "" end
    return string.format(" (fuel %.0f%%, condition %d%%, %s, %s)", g:getFuelPercentage(), g:getCondition(),
        g:isConnected() and "connected" or "not connected", g:isActivated() and "running" or "off")
end

-- The generator now standing on the spot (the dropped item became one).
local function genOn(sq)
    if not sq then return nil end
    local objects = sq:getObjects()
    for i = 0, objects:size() - 1 do
        if instanceof(objects:get(i), "IsoGenerator") then return objects:get(i) end
    end
    return nil
end

function GenKind.check(c, npc, u)
    local g = c.gen
    local ok
    if u.task == "on" then ok = g:isActivated()
    elseif u.task == "off" then ok = not g:isActivated()
    elseif u.task == "connect" then ok = g:isConnected()
    elseif u.task == "disconnect" then ok = not g:isConnected()
    elseif u.task == "fix" then ok = g:getCondition() > c.condBefore or g:getCondition() >= 100
    elseif u.task == "take" then ok = carriedGen(npc) ~= nil
    else
        ok = not npc:getInventory():contains(u.item)
        if ok then c.gen = genOn(u.sq) end
    end
    if not ok then return false end
    local words = { on = "turned the generator on", off = "turned the generator off", connect = "connected the generator",
        disconnect = "disconnected the generator", take = "picked the generator up (it fills both hands)",
        drop = "set the generator down at the spot" }
    c.steps = c.steps or {}
    if u.task == "fix" then
        c.summary = "fixed the generator from " .. c.condBefore .. "% to " .. g:getCondition() .. "% condition"
    else
        table.insert(c.steps, words[u.task])
        c.summary = table.concat(c.steps, ", then ")
    end
    -- The job's own goal reached: done (the steps before it, like turning it off to move it, are on the way).
    local goal = { on = "on", off = "off", connect = "connect", disconnect = "disconnect", take = "take", move = "drop" }
    if goal[c.task] == u.task or (c.task == "fix" and (g:getCondition() >= 100 or countOf(npc, isScrap) == 0)) then
        c.done = c.done + 1
        c.summary = c.summary .. genState(c.gen)
    end
    tell("working", c.summary)
    return true
end

local LightKind, RepairKind, JournalKind, DropKind, CleanKind, UnbarKind   -- each made in its own block below (Kahlua: 200 locals at most)

-- ---------------------------------------------------------------- lights
-- (2026-11-25, job list: electrical) The light switches of the room she is in, or of a whole building on her
-- floor, turned on or off with the game's own action (ISToggleLightAction), standing on the room side of each.
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local LIGHT_TILES = 30

local function switchStands(light)
    local props = light:getSprite() and light:getSprite():getProperties()
    local dir
    if props and props:has(IsoFlagType.attachedN) then dir = IsoDirections.N
    elseif props and props:has(IsoFlagType.attachedS) then dir = IsoDirections.S
    elseif props and props:has(IsoFlagType.attachedW) then dir = IsoDirections.W
    elseif props and props:has(IsoFlagType.attachedE) then dir = IsoDirections.E end
    local npc = her()
    if dir and npc then
        local ok, adj = pcall(function() return AdjacentFreeTileFinder.FindEdge(light:getSquare(), dir, npc, true) end)
        if ok and adj then return adj:getX() .. "," .. adj:getY() .. "," .. adj:getZ() end
    end
    return squareStands(light:getSquare())
end

LightKind = { noun = "lights", countsItself = true }

function LightKind.start(c, npc)
    local task, where, key = tostring(c.arg or ""):match("^(%a+)|(%a*)|(.*)$")
    if not task then return "something went wrong" end
    c.on = task == "on"
    c.limit, c.wanted = 99, 99
    -- Her own flashlight: no switch to walk to.
    if where == "flashlight" then
        local why = npc:flashlight(c.on)
        if why ~= "" then return why end
        c.flash = "switched your flashlight " .. (c.on and "on" or "off")
        c.switches, c.switched = {}, 0
        return nil
    end
    local mine = npc:getCurrentSquare()
    local building = mine and mine:getBuilding()
    local room = mine and mine:getRoom()
    if key ~= "" then
        building = npc:buildingByKey(key)
        room = nil
        if not building then return "you cannot find that building" end
    end
    -- Outside in the yard, at home (her timetable: "lights off at 21:00", 2026-12-13): the house of home.
    local homeHouse = false
    if not building and key == "" and LLMNPC_Home and LLMNPC_Home.building and LLMNPC_Home.at(npc) then
        building = LLMNPC_Home.building()
        homeHouse = building ~= nil
    end
    if not building then return "you are not inside a building: say which one" end
    c.room = (where == "room") and room or nil
    if where == "room" and not room then return "you are not in a room" end
    c.switches = {}
    local cx, cy, z = math.floor(npc:getX()), math.floor(npc:getY()), math.floor(npc:getZ())
    if key ~= "" or homeHouse then
        local def = building:getDef()
        cx, cy = math.floor((def:getX() + def:getX2()) / 2), math.floor((def:getY() + def:getY2()) / 2)
    end
    for dx = -LIGHT_TILES, LIGHT_TILES do
        for dy = -LIGHT_TILES, LIGHT_TILES do
            local sq = getCell():getGridSquare(cx + dx, cy + dy, z)
            if sq and sq:getBuilding() == building and (not c.room or sq:getRoom() == c.room) then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    local o = objects:get(i)
                    if instanceof(o, "IsoLightSwitch") then c.switches[#c.switches + 1] = o end
                end
            end
        end
    end
    if #c.switches == 0 then return "there are no light switches " .. (c.room and "in this room" or "in that building on your floor") end
    c.switched = 0
    return nil
end

function LightKind.next(c, npc)
    if c.flash then
        c.summary = c.flash
        return nil, ""
    end
    local mine = npc:getCurrentSquare()
    local best, bestGap
    for _, o in ipairs(c.switches) do
        if not c.skip[o] and o:getObjectIndex() ~= -1 and o:isActivated() ~= c.on and o:canSwitchLight() then
            local gap = (o:getX() - npc:getX()) ^ 2 + (o:getY() - npc:getY()) ^ 2
            if not bestGap or gap < bestGap then best, bestGap = o, gap end
        end
    end
    local state = c.on and "on" or "off"
    c.summary = c.switched > 0 and ("switched " .. c.switched .. " light" .. (c.switched == 1 and "" or "s") .. " " .. state
        .. (c.room and " in this room" or " in the building")) or ""
    if not best then
        if c.switched > 0 then return nil, "" end
        return nil, "the lights " .. (c.room and "in this room" or "there") .. " are all " .. state .. " already"
            .. (c.on and " (or have no power or bulb)" or "")
    end
    return { o = best, light = best, stands = switchStands(best), lacks = {} }
end

function LightKind.action(c, npc, u)
    return ISToggleLightAction:new(npc, u.light)
end

function LightKind.check(c, npc, u)
    if u.light:isActivated() ~= c.on then return false end
    c.switched = c.switched + 1
    c.done = c.done + 1
    tell("working", "switched " .. c.switched)
    return true
end
end)

-- ---------------------------------------------------------------- repairing things
-- (2026-11-26, job list) What she carries or wears, with the game's own repairs: a worn weapon or tool with
-- what its repair options take (glue, duct tape, a screw...: ISFixAction over FixingManager, the best option she
-- has the things and the skill for, once each job), and holes in clothes patched with fabric, thread and a needle
-- (ISRepairClothing). What fixes a thing is fetched from the containers nearby when she has none.
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local function skillsMet(npc, fixer)
    local skills = fixer:getFixerSkills()
    if not skills then return true end
    for j = 0, skills:size() - 1 do
        local s = skills:get(j)
        if npc:getPerkLevel(Perks.FromString(s:getSkillName())) < s:getSkillLevel() then return false end
    end
    return true
end

-- The best repair she can do on this item now: fixingNum, fixerNum, percent (or nil), and a test for any fixer item.
local function bestFix(npc, item)
    local fixes = FixingManager.getFixes(item)
    if not fixes or fixes:isEmpty() then return nil end
    local names = {}
    local best, bestI, bestJ
    for i = 0, fixes:size() - 1 do
        local fixing = fixes:get(i)
        local fixers = fixing:getFixers()
        for j = 0, fixers:size() - 1 do
            local fixer = fixers:get(j)
            if skillsMet(npc, fixer) then
                names[fixer:getFixerName()] = true
                local okGlobal = not fixing:getGlobalItem() or fixing:haveGlobalItem(npc)
                if okGlobal and fixing:haveThisFixer(npc, fixer, item) and fixing:countUses(npc, fixer, item) >= fixer:getNumberOfUse() then
                    local pct = FixingManager.getCondRepaired(item, npc, fixing, fixer)
                    if not best or pct > best then best, bestI, bestJ = pct, i, j end
                end
            end
        end
    end
    local test = function(it) return names[it:getType()] or names[it:getFullType()] or false end
    return bestI, bestJ, best, test, next(names) ~= nil
end

local function isThread(item) return item:getType() == "Thread" or item:hasTag(ItemTag.THREAD) end
local function isNeedle(item) return item:getType() == "Needle" or item:hasTag(ItemTag.SEWING_NEEDLE) end
local FABRIC_OF = { Cotton = "RippedSheets", Denim = "DenimStrips", Leather = "LeatherStrips" }
local function isFabric(item) return item:getType() == "RippedSheets" or item:getType() == "DenimStrips" or item:getType() == "LeatherStrips" end

local function fabricFor(npc, clothing)
    local want = FABRIC_OF[clothing:getFabricType() or ""]
    local any
    for _, it in ipairs(itemsOf(npc, isFabric)) do
        if it:getType() == want then return it end
        any = any or it
    end
    return any
end

-- The first hole without a patch: its body part, or nil.
local function holeIn(clothing)
    if not clothing:getFabricType() then return nil end
    local parts = clothing:getCoveredParts()
    for i = 0, parts:size() - 1 do
        local part = parts:get(i)
        if (clothing:getVisual():getHole(part) or 0) > 0 and not clothing:getPatchType(part) then return part end
    end
    return nil
end

-- In 42 most repairs are crafting recipes (category Repair: fix with duct tape, glue, epoxy...): the damaged
-- thing is the recipe's kept input. Those that take this item, each with that input.
local function validFor(input, item, npc)
    local ok, yes = pcall(function() return CraftRecipeManager.isItemValidForInputScript(input, item, npc) end)
    return ok and yes
end

local repairList = nil   -- the game's Repair recipes, looked up once
local function repairRecipes(npc, item)
    local out = {}
    if not repairList then
        repairList = {}
        local all = getScriptManager():getAllCraftRecipes()
        for i = 0, all:size() - 1 do
            if all:get(i):getCategory() == "Repair" then repairList[#repairList + 1] = all:get(i) end
        end
    end
    for _, r in ipairs(repairList) do
        do
            local ins = r:getInputs()
            for k = 0, ins:size() - 1 do
                local input = ins:get(k)
                if input:getResourceType() == ResourceType.Item and input:isKeep() and validFor(input, item, npc) then
                    out[#out + 1] = { recipe = r, input = input }
                    break
                end
            end
        end
    end
    return out
end

local function herContainers(npc)
    local list = ArrayList.new()
    list:add(npc:getInventory())
    for _, bag in ipairs(itemsOf(npc, function(i) return instanceof(i, "InventoryContainer") end)) do list:add(bag:getInventory()) end
    return list
end

-- The game's crafting logic for this repair, the damaged thing set as its kept input, the rest filled in by itself.
local function repairLogic(npc, item, cand, surface)
    local logic = HandcraftLogic.new(npc, nil, surface)
    logic:setContainers(herContainers(npc))
    logic:setRecipe(cand.recipe)
    logic:setManualSelectInputs(true)
    logic:autoPopulateInputs()
    local only = ArrayList.new()
    only:add(item)
    logic:setManualInputsFor(cand.input, only)
    return logic
end

local function surfaceNear(npc, tiles)
    local mine = npc:getCurrentSquare()
    if not mine then return nil end
    local best, bestGap
    for dx = -tiles, tiles do
        for dy = -tiles, tiles do
            local sq = getCell():getGridSquare(mine:getX() + dx, mine:getY() + dy, mine:getZ())
            local objects = sq and sq:getObjects()
            for i = 0, (objects and objects:size() or 0) - 1 do
                local o = objects:get(i)
                if o:isGenericCraftingSurface() and (not bestGap or dx * dx + dy * dy < bestGap) then best, bestGap = o, dx * dx + dy * dy end
            end
        end
    end
    return best
end

local function needsFix(item)
    if instanceof(item, "Clothing") or item:isBroken() or item:getCondition() >= item:getConditionMax() then return false end
    local fixes = FixingManager.getFixes(item)
    return (fixes and not fixes:isEmpty()) or #repairRecipes(her(), item) > 0
end

RepairKind = { noun = "repairs", countsItself = true }

function RepairKind.start(c, npc)
    c.what = tostring(c.arg or ""):lower()
    c.clothesOnly = c.what == "clothes" or c.what == "clothing"
    c.limit, c.wanted = c.wanted, 99
    c.fixed, c.patched, c.notes = {}, {}, {}
    c.triedFix = {}
    return nil
end

local function repairTargets(c, npc)
    local out = {}
    local function named(it)
        return c.what == "" or c.clothesOnly or npc:haulWants(it, c.what)
    end
    for _, it in ipairs(itemsOf(npc, function(i) return true end)) do
        if not c.skip[it] and named(it) then
            if instanceof(it, "Clothing") and holeIn(it) then out[#out + 1] = it
            elseif not c.clothesOnly and needsFix(it) and not c.triedFix[it] then out[#out + 1] = it end
        end
    end
    -- What she wears is in her inventory too; worn clothes first, then the rest.
    table.sort(out, function(a, b)
        local wa = npc:isEquippedClothing(a) and 0 or 1
        local wb = npc:isEquippedClothing(b) and 0 or 1
        return wa < wb
    end)
    return out
end

local function repairSummary(c)
    local parts = {}
    for _, f in ipairs(c.fixed) do parts[#parts + 1] = f end
    local holes = {}
    for name, n in pairs(c.patched) do holes[#holes + 1] = n .. " hole" .. (n == 1 and "" or "s") .. " in " .. name end
    if #holes > 0 then parts[#parts + 1] = "patched " .. table.concat(holes, ", ") end
    for _, n in ipairs(c.notes) do parts[#parts + 1] = n end
    return table.concat(parts, "; ")
end

function RepairKind.next(c, npc)
    c.summary = repairSummary(c)
    if c.done >= c.limit then return nil, "" end
    local targets = repairTargets(c, npc)
    local item = targets[1]
    if not item then
        if c.done > 0 or #c.notes > 0 then return nil, "" end
        return nil, c.what == "" and "nothing you carry or wear needs a repair you can do"
            or ("nothing like that (" .. c.what .. ") needs a repair you can do")
    end
    if instanceof(item, "Clothing") then
        local part = holeIn(item)
        return { o = tostring(item) .. tostring(part), item = item, part = part, task = "patch", stands = "",
            lacks = { { "a needle", isNeedle, 1 }, { "thread", isThread, 1 }, { "fabric to patch with (ripped sheets, denim or leather strips)", isFabric, 1 } } }
    end
    -- A repair recipe (tape, glue...): the first she has everything for, else fetch for the first.
    local cands = repairRecipes(npc, item)
    if #cands > 0 then
        local pick
        for _, cand in ipairs(cands) do
            local ok, done = pcall(function() return repairLogic(npc, item, cand, nil):areAllInputItemsSatisfied() end)
            if ok and done then pick = cand break end
        end
        if not pick then
            local tests = {}
            for _, cand in ipairs(cands) do
                local ins = cand.recipe:getInputs()
                for k = 0, ins:size() - 1 do
                    local input = ins:get(k)
                    if input ~= cand.input and input:getResourceType() == ResourceType.Item then tests[#tests + 1] = input end
                end
            end
            local any = function(it)
                for _, input in ipairs(tests) do if validFor(input, it, npc) then return true end end
                return false
            end
            return { o = item, item = item, task = "craft", stands = "",
                lacks = { { "something to repair the " .. item:getDisplayName() .. " with (duct tape, glue, adhesive tape...)", any, 1 } } }
        end
        local stands = ""
        if pick.recipe:isAnySurfaceCraft() then
            local s = surfaceNear(npc, 15)
            if not s then
                c.skip[item] = true
                table.insert(c.notes, "there is no table or counter near you to repair the " .. item:getDisplayName() .. " on")
                return RepairKind.next(c, npc)
            end
            stands = standsAround(s:getSquare(), true)
        end
        return { o = item, item = item, task = "craft", cand = pick, stands = stands, lacks = {} }
    end
    local i, j, pct, test, any = bestFix(npc, item)
    if not any then
        c.skip[item] = true
        table.insert(c.notes, "your skill is too low to repair the " .. item:getDisplayName())
        return RepairKind.next(c, npc)
    end
    if not i then
        return { o = item, item = item, task = "fix", stands = "", lacks = { { "something to repair the " .. item:getDisplayName() .. " with", test, 1 } } }
    end
    return { o = item, item = item, task = "fix", fixingNum = i, fixerNum = j, stands = "", lacks = {} }
end

function RepairKind.action(c, npc, u)
    if not npc:getInventory():containsRecursive(u.item) then return nil, "no" end
    if u.task == "patch" then
        local needle, thread, fabric = itemsOf(npc, isNeedle)[1], itemsOf(npc, isThread)[1], fabricFor(npc, u.item)
        if not needle or not thread or not fabric then return nil, "lack" end
        toHand(npc, needle) toHand(npc, thread) toHand(npc, fabric)
        if not npc:isEquippedClothing(u.item) then toHand(npc, u.item) end
        u.holesBefore = u.item:getHolesNumber()
        return ISRepairClothing:new(npc, u.item, u.part, fabric, thread, needle)
    end
    if u.task == "craft" then
        if not u.cand then return nil, "lack" end
        local surface = u.cand.recipe:isAnySurfaceCraft() and surfaceNear(npc, 2) or nil
        local logic = repairLogic(npc, u.item, u.cand, surface)
        if not logic:canPerformCurrentRecipe() then return nil, "lack" end
        u.condBefore = u.item:getCondition()
        u.fixerName = u.cand.recipe:getTranslationName()
        c.triedFix[u.item] = true
        return ISHandcraftAction.FromLogic(logic)
    end
    if not u.fixingNum then
        local i, j = bestFix(npc, u.item)
        if not i then return nil, "lack" end
        u.fixingNum, u.fixerNum = i, j
    end
    toHand(npc, u.item)
    local fixing = FixingManager.getFixes(u.item):get(u.fixingNum)
    local fixer = fixing:getFixers():get(u.fixerNum)
    local items = fixing:getRequiredItems(npc, fixer, u.item)
    if not items then return nil, "lack" end
    for k = 0, items:size() - 1 do toHand(npc, items:get(k)) end
    u.condBefore = u.item:getCondition()
    local fixerType = fixer:getFixerName():find(".", 1, true) and fixer:getFixerName() or (fixing:getModule():getName() .. "." .. fixer:getFixerName())
    u.fixerName = "with " .. (getItemNameFromFullType(fixerType) or fixer:getFixerName())
    c.triedFix[u.item] = true
    return ISFixAction:new(npc, u.item, u.fixingNum, u.fixerNum)
end

function RepairKind.check(c, npc, u)
    local name = u.item:getDisplayName()
    if u.task == "patch" then
        if u.item:getPatchType(u.part) then
            c.patched[name] = (c.patched[name] or 0) + 1
            c.done = c.done + 1
        else
            -- That garment again would find the same hole: left as it is (a failed try, or something in the way).
            c.skip[u.item] = true
            table.insert(c.notes, "you could not patch the " .. name)
            return true
        end
    else
        local now = u.item:getCondition()
        if now > (u.condBefore or now) then
            table.insert(c.fixed, string.format("repaired the %s (%s; condition %d to %d of %d)", name, u.fixerName,
                u.condBefore, now, u.item:getConditionMax()))
        else
            table.insert(c.notes, "the repair of the " .. name .. " (" .. tostring(u.fixerName) .. ") failed" .. (now < (u.condBefore or now) and " and made it worse" or ""))
        end
        c.done = c.done + 1
    end
    c.summary = repairSummary(c)
    tell("working", c.summary)
    return true
end
end)

-- ---------------------------------------------------------------- her journal
-- (2026-11-25: "writing a journal would be fun") Once a day, in a quiet evening, she writes a few lines of her own
-- in a journal, notebook or diary she carries, with a pen or pencil: one entry a page, in the game's own pages (the
-- player reads them with the game's Read option). The words are her brain's (the journal step). The game has a
-- journal-writing animation no action of its own uses (Bob_IdleWriteJournal): our anim set plays it
-- (AnimSets/player/actions/LLMNPC_WriteJournal.xml). Without a journal or a pen she asks him for one, twice at most,
-- when it is quiet and she knows him a little.
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local JOURNAL_FROM_HOUR, JOURNAL_TO_HOUR = 18, 23
local JOURNAL_ASK_MOST, JOURNAL_ASK_EVERY_HOURS, JOURNAL_ASK_AFFINITY = 2, 24, 3
local JOURNAL_QUIET_TILES = 15
local JOURNAL_PAGE_CHARS = 1100     -- the game's page: 15 lines of 80

local function isPen(item)
    return item:hasTag(ItemTag.WRITE) or item:hasTag(ItemTag.PEN) or item:hasTag(ItemTag.PENCIL)
        or item:hasTag(ItemTag.BLUE_PEN) or item:hasTag(ItemTag.RED_PEN) or item:hasTag(ItemTag.GREEN_PEN)
end

local function freePage(book)
    for i = 1, book:getPageToWrite() do
        local page = book:seePage(i)
        if not page or page == "" then return i end
    end
    return nil
end

local function isJournal(item)
    return instanceof(item, "Literature") and item:canBeWrite() and freePage(item) ~= nil
end

-- Her own journal first (one she has written in), then any with room.
local function journalOf(npc)
    local best
    for _, it in ipairs(itemsOf(npc, isJournal)) do
        if not it:isEmptyPages() then return it end
        best = best or it
    end
    return best
end

LLMNPC_WriteAction = ISBaseTimedAction:derive("LLMNPC_WriteAction")

function LLMNPC_WriteAction:isValid()
    return self.character:getInventory():containsRecursive(self.book) and self.character:getInventory():containsRecursive(self.pen)
end
function LLMNPC_WriteAction:waitToStart() return false end
function LLMNPC_WriteAction:update()
    self.character:setMetabolicTarget(Metabolics.SeatedResting)
end
function LLMNPC_WriteAction:start()
    self:setActionAnim("LLMNPCWriteJournal")
    self:setOverrideHandModels(self.pen, self.book)
    self.character:playSound("OpenBook")
end
function LLMNPC_WriteAction:stop()
    self.character:playSound("CloseBook")
    ISBaseTimedAction.stop(self)
end
function LLMNPC_WriteAction:perform()
    self.character:playSound("CloseBook")
    ISBaseTimedAction.perform(self)
end
function LLMNPC_WriteAction:complete()
    local page = freePage(self.book)
    if not page then return false end
    self.book:addPage(page, self.text)
    self.written = page
    return true
end
function LLMNPC_WriteAction:getDuration() return self.time end
function LLMNPC_WriteAction:new(character, book, pen, text)
    local o = ISBaseTimedAction.new(self, character)
    o.book, o.pen, o.text = book, pen, text
    o.time = math.min(1800, 400 + #text * 2)
    o.maxTime = o:getDuration()
    o.stopOnWalk, o.stopOnRun = true, true
    return o
end

local function journalRecord()
    return ModData.getOrCreate("LLMNPC_Journal")
end

local function today()
    return math.floor(getGameTime():getWorldAgeHours() / 24)
end

local function dateWords()
    local months = { "January", "February", "March", "April", "May", "June", "July", "August", "September",
        "October", "November", "December" }
    local gt = getGameTime()
    return months[gt:getMonth() + 1] .. " " .. (gt:getDay() + 1)
end

JournalKind = { noun = "journal entries", countsItself = true }

function JournalKind.start(c, npc)
    c.text = tostring(c.arg or "")
    if c.text == "" then return "there is nothing to write" end
    -- Today's date, whatever her brain wrote: asked to write outside the evening it was never told the date, and
    -- dated two entries of one day July 9th and August 15th (2026-11-26).
    local months = { January = 1, February = 1, March = 1, April = 1, May = 1, June = 1, July = 1, August = 1,
        September = 1, October = 1, November = 1, December = 1 }
    local month, rest = c.text:match("^%s*(%a+)%s+%d+%a*[%.,:;]?%s*(.*)$")
    if month and months[month] then c.text = rest end
    c.text = dateWords() .. ". " .. c.text
    c.limit, c.wanted = 1, 1
    if npc:tooDarkToRead() then return "it is too dark to write here" end
    return nil
end

function JournalKind.next(c, npc)
    if c.done >= 1 then return nil, "" end
    local book = journalOf(npc)
    local pen = itemsOf(npc, isPen)[1]
    if not book or not pen then
        if not book and not pen then return nil, "you have no journal or notebook with empty pages, and no pen or pencil" end
        return nil, not book and "you have no journal or notebook with empty pages" or "you have no pen or pencil"
    end
    return { o = book, book = book, pen = pen, stands = "", lacks = {} }
end

function JournalKind.action(c, npc, u)
    toHand(npc, u.book)
    toHand(npc, u.pen)
    local text = c.text
    if #text > JOURNAL_PAGE_CHARS then text = text:sub(1, JOURNAL_PAGE_CHARS) end
    -- Her journal is hers: named once, the first time she writes in it.
    if u.book:isEmptyPages() and not u.book:isCustomName() then
        u.book:setName(npc:getDescriptor():getForename() .. "'s Journal")
        u.book:setCustomName(true)
    end
    c.action = LLMNPC_WriteAction:new(npc, u.book, u.pen, text)
    return c.action
end

function JournalKind.check(c, npc, u)
    local page = c.action and c.action.written
    if not page then return false end
    c.done = 1
    journalRecord().writtenDay = today()
    u.book:getModData().llmnpcJournal = true
    local left = 0
    for i = page + 1, u.book:getPageToWrite() do
        if (u.book:seePage(i) or "") == "" then left = left + 1 end
    end
    c.summary = "wrote today's entry on page " .. page .. " of " .. u.book:getName()
        .. (left == 0 and " (it is full now)" or " (" .. left .. " pages left)")
    tell("working", c.summary)
    return true
end

local function quietAround(npc)
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do
        local z = list:get(i)
        if not z:isDead() and not LLMNPC_Others.is(z) and math.abs(z:getX() - npc:getX()) <= JOURNAL_QUIET_TILES and math.abs(z:getY() - npc:getY()) <= JOURNAL_QUIET_TILES then
            return false
        end
    end
    return true
end

-- For her brain, each state write: "write:<day>:<date>" when it is time for today's entry, "ask:<n>" when she may
-- ask him for a journal and a pen, else "".
local JOURNAL_ASK_AFTER_HOURS = 24
local journalAskShown, journalAskUntil = nil, 0
function Work.journalState(player)
    local npc = her()
    if not npc or not player or npc:isDead() then return "" end
    local record = journalRecord()
    if journalAskShown and getTimestampMs() < journalAskUntil then return journalAskShown end
    journalAskShown = nil
    if cur or npc:inFight() or npc:sleepingNow() or npc:downPhase() ~= "up" or npc:getVehicle() then return "" end
    if not quietAround(npc) then return "" end
    local hour = getGameTime():getHour()
    local book, pen = journalOf(npc), itemsOf(npc, isPen)[1]
    if book and pen then
        if hour >= JOURNAL_FROM_HOUR and hour <= JOURNAL_TO_HOUR and record.writtenDay ~= today() and not npc:tooDarkToRead() then
            return "write:" .. today() .. ":" .. dateWords()
        end
        return ""
    end
    -- No journal or no pen: ask him, now and then, twice at most.
    local level = LLMNPC_Affinity and LLMNPC_Affinity.level() or 0
    if level < JOURNAL_ASK_AFFINITY or (record.asks or 0) >= JOURNAL_ASK_MOST then return "" end
    if math.abs(player:getX() - npc:getX()) > 8 or math.abs(player:getY() - npc:getY()) > 8 then return "" end
    local hours = getGameTime():getWorldAgeHours()
    if record.askAt and hours - record.askAt < JOURNAL_ASK_EVERY_HOURS then return "" end
    -- Not as she joins him (2026-12-16: asked in her first line with him, it did not fit the moment): a quiet
    -- evening, a day or more in.
    if hour < JOURNAL_FROM_HOUR or hour > JOURNAL_TO_HOUR then return "" end
    local joined = LLMNPC_Link and LLMNPC_Link.saved and LLMNPC_Link.saved().joinedHours
    if joined and hours - joined < JOURNAL_ASK_AFTER_HOURS then return "" end
    record.asks = (record.asks or 0) + 1
    record.askAt = hours
    journalAskShown = "ask:" .. record.asks .. ":" .. (book and "pen" or pen and "journal" or "both")
    -- Shown for a few seconds of state writes, so her brain surely hears it once.
    journalAskUntil = getTimestampMs() + 5000
    return journalAskShown
end
end)

-- ---------------------------------------------------------------- dropping things
-- (2026-11-25: "I asked her to drop but she didn't actually do it") What she carries set down on the floor where
-- she stands, with the game's own drop (ISDropWorldItemAction). What he names, or "heavy": the heaviest first until
-- she carries no heavy load, or "everything". Never what she wears; the weapon in her hand only when he names it.
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local function droppable(npc, item, named)
    if npc:getWornItems() and npc:getWornItems():contains(item) then return false end
    if instanceof(item, "AnimalInventoryItem") and not named then return false end
    if npc:isEquipped(item) and not named then return false end
    return true
end

DropKind = { noun = "things", countsItself = true }

function DropKind.start(c, npc)
    c.what = tostring(c.arg or ""):lower()
    c.heavy = c.what == "heavy"
    c.everything = c.what == "" or c.what == "everything" or c.what == "all"
    c.limit, c.wanted = c.wanted, 99
    c.names = {}
    -- Several kinds: the count is for each kind, as with give and take ("drop two bandages and two apples" dropped
    -- two things in all, both bandages, 2026-12-16).
    c.kinds, c.dropped = {}, {}
    if not c.heavy and not c.everything then
        for word in string.gmatch(c.what, "[^,]+") do
            word = word:match("^%s*(.-)%s*$")
            if word ~= "" then c.kinds[#c.kinds + 1] = word end
        end
    end
    if c.heavy and npc:getInventory():getCapacityWeight() <= npc:getMaxWeight() then
        return string.format("you carry no heavy load (%.1f of the %.1f you can): nothing needs dropping. To make room for one heavy thing, drop things by name",
            npc:getInventory():getCapacityWeight(), npc:getMaxWeight())
    end
    return nil
end

local function dropSummary(c, npc)
    if #c.names == 0 then return "" end
    local count, order = {}, {}
    for _, n in ipairs(c.names) do
        if not count[n] then order[#order + 1] = n end
        count[n] = (count[n] or 0) + 1
    end
    local parts = {}
    for _, n in ipairs(order) do parts[#parts + 1] = count[n] == 1 and n or (n .. " x" .. count[n]) end
    return "dropped " .. table.concat(parts, ", ", 1, math.min(#parts, 8)) .. (#parts > 8 and ", and more" or "")
        .. " on the floor where you stand (you carry " .. string.format("%.0f of the %.0f kg", npc:getInventory():getCapacityWeight(),
        npc:getMaxWeight()) .. " you carry without a heavy load)"
end

function DropKind.next(c, npc)
    c.summary = dropSummary(c, npc)
    local pick, kind
    if #c.kinds > 1 then
        for _, word in ipairs(c.kinds) do
            if not pick and (c.dropped[word] or 0) < c.limit then
                for _, it in ipairs(itemsOf(npc, function(i) return droppable(npc, i, true) and npc:haulWants(i, word) end)) do
                    if not c.skip[it] then pick, kind = it, word break end
                end
            end
        end
    elseif c.done >= c.limit then
        return nil, ""
    elseif c.heavy then
        if npc:getInventory():getCapacityWeight() <= npc:getMaxWeight() then return nil, "" end
        for _, it in ipairs(itemsOf(npc, function(i) return droppable(npc, i, false) end)) do
            if not c.skip[it] and (not pick or it:getUnequippedWeight() > pick:getUnequippedWeight()) then pick = it end
        end
    else
        for _, it in ipairs(itemsOf(npc, function(i)
            return droppable(npc, i, not c.everything) and (c.everything or npc:haulWants(i, c.what))
        end)) do
            if not c.skip[it] then pick = it break end
        end
    end
    if not pick then
        if c.done > 0 then return nil, "" end
        return nil, c.heavy and "you have nothing you can drop" or ("you carry nothing like that (" .. c.what .. ")")
    end
    return { o = pick, item = pick, kind = kind, stands = "", lacks = {} }
end

function DropKind.action(c, npc, u)
    if not npc:getInventory():containsRecursive(u.item) then return nil, "no" end
    if npc:getPrimaryHandItem() == u.item then npc:setPrimaryHandItem(nil) end
    if npc:getSecondaryHandItem() == u.item then npc:setSecondaryHandItem(nil) end
    toHand(npc, u.item)
    return ISDropWorldItemAction:new(npc, u.item, npc:getCurrentSquare(), ZombRandFloat(0.2, 0.8), ZombRandFloat(0.2, 0.8), 0, 0, false)
end

function DropKind.check(c, npc, u)
    if npc:getInventory():containsRecursive(u.item) then return false end
    c.done = c.done + 1
    if u.kind then c.dropped[u.kind] = (c.dropped[u.kind] or 0) + 1 end
    table.insert(c.names, u.item:getDisplayName())
    c.summary = dropSummary(c, npc)
    tell("working", c.summary)
    return true
end
end)

-- ---------------------------------------------------------------- cleaning
-- (2026-11-26, job list: the game's Clean Blood and Clean Graffiti) Blood and grime off floors and walls with
-- bleach or cleaning liquid (ISCleanBlood), graffiti with petrol (ISCleanGraffiti), each with a mop, broom, towel or
-- cloth: the squares of the room or the building she is in on her floor, or around her outdoors, nearest first.
section(function()   -- its own function: the game counts every local of a do-block in the main chunk
local CLEAN_TILES_OUTSIDE, CLEAN_TILES_INSIDE = 8, 25

local function isScrubber(item) return item:hasTag(ItemTag.CLEAN_STAINS) and not item:isBroken() end
local function isBleach(item)
    local fc = item:getFluidContainer()
    return fc ~= nil and (fc:contains(Fluid.Bleach) or fc:contains(Fluid.CleaningLiquid)) and fc:getAmount() >= ZomboidGlobals.CleanBloodBleachAmount
end
local function isGraffitiCleaner(item)
    local fc = item:getFluidContainer()
    return fc ~= nil and fc:contains(Fluid.Petrol) and fc:getAmount() >= ZomboidGlobals.CleanGraffitiPetrolAmount
end

CleanKind = { noun = "squares", countsItself = true }

function CleanKind.start(c, npc)
    local task, where, key = tostring(c.arg or ""):match("^(%a+)|(%a*)|(.*)$")
    if not task then return "something went wrong" end
    c.graffiti = task == "graffiti"
    c.limit, c.wanted = c.wanted, 99
    local mine = npc:getCurrentSquare()
    local building, room = mine and mine:getBuilding(), mine and mine:getRoom()
    if key ~= "" then
        building, room = npc:buildingByKey(key), nil
        if not building then return "you cannot find that building" end
    end
    local cx, cy, z = math.floor(npc:getX()), math.floor(npc:getY()), math.floor(npc:getZ())
    local tiles = building and CLEAN_TILES_INSIDE or CLEAN_TILES_OUTSIDE
    if key ~= "" then
        local def = building:getDef()
        cx, cy = math.floor((def:getX() + def:getX2()) / 2), math.floor((def:getY() + def:getY2()) / 2)
    end
    local onlyRoom = where == "room" and room or nil
    c.squares = {}
    for dx = -tiles, tiles do
        for dy = -tiles, tiles do
            local sq = getCell():getGridSquare(cx + dx, cy + dy, z)
            if sq and (not building or sq:getBuilding() == building) and (not onlyRoom or sq:getRoom() == onlyRoom)
                    and (c.graffiti and sq:haveGraffiti() or not c.graffiti and sq:haveStains()) then
                c.squares[#c.squares + 1] = sq
            end
        end
    end
    local what = c.graffiti and "graffiti" or "blood or grime"
    if #c.squares == 0 then
        return "there is no " .. what .. " to clean " .. (onlyRoom and "in this room" or building and "in that building on your floor" or "around you")
    end
    return nil
end

function CleanKind.next(c, npc)
    local n = c.done
    c.summary = n > 0 and ((c.graffiti and "cleaned the graffiti off " or "cleaned the blood and grime off ") .. n .. " square" .. (n == 1 and "" or "s")) or ""
    if c.done >= c.limit then return nil, "" end
    local best, bestGap
    for _, sq in ipairs(c.squares) do
        local dirty = c.graffiti and sq:haveGraffiti() or (not c.graffiti and sq:haveStains())
        if dirty and not c.skip[sq] then
            local gap = (sq:getX() - npc:getX()) ^ 2 + (sq:getY() - npc:getY()) ^ 2
            if not bestGap or gap < bestGap then best, bestGap = sq, gap end
        end
    end
    if not best then return nil, "" end
    local lacks = { { "a mop, broom, towel or cloth", isScrubber, 1 } }
    lacks[2] = c.graffiti and { "petrol to scrub graffiti with", isGraffitiCleaner, 1 } or { "bleach or cleaning liquid", isBleach, 1 }
    return { o = best, sq = best, stands = squareStands(best), lacks = lacks }
end

function CleanKind.action(c, npc, u)
    local tool = itemsOf(npc, isScrubber)[1]
    local cleaner = itemsOf(npc, c.graffiti and isGraffitiCleaner or isBleach)[1]
    if not tool or not cleaner then return nil, "lack" end
    toHand(npc, tool)
    toHand(npc, cleaner)
    if instanceof(tool, "HandWeapon") and tool:isTwoHandWeapon() then equip(npc, tool, tool) else equip(npc, tool, cleaner) end
    if c.graffiti then return ISCleanGraffiti:new(npc, u.sq, cleaner) end
    return ISCleanBlood:new(npc, u.sq, cleaner)
end

function CleanKind.check(c, npc, u)
    local clean = c.graffiti and not u.sq:haveGraffiti() or (not c.graffiti and not u.sq:haveStains())
    if not clean then return false end
    c.done = c.done + 1
    tell("working", "cleaned " .. c.done)
    return true
end
end)

-- ---------------------------------------------------------------- taking down barricades
-- (2026-11-26, job list) The game's own Remove Barricade (ISUnbarricadeAction): a plank at a time with a hammer
-- or crowbar (the planks come into her things; past her carry limit she sets them down where she stands), metal with
-- a blowtorch. The window or door he names, or every boarded one of the building she is in, on her floor (outdoors,
-- those within 8 tiles), nearest first, standing on the side the boards are.
section(function()   -- its own function: the game counts every local of a do-block in the main chunk
local UNBAR_TILES_OUTSIDE, UNBAR_TILES_INSIDE = 8, 25

local function isPryTool(item) return item:hasTag(ItemTag.REMOVE_BARRICADE) and not item:isBroken() end
local function isTorch(item) return item:getType() == "BlowTorch" end

local function otherSide(o)
    local a = o:getSquare()
    return portalNorth(o) and getCell():getGridSquare(a:getX(), a:getY() - 1, a:getZ())
        or getCell():getGridSquare(a:getX() - 1, a:getY(), a:getZ())
end

-- Its barricade and the square to stand on for it (the boards' side), or nil.
local function boardsOf(o)
    if not instanceof(o, "BarricadeAble") or o:getObjectIndex() == -1 then return nil end
    local same, opp = o:getBarricadeOnSameSquare(), o:getBarricadeOnOppositeSquare()
    if same then return same, o:getSquare() end
    if opp then return opp, otherSide(o) end
    return nil
end

UnbarKind = { noun = "openings", countsItself = true }

function UnbarKind.start(c, npc)
    local where, key = tostring(c.arg or ""):match("^(%a*)|(.*)$")
    c.limit, c.wanted = c.wanted, 99
    c.targets, c.planks, c.cleared, c.carried = {}, 0, 0, {}
    if key and key ~= "" then
        local o = portalFromKey(key)
        if not o then return "that door or window is gone" end
        if not boardsOf(o) then return "it is not boarded up" end
        c.targets[1] = o
        return nil
    end
    local mine = npc:getCurrentSquare()
    local building = mine and mine:getBuilding()
    local tiles = building and UNBAR_TILES_INSIDE or UNBAR_TILES_OUTSIDE
    for dx = -tiles, tiles do
        for dy = -tiles, tiles do
            local sq = getCell():getGridSquare(mine:getX() + dx, mine:getY() + dy, mine:getZ())
            if sq and (not building or sq:getBuilding() == building) then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    local o = objects:get(i)
                    if boardsOf(o) then c.targets[#c.targets + 1] = o end
                end
            end
        end
    end
    if #c.targets == 0 then return building and "no window or door of this building on your floor is boarded up" or "nothing boarded up near you" end
    return nil
end

local function unbarSummary(c)
    if c.planks == 0 and c.cleared == 0 then return "" end
    return "took " .. c.planks .. " board" .. (c.planks == 1 and "" or "s") .. " down" .. (c.cleared > 0 and (", clearing "
        .. c.cleared .. " window" .. (c.cleared == 1 and "" or "s") .. " or door" .. (c.cleared == 1 and "" or "s")) or "")
        .. ((c.dropped or 0) > 0 and ("; " .. c.dropped .. " set down on the floor (too heavy to carry)") or "")
end

function UnbarKind.next(c, npc)
    c.summary = unbarSummary(c)
    -- Too much to carry: the planks she took off go down where she stands first.
    if npc:getInventory():getCapacityWeight() > npc:getMaxWeight() then
        for item in pairs(c.carried) do
            if npc:getInventory():containsRecursive(item) then
                return { o = item, item = item, task = "drop", stands = "", lacks = {} }
            end
            c.carried[item] = nil
        end
    end
    if c.cleared >= c.limit then return nil, "" end
    local best, bestGap, bestBar, bestSide
    for _, o in ipairs(c.targets) do
        local bar, side = boardsOf(o)
        if bar and side and not c.skip[o] then
            local gap = (side:getX() - npc:getX()) ^ 2 + (side:getY() - npc:getY()) ^ 2
            if not bestGap or gap < bestGap then best, bestGap, bestBar, bestSide = o, gap, bar, side end
        end
    end
    if not best then return nil, (c.planks > 0 or c.cleared > 0) and "" or "you could not get to any of them" end
    local metal = bestBar:isMetal() or bestBar:isMetalBar()
    local lacks = metal and { { "a blowtorch", isTorch, 1 } } or { { "a hammer or crowbar", isPryTool, 1 } }
    return { o = best, portal = best, metal = metal, task = "pry", before = metal and 1 or bestBar:getNumPlanks(),
        stands = bestSide:getX() .. "," .. bestSide:getY() .. "," .. bestSide:getZ(), lacks = lacks }
end

function UnbarKind.action(c, npc, u)
    if u.task == "drop" then
        if not npc:getInventory():containsRecursive(u.item) then return nil, "no" end
        toHand(npc, u.item)
        return ISDropWorldItemAction:new(npc, u.item, npc:getCurrentSquare(), ZombRandFloat(0.2, 0.8), ZombRandFloat(0.2, 0.8), 0, 0, false)
    end
    local tool = itemsOf(npc, u.metal and isTorch or isPryTool)[1]
    if not tool then return nil, "lack" end
    toHand(npc, tool)
    equip(npc, tool, nil)
    u.had = {}
    for _, it in ipairs(itemsOf(npc, function(i) return true end)) do u.had[it] = true end
    return ISUnbarricadeAction:new(npc, u.portal)
end

function UnbarKind.check(c, npc, u)
    if u.task == "drop" then
        if npc:getInventory():containsRecursive(u.item) then return false end
        c.carried[u.item] = nil
        c.dropped = (c.dropped or 0) + 1
        return true
    end
    local bar = boardsOf(u.portal)
    local now = not bar and 0 or (u.metal and 1 or bar:getNumPlanks())
    if bar and now >= u.before then return false end
    -- What came off (a plank, a metal sheet or bars) is in her things now.
    for _, it in ipairs(itemsOf(npc, function(i) return not u.had[i] end)) do c.carried[it] = true end
    c.planks = c.planks + 1
    if not bar then c.cleared = c.cleared + 1 end
    c.done = c.done + 1
    c.summary = unbarSummary(c)
    tell("working", c.summary)
    return true
end
end)

-- ---------------------------------------------------------------- TV and radio
-- (2026-12-14) She watches a TV or listens to a radio: the nearest one in the building she is in, or a radio she
-- carries (in her hand while it plays). Turned on and tuned with the game's own action (ISRadioAction), watched for a
-- while (game minutes), and off again if she turned it on. What it says reaches her as it reaches him (the game's
-- ISRadioInteractions gives only players its skills): the Life and Living shows teach her their skill and recipes,
-- and the lines she heard go to her brain when she is done, so she can tell him.
local MediaKind
section(function()   -- its own function: the game counts every local of a do-block in the main chunk

local MEDIA_TILES = 15
local HEAR_TILES = 5
local MEDIA = { heard = {}, learned = {}, on = false }

local SKILLS = { SPR = "Sprinting", LFT = "Lightfoot", NIM = "Nimble", SNE = "Sneak", BAA = "Axe", BUA = "Blunt",
    CRP = "Woodwork", COO = "Cooking", FRM = "Farming", DOC = "Doctor", ELC = "Electricity", MTL = "MetalWelding",
    FKN = "FlintKnapping", CRV = "Carving", AIM = "Aiming", REL = "Reloading", FIS = "Fishing", TRA = "Trapping",
    FOR = "PlantScavenging", TAI = "Tailoring", MEC = "Mechanics", CMB = "Combat", SPE = "Spear", SBU = "SmallBlunt",
    LBA = "LongBlade", SBA = "SmallBlade", MAS = "Masonry", POT = "Pottery", BLA = "Blacksmith", GLA = "Glassmaking",
    HUS = "Husbandry", BUT = "Butchering", TRK = "Tracking" }

-- What a TV or radio near her says: its skills and recipes to her, as the game gives them to a player in range, and
-- the line to her list while she watches.
local function onDeviceText(guid, codes, x, y, z, line)
    local npc = her()
    if not npc or npc:isDead() or npc:isAsleep() then return end
    local global = x == -1 and y == -1 and z == -1
    if not global then
        if math.floor(npc:getZ()) ~= math.floor(z) or math.abs(npc:getX() - x) > HEAR_TILES or math.abs(npc:getY() - y) > HEAR_TILES then return end
        local source, mine = getCell():getGridSquare(x, y, z), npc:getCurrentSquare()
        if source and mine and source:isOutside() ~= mine:isOutside() then return end
    end
    if MEDIA.on and line and line ~= "" then
        local text = tostring(line):gsub("%s+", " ")
        if MEDIA.heard[#MEDIA.heard] ~= text then MEDIA.heard[#MEDIA.heard + 1] = text end
        while #MEDIA.heard > 12 do table.remove(MEDIA.heard, 1) end
    end
    if guid and guid ~= "" then
        local ok, known = pcall(function() return npc:isKnownMediaLine(guid) end)
        if ok and known then return end
        pcall(function() npc:addKnownMediaLine(guid) end)
    end
    if not codes or codes == "" then return end
    for code in tostring(codes):gmatch("[^,]+") do
        local key, op, rest = code:sub(1, 3), code:sub(4, 4), code:sub(5)
        if key == "RCP" and rest ~= "" then
            local ok, learned = pcall(function() return npc:learnRecipe(rest) end)
            if ok and learned then MEDIA.learned[#MEDIA.learned + 1] = "the recipe " .. (rest:match("%.(.+)$") or rest) end
        elseif SKILLS[key] and op == "+" then
            local amount = tonumber(rest)
            local perk = Perks.FromString(SKILLS[key])
            local cutoff = SandboxVars and SandboxVars.LevelForMediaXPCutoff or 3
            if amount and amount > 0 and perk and npc:getPerkLevel(perk) < cutoff then
                npc:getXp():AddXP(perk, 50 * amount)
                local name = perk:getName() or SKILLS[key]
                local seen = false
                for _, l in ipairs(MEDIA.learned) do if l == name then seen = true end end
                if not seen then MEDIA.learned[#MEDIA.learned + 1] = name end
            end
        end
    end
end
if Events.OnDeviceText then Events.OnDeviceText.Add(function(...) pcall(onDeviceText, ...) end) end
LLMNPC_MediaHeard = onDeviceText   -- for tests: a broadcast line as if a TV near her said it

local function isPlayer(d) return d and not d:getIsTwoWay() end

-- The device: a world TV or radio in her building on her floor (or around her outdoors), nearest first; for a radio,
-- one she carries too. Returns the object (or item) and whether it is carried.
local function deviceFor(npc, wantTv)
    if not wantTv then
        local item = npc:getInventory():getFirstEvalRecurse(function(it)
            return instanceof(it, "Radio") and isPlayer(it:getDeviceData()) and not it:getDeviceData():getIsTelevision()
        end)
        if item then return item, true end
    end
    local mine = npc:getCurrentSquare()
    if not mine then return nil end
    local building = mine:getBuilding()
    local best, bestGap
    for dx = -MEDIA_TILES, MEDIA_TILES do
        for dy = -MEDIA_TILES, MEDIA_TILES do
            local sq = getCell():getGridSquare(mine:getX() + dx, mine:getY() + dy, mine:getZ())
            if sq and (building == nil or sq:getBuilding() == building) then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    local o = objects:get(i)
                    local d = instanceof(o, "IsoWaveSignal") and o:getDeviceData() or nil
                    if isPlayer(d) and d:getIsTelevision() == wantTv then
                        local gap = dx * dx + dy * dy
                        if not bestGap or gap < bestGap then best, bestGap = o, gap end
                    end
                end
            end
        end
    end
    return best, false
end

local function presets(d)
    local out = {}
    local list = d:getDevicePresets() and d:getDevicePresets():getPresets()
    if list then for i = 0, list:size() - 1 do out[#out + 1] = { name = list:get(i):getName(), freq = list:get(i):getFrequency() } end end
    return out
end

LLMNPC_MediaAction = ISBaseTimedAction:derive("LLMNPC_MediaAction")

function LLMNPC_MediaAction:isValid()
    return self.data and self.data:getIsTurnedOn()
end

function LLMNPC_MediaAction:update()
    if self.data:isIsoDevice() then self.character:faceThisObject(self.data:getParent()) end
    if getGameTime():getWorldAgeHours() >= self.endAt then self:forceComplete() end
end

function LLMNPC_MediaAction:start() MEDIA.on = true end
function LLMNPC_MediaAction:stop() MEDIA.on = false; ISBaseTimedAction.stop(self) end
function LLMNPC_MediaAction:perform() MEDIA.on = false; ISBaseTimedAction.perform(self) end

function LLMNPC_MediaAction:new(character, data, minutes)
    local o = ISBaseTimedAction.new(self, character)
    o.data = data
    o.endAt = getGameTime():getWorldAgeHours() + minutes / 60
    o.stopOnWalk = true
    o.stopOnRun = true
    o.maxTime = -1
    return o
end

MediaKind = { noun = "shows", countsItself = true }

function MediaKind.start(c, npc)
    local device, channel, minutes = tostring(c.arg or ""):match("^(%a*)|([^|]*)|(%d*)$")
    c.tv = device ~= "radio"
    c.minutes = math.max(10, math.min(180, tonumber(minutes) or 60))
    local thing, carried = deviceFor(npc, c.tv)
    if not thing then return c.tv and "there is no TV in this building" or "there is no radio here, and you carry none" end
    c.thing, c.carried = thing, carried
    c.data = thing:getDeviceData()
    local d = c.data
    if not d:getIsTurnedOn() and not ((d:getIsBatteryPowered() and d:getPower() > 0) or d:canBePoweredHere()) then
        return c.tv and "the TV has no power (no grid, no running generator)" or "the radio's battery is dead"
    end
    -- The channel: the one named, else Life and Living on a TV, else the one it is on.
    local want = (channel or ""):lower()
    if want == "" and c.tv then want = "life and living" end
    c.freq = nil
    if want ~= "" then
        local names = {}
        for _, p in ipairs(presets(d)) do
            names[#names + 1] = p.name
            if not c.freq and tostring(p.name):lower():find(want, 1, true) then c.freq, c.channel = p.freq, p.name end
        end
        if not c.freq then
            return "it has no channel called \"" .. channel .. "\"" .. (#names > 0 and (" (it has: " .. table.concat(names, ", ") .. ")") or "")
        end
    end
    c.wanted, c.limit = 1, 1
    c.stage = "on"
    MEDIA.heard, MEDIA.learned = {}, {}
    return nil
end

local function stands(c)
    if c.carried then return "" end
    return squareStands(c.thing:getSquare())
end

function MediaKind.next(c, npc)
    local d = c.data
    if c.stage == "on" then
        if d:getIsTurnedOn() then c.stage = "tune" else return { o = c.thing, stands = stands(c), lacks = {}, mode = "ToggleOnOff" } end
    end
    if c.stage == "tune" then
        if not c.freq or d:getChannel() == c.freq then c.stage = "watch"
        else return { o = c.thing, stands = stands(c), lacks = {}, mode = "SetChannel" } end
    end
    if c.stage == "watch" then return { o = c.thing, stands = stands(c), lacks = {}, mode = "watch" } end
    if c.stage == "off" then
        if c.turnedOn and d:getIsTurnedOn() then return { o = c.thing, stands = stands(c), lacks = {}, mode = "ToggleOnOff" } end
        c.stage = "done"
    end
    local what = c.channel or (c.tv and "the TV" or "the radio")
    local summary = (c.tv and "watched " or "listened to ") .. what .. " for " .. c.minutes .. " minutes"
    if #MEDIA.learned > 0 then summary = summary .. "; it taught you some " .. table.concat(MEDIA.learned, ", ") end
    if #MEDIA.heard > 0 then
        local last = {}
        for i = math.max(1, #MEDIA.heard - 3), #MEDIA.heard do last[#last + 1] = "\"" .. MEDIA.heard[i] .. "\"" end
        summary = summary .. "; you heard: " .. table.concat(last, " ")
    else
        summary = summary .. "; nothing was on"
    end
    c.summary = summary
    c.done = 1
    return nil, ""
end

function MediaKind.action(c, npc, u)
    if c.carried then toHand(npc, c.thing); npc:setSecondaryHandItem(c.thing) end
    if u.mode == "watch" then return LLMNPC_MediaAction:new(npc, c.data, c.minutes) end
    return ISRadioAction:new(u.mode, npc, c.thing, u.mode == "SetChannel" and c.freq or nil)
end

function MediaKind.check(c, npc, u)
    local d = c.data
    if u.mode == "ToggleOnOff" and c.stage == "on" then
        if not d:getIsTurnedOn() then return false end
        c.turnedOn = true
        c.stage = "tune"
        tell("working", "turned " .. (c.tv and "the TV" or "the radio") .. " on")
    elseif u.mode == "SetChannel" then
        if d:getChannel() ~= c.freq then return false end
        c.stage = "watch"
    elseif u.mode == "watch" then
        c.stage = "off"
    elseif u.mode == "ToggleOnOff" and c.stage == "off" then
        c.stage = "done"
    end
    return true
end
end)

-- ---------------------------------------------------------------- the job

local KINDS = { barricade = Barricade, chop = Chop, scrap = Scrap, lift = Lift, fill = Fill, read = Read, fish = FishKind, garden = Garden,
    trap = TrapKind, animals = AnimalKind, herd = HerdKind, slaughter = SlaughterKind, haul = HaulKind, fuel = FuelKind, drop = DropKind, generator = GenKind, lights = LightKind, journal = JournalKind, repair = RepairKind, clean = CleanKind, unbarricade = UnbarKind, media = MediaKind }

local function finish(event, detail)
    -- Short of what was asked and no reason given: say so, or her brain asks for the rest again (2026-11-26: 1 of
    -- 2 trees, "succeeded", and asked how it went she set off for the second and found none).
    -- Only jobs whose count is a target (trees, furniture, windows), not a most (drop, clean...).
    if cur and cur.def and cur.def.countIsTarget and event == "done" and (detail or "") == "" and cur.wanted
            and cur.wanted < 99 and (cur.done or 0) < cur.wanted then
        detail = "no more " .. (cur.def and cur.def.noun or "of them") .. " you can get to around here (" .. (cur.done or 0) .. " of " .. cur.wanted .. " asked)"
    end
    -- What it came to (the fish she caught), then why it stopped short, if it did.
    if cur and cur.summary and cur.summary ~= "" and event == "done" then
        detail = cur.summary .. ((detail or "") ~= "" and ("; then stopped: " .. detail) or "")
    elseif event == "done" and (detail or "") ~= "" then
        detail = "then stopped: " .. detail
    end
    local npc = her()
    -- her pack's events, with what the job came to (2026-12-10: told only "finished with the animals", she said
    -- the cows were fed when she had only watered them)
    if npc and cur and LLMNPC_Packs then LLMNPC_Packs.call("onJob", npc, cur.kind, event, detail or "") end
    if npc then
        if npc:workPhase() ~= "none" then npc:workDone(event) end
        if npc:hasFetched() and npc:fetchPhase() ~= "returning" then npc:returnFetched() end
    end
    tell(event, detail)
    print("[LLMNPC] work: " .. (cur and cur.kind or "?") .. " " .. event .. " " .. tostring(detail) .. " (" .. (cur and cur.done or 0) .. ")")
    cur = nil
end

-- What this target still needs that she lacks: { {name, test, count}... } -> missing ones.
local function lacking(npc, u)
    local out = {}
    for _, need in ipairs(u.lacks or {}) do
        local have = countOf(npc, need[2])
        if have < need[3] then out[#out + 1] = { name = need[1], test = need[2], n = need[3] - have } end
    end
    return out
end

local function names(list)
    local out = {}
    for _, l in ipairs(list) do out[#out + 1] = l.name end
    return table.concat(out, " and ")
end

local function advance(npc)
    if cur.done >= cur.wanted then
        finish("done", "")
        return
    end
    local u, why = cur.def.next(cur, npc)
    if not u then
        if cur.done > 0 or why == "" then finish("done", why or "") else finish("failed", why) end
        return
    end
    if u.lacksWhy then
        finish(cur.done > 0 and "done" or "failed", "you lack " .. u.lacksWhy)
        return
    end
    local lacks = lacking(npc, u)
    if #lacks > 0 then
        if cur.fetchedFor == u.o then
            local why = cur.noRoom and " (it is nearby, but you have no room left to carry it)"
                or " (what you carry and the containers nearby do not hold it; one you know of lying somewhere you can pick_up first)"
            finish(cur.done > 0 and "done" or "failed", "you lack " .. names(lacks) .. why)
            return
        end
        -- Fetched from the containers nearby first, as crafting does; what the containers do not hold either
        -- is said after the fetch.
        local taken, list = {}, ArrayList.new()
        for _, l in ipairs(lacks) do
            for _, item in ipairs(findNear(npc, l.test, l.n, taken)) do list:add(item) end
        end
        cur.fetchedFor = u.o
        if list:size() == 0 then
            advance(npc)
            return
        end
        if npc:workPhase() ~= "none" then npc:workDone("fetch") end
        npc:fetchFor(nil, list, -1, -1, -1)
        cur.noRoom = npc:fetchPhase() == "missing" and tostring(npc:fetchLacks()):find("room", 1, true) ~= nil
        if npc:fetchPhase() == "fetching" then
            cur.fetching = true
            tell("working", "fetching " .. names(lacks))
            return
        end
        advance(npc)
        return
    end
    cur.unit = u
    u.tries = u.tries or 0
    npc:workAt(u.stands or "")
end

-- Her brain's step: "work <kind> <hex arg> <count> [extra]".
function Work.start(kind, arg, count, extra)
    local npc = her()
    local def = KINDS[kind]
    if not npc or not def then return end
    if cur then
        cur = nil   -- the step before is over: her brain moved on
    end
    -- A live animal in her arms: nothing else until it is delivered (to a pen, or to him), 2026-11-26.
    local live = liveInArms(npc)
    if live and kind ~= "herd" and kind ~= "drop" then
        cur = { kind = kind, def = def, done = 0, wanted = 1, arg = "", skip = {} }
        finish("failed", "you are holding a live " .. string.lower(live:getDisplayName()) .. " in your arms: take it to an"
            .. " animal pen (herd_animals, task pen) or hand it to the player (give) first")
        return
    end
    npc:workOrder("working")
    cur = { kind = kind, def = def, done = 0, wanted = math.max(1, math.min(50, count or 1)), arg = arg or "",
        extra = extra, skip = {}, x = math.floor(npc:getX()), y = math.floor(npc:getY()), z = math.floor(npc:getZ()),
        home = LLMNPC_Home and LLMNPC_Home.at(npc) or nil }
    if LLMNPC_Packs then LLMNPC_Packs.call("onJob", npc, kind, "start") end   -- her pack's events
    local ok, err = pcall(def.start, cur, npc)
    if not ok then
        print("[LLMNPC] work: " .. kind .. " could not start: " .. tostring(err))
        finish("failed", "something went wrong")
        return
    end
    if type(err) == "table" and err.done then   -- done before it began (read already): her next step goes on
        finish("done", err.done)
        return
    end
    if err then
        finish("failed", err)
        return
    end
    tell("working", "")
    print("[LLMNPC] work: " .. kind .. " " .. cur.arg .. " x" .. cur.wanted)
    local okAdvance, errAdvance = pcall(advance, npc)
    if not okAdvance then
        print("[LLMNPC] work: " .. kind .. " failed: " .. tostring(errAdvance))
        finish("failed", "something went wrong")
    end
end

-- Whether this job has anything to do around her now, without doing it (LLMNPC_Routine, 2026-12-10: her
-- chores at home). The job's own way of picking its next target, so no separate list of conditions: true, or
-- A job's "nothing to do" words, apart from what she lacks: the animals need nothing, the garden is fine, the
-- lights are off already, the tank is full (her timetable: not a "can't", 2026-12-13).
local function nothingToDo(why)
    if why == nil or why == "" then return true end
    return why == "the animals need nothing now" or why:find("needs doing right now", 1, true) ~= nil
        or why:find("already", 1, true) ~= nil
end

-- false and why ("" when there is just nothing to do; the job's words when she lacks something for it).
function Work.pending(kind, arg, extra)
    local npc = her()
    local def = KINDS[kind]
    if not npc or not def or not def.next or cur then return false, "" end
    local c = { kind = kind, def = def, done = 0, wanted = 1, arg = arg or "", extra = extra, skip = {},
        x = math.floor(npc:getX()), y = math.floor(npc:getY()), z = math.floor(npc:getZ()),
        home = LLMNPC_Home and LLMNPC_Home.at(npc) or nil }
    local ok, err = pcall(def.start, c, npc)
    if not ok then return false, "" end
    if type(err) == "table" then return false, "" end   -- done already (read before): nothing to do
    if err then return false, err, true end   -- third: the job cannot be done here at all ("no farm animals near you")
    local ok2, unit, why = pcall(def.next, c, npc)
    if def.release then pcall(def.release, c) end
    if not ok2 then return false, "" end
    if unit then return true, "" end
    return false, nothingToDo(why) and "" or why
end

-- His way to call it off, or her brain's: the job ends where it got.
function Work.stop()
    if cur then finish("stopped", "") end
end

local function step(npc)
    if cur.fetching then
        local phase = npc:fetchPhase()
        if phase == "fetching" then return end
        cur.fetching = false
        if phase == "missing" and tostring(npc:fetchLacks()):find("room", 1, true) then cur.noRoom = true end
        if phase == "stopped" or phase == "interrupted" then
            finish(phase == "stopped" and "stopped" or "failed", phase == "interrupted" and "you had to stop" or "")
            return
        end
        advance(npc)
        return
    end
    local phase = npc:workPhase()
    if phase == "none" then
        local why = npc:workEnd()
        if why == "unreachable" and cur.unit then
            cur.skip[cur.unit.o or cur.unit.item or 0] = true
            cur.unit = nil
            advance(npc)
        elseif why == "stopped" then
            finish("stopped", "")
        elseif why == "interrupted" then
            finish("failed", "you had to stop")
        else
            finish("failed", why)
        end
        return
    end
    if phase == "walking" then return end
    local u = cur.unit
    if phase == "arrived" then
        if not u then
            advance(npc)
            return
        end
        if not npc:canWorkNow() then return end
        local action, why = cur.def.action(cur, npc, u)
        if not action then
            if why == "lack" or why == "tools" then
                cur.fetchedFor = nil
                advance(npc)    -- something went missing on the way: fetch it again, or say what she lacks
                if cur then cur.fetchedFor = u.o end
            else
                cur.skip[u.o or u.item or 0] = true
                advance(npc)
            end
            return
        end
        ISTimedActionQueue.clear(npc)
        ISTimedActionQueue.add(action)
        u.startedAt = getGameTime():getWorldAgeHours()
        npc:workActing()
        return
    end
    if phase == "acting" then
        if u and u.startedAt and getGameTime():getWorldAgeHours() - u.startedAt > ACT_MOST_HOURS then
            npc:StopAllActionQueue()
        end
        return
    end
    if phase == "idle" then
        if not u then
            advance(npc)
            return
        end
        if not npc:canWorkNow() then return end   -- a meal or a drink came first: she does it again after
        local result = cur.def.check(cur, npc, u)
        if result == "again" then
            npc:workAt(u.stands or "")   -- a step before the work (bait on the hook): now the work itself
            return
        end
        if result then
            if not cur.def.countsItself and not cur.countsItself then cur.done = cur.done + 1 end
            cur.unit = nil
            tell("working", "")
        else
            u.tries = u.tries + 1
            if u.tries >= TRIES_MOST then
                cur.skip[u.o or u.item or 0] = true
                cur.unit = nil
            else
                npc:workAt(u.stands or "")   -- again, from where she stands
                return
            end
        end
        advance(npc)
    end
end

function Work.tick()
    if not cur then return end
    local npc = her()
    if not npc or npc:isDead() then
        cur = nil
        return
    end
    local ok, err = pcall(step, npc)
    if not ok then
        print("[LLMNPC] work tick: " .. tostring(err))
        finish("failed", "something went wrong")
    end
end

function Work.what()
    return cur and cur.what or ""
end

-- Once, calling whatever Work.tick is now (the file may be loaded again in a test).
if not Work.ticking then
    Work.ticking = true
    Events.OnTick.Add(function() LLMNPC_Work.tick() end)
end
