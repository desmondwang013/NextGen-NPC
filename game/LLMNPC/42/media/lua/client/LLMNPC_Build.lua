-- Building for the player (2026-11-16: "the same building interface used by the game, either vanilla
-- or modded ... left click would be still player themselves go build, and another hot key (mid button?) would
-- be asking her to build the same thing in that location"; no brain in it, a scripted unit her brain can plan).
--
-- With a build cursor out (the game's build window, its right-click Build menu, or a mod such as Neat Building:
-- each hands the game an ISBuildIsoEntity cursor), the middle mouse button puts that thing, on the square under
-- the mouse and turned the way the cursor is, on her list. She walks beside it, works for the recipe's time
-- (NpcJobs) and the game's own code places it (ISBuildIsoEntity:create), with what she carries and what lies
-- or stands within reach there. Her brain hears what she is doing and how it went ("build=" in her state),
-- and its "build" step takes up the list again (after he hands her what she lacked, say).

LLMNPC_Build = LLMNPC_Build or {}
local Build = LLMNPC_Build

local BUTTON = 2                 -- the middle mouse button
local LIST_MOST = 30
local INTERRUPTED_MOST = 3       -- a fight broke off the same build this often: it waits for her brain

local list = {}                  -- his orders, oldest first: { info, nSprite, x, y, z, what }
local current = nil              -- { order, entity, spot = {x, y, z, sprite}, before }
local held = false               -- the list waits for her brain's "build" step (or his next mark)
local seq = 0
local report = ""                -- "<seq>|<event>|<what>|<detail>|<left>|<held>"
local wasDown = false
local resumeAsked = false

local function her()
    return LLMNPC_Link and LLMNPC_Link.npc and LLMNPC_Link.npc() or nil
end

local function herName()
    return LLMNPC_Link and LLMNPC_Link.name and LLMNPC_Link.name() or LLMNPC_T("Survivor")
end

local function note(text, r, g, b)
    local player = LLMNPC_Base.player()
    if player then player:setHaloNote(text, r or 255, g or 255, b or 255, 300) end
end

local function clean(text)
    return (tostring(text or ""):gsub("[|\r\n=]", " "))
end

local function tell(event, what, detail)
    seq = seq + 1
    report = seq .. "|" .. event .. "|" .. clean(what) .. "|" .. clean(detail) .. "|" .. #list .. "|" .. (held and 1 or 0)
end

function Build.state()
    return report
end

function Build.left()
    return #list + (current and 1 or 0)
end

-- Why she could not, from a check of NpcJobs.buildNeeds or this file: in words for her brain ("you lack 2
-- Plank") or for the note the player reads ("she lacks 2 Plank").
local function needsWords(needs, forPlayer)
    if forPlayer and LLMNPC_Text.translated() then
        local fixed = { unlearned = "she does not know how to build it yet: it has to be learned first (from a magazine or a book)",
            hammer = "she needs a hammer with her (in the inventory or a bag)",
            blocked = "something is in the way there now, or it cannot stand there",
            unreachable = "she could not get beside the spot", failed = "the game would not place it there",
            error = "something went wrong placing it", timeout = "something went wrong placing it" }
        if needs:sub(1, 6) == "skill=" then return LLMNPC_T("it needs %1: she is not skilled enough yet", needs:sub(7)) end
        if needs:sub(1, 8) == "missing=" then return LLMNPC_T("she lacks %1", needs:sub(9)) end
        return needs == "" and "" or LLMNPC_T(fixed[needs] or "she could not do it")
    end
    local you, are, lack, do_ = "you", "you are", "you lack", "you do"
    if forPlayer then you, are, lack, do_ = "she", "she is", "she lacks", "she does" end
    if needs == "" then return "" end
    if needs == "unlearned" then return do_ .. " not know how to build it yet: it has to be learned first (from a magazine or a book)" end
    if needs:sub(1, 6) == "skill=" then return "it needs " .. needs:sub(7) .. ": " .. are .. " not skilled enough yet" end
    if needs:sub(1, 8) == "missing=" then return lack .. " " .. needs:sub(9) end
    if needs == "hammer" then return you .. " need" .. (forPlayer and "s" or "") .. " a hammer with " .. (forPlayer and "her" or "you") .. " (in the inventory or a bag)" end
    if needs == "blocked" then return "something is in the way there now, or it cannot stand there" end
    if needs == "unreachable" then return you .. " could not get beside the spot" end
    if needs == "failed" then return "the game would not place it there" end
    if needs == "error" or needs == "timeout" then return "something went wrong placing it" end
    return you .. " could not do it"
end

local function isMouseOverUI()
    local uis = UIManager.getUI()
    for i = 1, uis:size() do
        local ui = uis:get(i - 1)
        if ui:isMouseOver() then return true end
    end
    return false
end

-- The cursor's object for her: her own build logic over her own containers, turned as his cursor is.
local function entityFor(npc, order)
    local containers = npc:jobContainers()
    local e = ISBuildIsoEntity:new(npc, order.info, order.nSprite, containers, nil)
    e.blockBuild = false
    e.player = LLMNPC_Base.player() and LLMNPC_Base.player():getPlayerNum() or 0
    e.buildPanelLogic:setManualSelectInputs(false)
    e:getSprite()   -- sets north / west from nSprite, as the cursor did
    local face = e:getFace()
    e.isWallLike = false
    if face then
        for zz = 0, face:getzLayers() - 1 do
            for xx = 0, face:getWidth() - 1 do
                for yy = 0, face:getHeight() - 1 do
                    local info = face:getTileInfo(xx, yy, zz)
                    if info and info:getSpriteName() and not e.wallChecked then
                        e.wallChecked = true
                        local props = getSprite(info:getSpriteName()):getProperties()
                        e.isWallLike = props:has(IsoPropertyType.WALL_N) or props:has(IsoPropertyType.WALL_N_TRANS)
                            or props:has(IsoPropertyType.WALL_W) or props:has(IsoPropertyType.WALL_W_TRANS)
                            or props:has(IsoPropertyType.WINDOW_N) or props:has(IsoPropertyType.WINDOW_FRAME_N)
                            or props:has(IsoPropertyType.WINDOW_W) or props:has(IsoPropertyType.WINDOW_FRAME_W)
                            or props:has(IsoPropertyType.DOOR_WALL_N) or props:has(IsoPropertyType.DOOR_WALL_W)
                    end
                end
            end
        end
    end
    return e
end

-- The first tile of it that has a sprite: where to look afterwards for what was placed.
local function markTile(e, order)
    local face = e:getFace()
    if not face then return nil end
    for zz = 0, face:getzLayers() - 1 do
        for xx = 0, face:getWidth() - 1 do
            for yy = 0, face:getHeight() - 1 do
                local info = face:getTileInfo(xx, yy, zz)
                if info and info:getSpriteName() then
                    return { x = order.x + xx, y = order.y + yy, z = order.z + zz, sprite = info:getSpriteName() }
                end
            end
        end
    end
    return nil
end

local function countSprite(spot)
    if not spot then return 0 end
    local sq = getCell():getGridSquare(spot.x, spot.y, spot.z)
    if not sq then return 0 end
    local n = 0
    local objects = sq:getObjects()
    for i = 0, objects:size() - 1 do
        local sprite = objects:get(i):getSprite()
        if sprite and sprite:getName() == spot.sprite then n = n + 1 end
    end
    return n
end

-- Where she can work from: either side of a wall-like thing, else the free squares around what it covers.
local function standsFor(e, order)
    local cell = getCell()
    local sq = cell:getGridSquare(order.x, order.y, order.z)
    local out = {}
    local function add(s)
        if s and s:isFree(false) then out[#out + 1] = s:getX() .. "," .. s:getY() .. "," .. s:getZ() end
    end
    if e.isWallLike then
        add(sq)
        if e.north then add(cell:getGridSquare(order.x, order.y - 1, order.z))
        else add(cell:getGridSquare(order.x - 1, order.y, order.z)) end
        return table.concat(out, ";")
    end
    local covered, list2 = {}, {}
    for _, s in ipairs(e:getOccupiedTiles(sq)) do
        if s:getZ() == order.z then
            covered[s:getX() .. "," .. s:getY()] = true
            list2[#list2 + 1] = s
        end
    end
    if #list2 == 0 then list2 = { sq } end
    local seen = {}
    for _, s in ipairs(list2) do
        for dx = -1, 1 do
            for dy = -1, 1 do
                local key = (s:getX() + dx) .. "," .. (s:getY() + dy)
                if not covered[key] and not seen[key] then
                    seen[key] = true
                    local n = cell:getGridSquare(s:getX() + dx, s:getY() + dy, order.z)
                    if n and not n:isBlockedTo(s) then add(n) end
                end
            end
        end
    end
    return table.concat(out, ";")
end

-- Where she faces while she works.
local function facePoint(e, order)
    if e.isWallLike then
        if e.north then return order.x + 0.5, order.y end
        return order.x, order.y + 0.5
    end
    local face = e:getFace()
    local w = face and face:getWidth() or 1
    local h = face and face:getHeight() or 1
    return order.x + w / 2, order.y + h / 2
end

local function hasHammer(npc)
    local function notBroken(item) return not item:isBroken() end
    return npc:getInventory():getFirstTagEvalRecurse(ItemTag.HAMMER, notBroken) ~= nil
end

-- It could stand there, materials aside (a fresh check; he may have built there since he marked it).
local function placeable(e, order)
    local sq = getCell():getGridSquare(order.x, order.y, order.z)
    e:ensureSquaresExist(order.x, order.y, order.z)
    sq = sq or getCell():getGridSquare(order.x, order.y, order.z)
    if not sq then return false end
    local needHammer = e.noNeedHammer
    e.noNeedHammer = true
    local ok, valid = pcall(e.isValid, e, sq)
    e.noNeedHammer = needHammer
    return ok and valid
end

local function conclude(event, why)
    local order = current and current.order
    current = nil
    if not order then return end
    if event == "done" then
        tell("done", order.what, "")
        if #list == 0 then
            note(LLMNPC_T(order.kind == "paint" and "%1 finished the %2." or "%1 built the %2.", herName(), order.what), 150, 255, 150)
        end
        return
    end
    if why == "stopped" then
        table.insert(list, 1, order)
        held = true
        tell("stopped", order.what, "")
        return
    end
    if why == "interrupted" then
        order.interrupted = (order.interrupted or 0) + 1
        table.insert(list, 1, order)
        if order.interrupted >= INTERRUPTED_MOST then held = true end
        tell("waiting", order.what, "")
        return
    end
    why = why or ""
    -- What she lacks (things, a hammer) stops the list until he sees to it; a spot she cannot reach or build
    -- on, or a skill she has not got, drops that one and she goes on with the next.
    if why == "hammer" or why:sub(1, 8) == "missing=" then
        table.insert(list, 1, order)
        held = true
    end
    tell("failed", order.what, needsWords(why))
    note(LLMNPC_T(order.kind == "paint" and "%1 can't do the %2: %3." or "%1 can't build the %2: %3.", herName(), order.what,
        needsWords(why, true)), 255, 180, 120)
end

-- ---------------------------------------------------------------- fetching what a job lacks
-- (2026-11-17) As crafting does: what she lacks for a build or a wall is looked for in the containers nearby
-- (inside: her building within 20 tiles; outside: any within 30; her floor), fetched before she walks to the spot
-- (NpcJobs fetchFor), and what is left goes back when his list is done (returnFetched).
local FETCH_INDOOR, FETCH_OUTDOOR = 20, 30

-- The nearest item that passes test in a container nearby (not one she carries), skipping taken ones.
local function findNear(npc, test, taken)
    local mine = npc:getCurrentSquare()
    if not mine then return nil end
    local inside = mine:getBuilding() ~= nil
    local range = inside and FETCH_INDOOR or FETCH_OUTDOOR
    local cell = getCell()
    local best, bestGap = nil, nil
    local function wanted(item) return test(item) and not taken[item] end
    for dx = -range, range do
        for dy = -range, range do
            local gap = dx * dx + dy * dy
            if gap <= range * range and (not bestGap or gap < bestGap) then
                local sq = cell:getGridSquare(mine:getX() + dx, mine:getY() + dy, mine:getZ())
                if sq and (not inside or sq:getBuilding() == mine:getBuilding()) then
                    local objects = sq:getObjects()
                    for i = 0, objects:size() - 1 do
                        local o = objects:get(i)
                        for c = 0, o:getContainerCount() - 1 do
                            local box = o:getContainerByIndex(c)
                            local item = box and box:getFirstEval(wanted) or nil
                            if item then best, bestGap = item, gap end
                        end
                    end
                end
            end
        end
    end
    return best
end

local function hammerTest(item) return item:hasTag(ItemTag.HAMMER) and not item:isBroken() end

-- ---------------------------------------------------------------- painting, wallpaper, plaster
-- (2026-11-18) The game's paint and wallpaper choices hand it an ISPaintCursor (paint, plaster, a sign) or
-- an ISPaperCursor (wallpaper); the middle button puts the wall under it on her list, as with building. She
-- walks to the wall, works for the game's time, and the game's own action finishes it (its complete()), with
-- what she carries or what stands right beside her. Quiet work: no noise for zombies.

local function isPaintCursor(drag)
    return drag.paperType ~= nil or drag.action == "paintThump" or drag.action == "paintSign" or drag.action == "plaster"
end

-- The wall under his cursor, whatever he carries himself (the cursor lists only what he could paint now).
local function cursorObject(drag)
    local cheat = ISBuildMenu.cheat
    ISBuildMenu.cheat = true
    local ok, objects = pcall(drag.getObjectList, drag)
    ISBuildMenu.cheat = cheat
    if not ok or type(objects) ~= "table" or #objects == 0 then return nil end
    return objects[drag.objectIndex or 1] or objects[1]
end

local function itemName(kind)
    if not kind then return nil end
    local name = getItemNameFromFullType("Base." .. kind)
    return name or kind
end

local function paintWhat(order)
    if order.action == "paper" then return LLMNPC_T("wallpaper") .. (order.paperType and (" (" .. itemName(order.paperType) .. ")") or "") end
    if order.action == "plaster" then return LLMNPC_T("plastering") end
    local paint = order.args and order.args.paintType
    if order.action == "paintSign" then return LLMNPC_T("painted sign") .. (paint and (" (" .. itemName(paint) .. ")") or "") end
    return LLMNPC_T("wall painting") .. (paint and (" (" .. itemName(paint) .. ")") or "")
end

local function notBroken(item) return not item:isBroken() end
local function enoughPaste(item) return item:getCurrentUsesFloat() >= 0.1 end

-- What the job takes: { key, name, test }.
local function paintTools(order)
    local brush = { "brush", "Paintbrush", function(item) return item:hasTag(ItemTag.PAINTBRUSH) end }
    if order.action == "plaster" then
        return { { "plaster", "Bucket of Plaster", function(item) return item:hasTag(ItemTag.PLASTER_BUCKET) end } }
    end
    if order.action == "paper" then
        local kind = order.paperType
        return { brush,
            { "paper", kind and itemName(kind) or "Wallpaper", function(item)
                if kind then return item:getType() == kind end
                return item:hasTag(ItemTag.WALLPAPER)
            end },
            { "paste", "Wallpaper Paste", function(item) return item:hasTag(ItemTag.WALLPAPER_PASTE) and enoughPaste(item) end },
            { "scissors", "Scissors", function(item) return item:hasTag(ItemTag.SCISSORS) and notBroken(item) end } }
    end
    local kind = order.args and order.args.paintType
    return { brush,
        { "paint", kind and itemName(kind) or "Paint", function(item)
            if kind then return item:getType() == kind end
            return item:hasTag(ItemTag.PAINT)
        end } }
end

-- In her things first, then in the containers right beside her: { key = item }, and what she lacks in words.
local function paintFind(npc, order)
    local found, lacks = {}, {}
    local inv = npc:getInventory()
    local containers = npc:jobContainers()
    for _, tool in ipairs(paintTools(order)) do
        local item = inv:getFirstEvalRecurse(tool[3])
        for i = 0, containers:size() - 1 do
            if item then break end
            item = containers:get(i):getFirstEvalRecurse(tool[3])
        end
        if item then found[tool[1]] = item else lacks[#lacks + 1] = tool[2] end
    end
    return found, table.concat(lacks, " and ")
end

local function wallNorth(obj)
    if instanceof(obj, "IsoThumpable") then return obj:getNorth() end
    local props = obj:getSprite() and obj:getSprite():getProperties()
    return props ~= nil and (props:has("WallN") or props:has("DoorWallN") or props:has(IsoFlagType.WindowN))
end

local function paintStands(order)
    local cell = getCell()
    local out = {}
    local function add(s)
        if s and s:isFree(false) then out[#out + 1] = s:getX() .. "," .. s:getY() .. "," .. s:getZ() end
    end
    add(cell:getGridSquare(order.x, order.y, order.z))
    if order.north then add(cell:getGridSquare(order.x, order.y - 1, order.z))
    else add(cell:getGridSquare(order.x - 1, order.y, order.z)) end
    return table.concat(out, ";")
end

local function spriteState(obj)
    local sprite = obj:getSprite() and obj:getSprite():getName() or ""
    local color = obj:getCustomColor()
    return sprite .. "|" .. (color and (color:getR() .. "," .. color:getG() .. "," .. color:getB()) or "")
end

-- At the wall, the work done: the game's own action finishes it, with what she has brought into her hands' reach.
local function placePaint(npc)
    local order = current.order
    local obj = order.object
    if not obj or not obj:getSquare() then return false, "blocked" end
    local found, lacks = paintFind(npc, order)
    if lacks ~= "" then return false, "missing=" .. lacks end
    local inv = npc:getInventory()
    for _, item in pairs(found) do
        local from = item:getContainer()
        if from and from ~= inv and not inv:containsRecursive(item) then
            from:DoRemoveItem(item)
            inv:AddItem(item)
        end
    end
    local before = spriteState(obj)
    local objectsBefore = obj:getSquare():getObjects():size()
    local action
    if order.action == "plaster" then
        action = ISPlasterAction:new(npc, obj, found.plaster)
    elseif order.action == "paper" then
        action = ISWallpaperAction:new(npc, obj, found.paper, order.paperType or found.paper:getType())
    elseif order.action == "paintSign" then
        action = ISPaintSignAction:new(npc, obj, found.paint, order.args.sign, order.args.r, order.args.g, order.args.b)
    else
        action = ISPaintAction:new(npc, obj, found.paint, order.args.paintType or found.paint:getType())
    end
    local ok, err = pcall(action.complete, action)
    if not ok then
        print("[LLMNPC] build: painting failed: " .. tostring(err))
        return false, "error"
    end
    if order.action == "paintThump" then pcall(function() obj:cleanWallBlood() end) end
    local changed = spriteState(obj) ~= before or obj:getSquare():getObjects():size() ~= objectsBefore
    if not changed then return false, "failed" end
    return true, ""
end

local function startPaint(npc, order)
    current = { order = order }
    if not order.object or not order.object:getSquare() then
        conclude("failed", "blocked")
        return
    end
    local found, lacks = paintFind(npc, order)
    if lacks ~= "" and not order.fetched then
        local extra, taken, missing = ArrayList.new(), {}, {}
        for _, tool in ipairs(paintTools(order)) do
            if not found[tool[1]] then
                local item = findNear(npc, tool[3], taken)
                if item then
                    taken[item] = true
                    extra:add(item)
                else
                    missing[#missing + 1] = tool[2]
                end
            end
        end
        if #missing == 0 then
            order.fetched = true
            npc:fetchFor(nil, extra, -1, -1, -1)
            if npc:fetchPhase() == "fetching" then
                current.fetching = true
                tell("building", order.what, "")
                return
            end
            found, lacks = paintFind(npc, order)
        else
            lacks = table.concat(missing, " and ")
        end
    end
    if lacks ~= "" then
        conclude("failed", "missing=" .. lacks)
        return
    end
    local stands = paintStands(order)
    if stands == "" then
        conclude("failed", "unreachable")
        return
    end
    local fx, fy = order.x + 0.5, order.y
    if not order.north then fx, fy = order.x, order.y + 0.5 end
    npc:paintAt(fx, fy, stands, 100, "Paint", "Painting")
    tell("building", order.what, "")
    print("[LLMNPC] build: " .. order.what .. " at " .. order.x .. "," .. order.y .. "," .. order.z .. " from " .. stands)
end

local function markPaint(drag)
    local obj = cursorObject(drag)
    if not obj or not obj:getSquare() then
        note(LLMNPC_T("Nothing there %1 could paint.", herName()), 255, 180, 120)
        return
    end
    for _, o in ipairs(list) do
        if o.object == obj then
            note(LLMNPC_T("%1 already has that on her list.", herName()), 255, 180, 120)
            return
        end
    end
    local sq = obj:getSquare()
    local order = {
        kind = "paint",
        action = drag.paperType and "paper" or drag.action,
        args = drag.args,
        paperType = drag.paperType,
        object = obj,
        north = wallNorth(obj),
        x = sq:getX(), y = sq:getY(), z = sq:getZ(),
    }
    order.what = paintWhat(order)
    list[#list + 1] = order
    held = false
    local count = #list + (current and 1 or 0)
    note(LLMNPC_T(count > 1 and "%1 will do: %2 (%3 to do)" or "%1 will do: %2", herName(), order.what, count), 150, 220, 255)
end

-- The objects standing on the squares it covers, as a set.
local function objectsOn(e, order)
    local set = {}
    local sq = getCell():getGridSquare(order.x, order.y, order.z)
    if not sq then return set end
    local ok, tiles = pcall(e.getOccupiedTiles, e, sq)
    if not ok or type(tiles) ~= "table" or #tiles == 0 then tiles = { sq } end
    for _, s in ipairs(tiles) do
        local objects = s:getObjects()
        for i = 0, objects:size() - 1 do set[objects:get(i)] = true end
    end
    return set
end

-- What she built is as strong as her skill makes it, not his (2026-11-18). The game's placing reads the
-- skill of the player at the keyboard (ISBuildIsoEntity:setInfo: base + bonus + skill level x skill health):
-- the skill part is swapped for hers on each new piece.
local function herStrength(npc, e, order, had)
    local craftRecipe = e.objectInfo:getRecipe():getCraftRecipe()
    local per = e.objectInfo:getScript():getSkillBaseHealth()
    local player = LLMNPC_Base.player()
    if not craftRecipe or not per or per == 0 or not player then return end
    local gap = (craftRecipe:getHighestRelevantSkillLevel(npc) - craftRecipe:getHighestRelevantSkillLevel(player)) * per
    if gap == 0 then return end
    for obj in pairs(objectsOn(e, order)) do
        if not had[obj] and instanceof(obj, "IsoThumpable") then
            local most = math.max(1, obj:getMaxHealth() + gap)
            obj:setMaxHealth(most)
            obj:setHealth(most)
        end
    end
    print("[LLMNPC] build: strength set by her skill (" .. gap .. ")")
end

-- At the spot, the work done: the game's own placing, as its build action does at the end.
local function place(npc)
    if current.order.kind == "paint" then return placePaint(npc) end
    local order, e = current.order, current.entity
    local sq = getCell():getGridSquare(order.x, order.y, order.z)
    if not sq then return false, "blocked" end
    local containers = npc:jobContainers()
    e.containers = containers
    local logic = e.buildPanelLogic
    logic:setContainers(containers)
    local needs = npc:buildNeeds(e.craftRecipe)
    if needs ~= "" then return false, needs end
    if not e.noNeedHammer and not hasHammer(npc) then return false, "hammer" end
    if not placeable(e, order) then return false, "blocked" end
    local before = countSprite(current.spot)
    local had = objectsOn(e, order)
    e.character = npc
    logic:startCraftAction(nil)
    e:getSprite()
    local ok, err = pcall(e.create, e, order.x, order.y, order.z, e.north, e:getSprite())
    pcall(function() logic:stopCraftAction() end)
    if not ok then
        print("[LLMNPC] build: placing failed: " .. tostring(err))
        return false, "error"
    end
    sq:RecalcAllWithNeighbours(true)
    pcall(buildUtil.setHaveConstruction, sq, true)
    if current.spot and countSprite(current.spot) <= before then return false, "failed" end
    pcall(herStrength, npc, e, order, had)
    return true, ""
end

local function startNext(npc)
    local order = table.remove(list, 1)
    if order.kind == "paint" then
        startPaint(npc, order)
        return
    end
    local e = entityFor(npc, order)
    local needs = npc:buildNeeds(e.craftRecipe)
    current = { order = order, entity = e, spot = markTile(e, order) }
    if needs == "unlearned" or needs:sub(1, 6) == "skill=" then
        conclude("failed", needs)
        return
    end
    if not placeable(e, order) then
        conclude("failed", "blocked")
        return
    end
    local stands = standsFor(e, order)
    if stands == "" then
        conclude("failed", "unreachable")
        return
    end
    -- Where she set things down for it, she stands to build (the floor counts only within a tile of her).
    if order.standAt and stands:find(order.standAt, 1, true) then stands = order.standAt end
    -- What she lacks for it, fetched first from the containers nearby; when they do not hold it all she goes
    -- anyway (what lies or stands beside the spot may cover it) and placing says what she lacks.
    if not order.fetched then
        order.fetched = true
        local extra = ArrayList.new()
        if not e.noNeedHammer and not hasHammer(npc) then
            local hammer = findNear(npc, hammerTest, {})
            if hammer then extra:add(hammer) end
        end
        local lacking = npc:buildNeeds(e.craftRecipe) ~= ""
        if lacking or extra:size() > 0 then
            -- What she cannot carry at once she sets down beside the spot, where she will stand to build.
            local sx, sy, sz = stands:match("^(%-?%d+),(%-?%d+),(%-?%d+)")
            order.haulStand = sx and (sx .. "," .. sy .. "," .. sz) or nil
            npc:fetchFor(lacking and e.craftRecipe or nil, extra, tonumber(sx) or -1, tonumber(sy) or -1, tonumber(sz) or -1)
            if npc:fetchPhase() == "fetching" then
                current.fetching = true
                tell("building", order.what, "")
                return
            end
        end
    end
    local fx, fy = facePoint(e, order)
    local script = e.craftRecipe and e.craftRecipe:getTimedActionScript() or nil
    local anim = script and script:getActionAnim() or "BuildLow"
    local key = script and script:getAnimVarKey() or ""
    local value = script and script:getAnimVarVal() or ""
    local sound = e.craftingBank or (not e.noNeedHammer and "Hammering") or ""
    local ticks = e.maxTime or 200
    if npc:hasTrait(CharacterTrait.HANDY) then ticks = ticks - 50 end
    npc:buildAt(fx, fy, stands, math.max(1, ticks), tostring(anim or "BuildLow"), tostring(key or ""), tostring(value or ""),
        tostring(sound or ""))
    tell("building", order.what, "")
    print("[LLMNPC] build: " .. order.what .. " at " .. order.x .. "," .. order.y .. "," .. order.z .. " from " .. stands)
end

local saveList   -- below

function Build.tick()
    local npc = her()
    if current and current.fetching then
        local phase = npc and npc:fetchPhase() or "none"
        if phase == "fetching" then return end
        if phase == "stopped" or phase == "interrupted" then
            conclude(phase == "stopped" and "stopped" or "interrupted", phase)
        else
            local order = current.order      -- fetched (or not all of it): on to the spot
            if npc and npc:fetchHauled() then order.standAt = order.haulStand end
            current = nil
            table.insert(list, 1, order)
        end
        saveList()
        return
    end
    if current then
        local phase = npc and npc:buildPhase() or "none"
        if phase == "ready" then
            local ok, why = place(npc)
            npc:buildFinished(ok)
            if ok then conclude("done") else conclude("failed", why) end
        elseif phase == "none" then
            conclude("failed", npc and npc:buildEnd() or "gone")
        end
        return
    end
    if not npc or not npc:canBuildNow() then return end
    if held or #list == 0 then
        -- His list is done or waits: what she fetched for it goes back where it came from.
        if npc:hasFetched() and npc:fetchPhase() ~= "returning" then npc:returnFetched() end
        return
    end
    if npc:fetchPhase() == "returning" then return end
    local ok, err = pcall(startNext, npc)
    if not ok then
        print("[LLMNPC] build: could not start: " .. tostring(err))
        current = nil
    end
    saveList()
end

-- ---------------------------------------------------------------- kept with the world
-- (2026-11-17) His list lives in the world's mod data, so a save and reload (or a crash after a save) keeps it.
local KEY = "LLMNPC_Build"
local loaded = false

saveList = function()
    if not loaded then return end
    local data = ModData.getOrCreate(KEY)
    local orders = {}
    local all = {}
    if current and current.order then all[#all + 1] = current.order end
    for _, o in ipairs(list) do all[#all + 1] = o end
    for _, o in ipairs(all) do
        local s = { kind = o.kind or "build", x = o.x, y = o.y, z = o.z, what = o.what, interrupted = o.interrupted or 0 }
        if o.kind == "paint" then
            s.action, s.paperType, s.north = o.action, o.paperType, o.north and true or false
            if o.args then s.paintType, s.sign, s.r, s.g, s.b = o.args.paintType, o.args.sign, o.args.r, o.args.g, o.args.b end
            s.sprite = o.object and o.object:getSprite() and o.object:getSprite():getName() or nil
        else
            s.info = o.info and o.info:getName() or nil
            s.nSprite = o.nSprite
        end
        orders[#orders + 1] = s
    end
    data.orders = orders
    data.held = held
end

local function loadList()
    loaded = true
    local data = ModData.get(KEY)
    if not data or not data.orders then return end
    local restored = 0
    for _, s in ipairs(data.orders) do
        local order = nil
        if s.kind == "paint" then
            local sq = getCell():getGridSquare(s.x, s.y, s.z)
            local obj = nil
            if sq and s.sprite then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    local o = objects:get(i)
                    if o:getSprite() and o:getSprite():getName() == s.sprite then obj = o end
                end
            end
            if obj then
                order = { kind = "paint", action = s.action, paperType = s.paperType, north = s.north, object = obj,
                    args = { paintType = s.paintType, sign = s.sign, r = s.r, g = s.g, b = s.b },
                    x = s.x, y = s.y, z = s.z, what = s.what }
            end
        elseif s.info then
            local info = SpriteConfigManager.GetObjectInfo(s.info)
            if info then order = { info = info, nSprite = s.nSprite or 1, x = s.x, y = s.y, z = s.z, what = s.what } end
        end
        if order then
            order.interrupted = s.interrupted or 0
            list[#list + 1] = order
            restored = restored + 1
        end
    end
    held = data.held and true or false
    if restored > 0 then
        print("[LLMNPC] build: " .. restored .. (restored == 1 and " marked thing" or " marked things") .. " kept from the save" .. (held and " (waiting)" or ""))
        tell(held and "waiting" or "building", list[1].what, "")
    end
end

local saveIn = 0

function Build.keep()
    if not loaded then
        local ok, err = pcall(loadList)
        if not ok then print("[LLMNPC] build: could not read the kept list: " .. tostring(err)) end
        loaded = true
    end
    saveIn = saveIn - 1
    if saveIn <= 0 then
        saveIn = 120
        local ok, err = pcall(saveList)
        if not ok then print("[LLMNPC] build: could not keep the list: " .. tostring(err)) end
    end
end

-- His mark: the thing on his build cursor, there, turned that way.
local function mark()
    local player = LLMNPC_Base.player()
    local drag = player and getCell():getDrag(player:getPlayerNum()) or nil
    if not drag then return end
    local npc = her()
    if not npc or npc:isDead() then return end
    if isPaintCursor(drag) then
        if #list >= LIST_MOST then
            note(LLMNPC_T("%1 has enough to do for now.", herName()), 255, 180, 120)
            return
        end
        markPaint(drag)
        return
    end
    if not drag.objectInfo or not drag.craftRecipe then
        note(LLMNPC_T("%1 can't build that kind of thing.", herName()), 255, 180, 120)
        return
    end
    local sq = drag.square
    if not sq then return end
    if #list >= LIST_MOST then
        note(LLMNPC_T("%1 has enough to build for now.", herName()), 255, 180, 120)
        return
    end
    local order = {
        info = drag.objectInfo,
        nSprite = drag.nSprite or 1,
        x = sq:getX(), y = sq:getY(), z = sq:getZ(),
        what = drag.craftRecipe:getTranslationName() or drag.objectInfo:getName(),
    }
    local e = entityFor(npc, order)
    local needs = npc:buildNeeds(e.craftRecipe)
    if needs == "unlearned" or needs:sub(1, 6) == "skill=" then
        note(LLMNPC_T("%1 can't build the %2: %3.", herName(), order.what, needsWords(needs, true)), 255, 180, 120)
        tell("failed", order.what, needsWords(needs))
        return
    end
    if not placeable(e, order) then
        note(LLMNPC_T("%1 can't build that there.", herName()), 255, 180, 120)
        return
    end
    list[#list + 1] = order
    held = false
    local count = #list + (current and 1 or 0)
    note(LLMNPC_T(count > 1 and "%1 will build: %2 (%3 to do)" or "%1 will build: %2", herName(), order.what, count), 150, 220, 255)
end

-- The middle button's mark without a mouse (the job tests; the cursor's square is set by the caller).
Build.mark = mark

local function onTick()
    local ok, err = pcall(function()
        local down = false
        if not isGamePaused() then
            local okDown, d = pcall(isMouseButtonDown, BUTTON)
            down = okDown and d == true
        end
        Build.keep()
        if down and not wasDown and not isMouseOverUI() then
            mark()
            saveList()
        end
        wasDown = down
        Build.tick()
    end)
    if not ok then print("[LLMNPC] build tick: " .. tostring(err)) end
end

-- Her brain's "build" step: take the list up again.
function Build.resume()
    if #list == 0 and not current then
        tell("failed", "", "there is nothing he marked for you to build")
        return
    end
    held = false
    for _, order in ipairs(list) do order.interrupted = 0 end
    if current then tell("building", current.order.what, "") end
end

function Build.clear()
    local what = current and current.order.what or (list[1] and list[1].what) or ""
    list = {}
    held = false
    local npc = her()
    if current and npc then npc:buildFinished(false) end
    current = nil
    tell("cancelled", what, "")
    saveList()
end

-- His way to call it off: in her menu (the button in her bar, or right-click Amy >) while she has something to build.
require "LLMNPC_Chat"
LLMNPC_ChatMenu.add("build", function(context)
    local left = Build.left()
    if left == 0 then return end
    context:addOption(LLMNPC_T("Tell %1 to stop building (%2 left)", herName(), left), nil, function()
        Build.clear()
        note(LLMNPC_T("%1 stops building.", herName()), 255, 255, 255)
    end)
end, 40)

Events.OnTick.Add(onTick)
