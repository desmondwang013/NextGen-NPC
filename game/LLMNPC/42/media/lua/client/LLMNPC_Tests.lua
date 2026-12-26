-- Job tests (developers; 2026-11-20: "write some scripts to do some easy test, so I could check with my
-- own eyes that these jobs she could actually do"). Right-click anywhere: "Job tests (developers)", shown only
-- with that mod option ticked. Each test puts what the job needs in her things (and plows a few rows, parks a
-- car, scratches his hand...), says what it did and what the place still lacks, then types a request into
-- her chat box: Enter sends it, and she does it through her own brain, as she would in play.
-- Test-only: comes out with LLMNPC_Spike.lua before release.

LLMNPC_Tests = LLMNPC_Tests or {}
local Tests = LLMNPC_Tests

local NEAR = 12                 -- he stands this near her to run a test

local function her()
    return LLMNPC_Link and LLMNPC_Link.npc and LLMNPC_Link.npc() or nil
end

local function note(text, bad)
    local player = getPlayer()
    if player then
        if bad then player:setHaloNote(text, 235, 110, 90, 500) else player:setHaloNote(text, 140, 220, 140, 500) end
    end
    print("[LLMNPC] test: " .. text)
end

-- Her things: count of each type, made fresh. Remembered, so the next test takes back what is left of
-- them: piled up over a run they overloaded her, and walking under a heavy load hurt her (2026-11-20).
Tests.given = Tests.given or {}
local function give(npc, fullType, count)
    local made = {}
    for _ = 1, count or 1 do
        local item = npc:getInventory():AddItem(fullType)
        if item then
            made[#made + 1] = item
            Tests.given[#Tests.given + 1] = item
        end
    end
    return made
end

-- The nearest vehicle within tiles of her.
local function nearestVehicle(npc, tiles)
    local sq = npc:getCurrentSquare()
    if not sq then return nil end
    local best, bestGap
    for dx = -tiles, tiles do
        for dy = -tiles, tiles do
            local s = getCell():getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
            local v = s and s:getVehicleContainer()
            local gap = dx * dx + dy * dy
            if v and (not bestGap or gap < bestGap) then best, bestGap = v, gap end
        end
    end
    return best
end

-- A gas can with this many litres of petrol in it, given to her.
local function canWith(npc, litres)
    local can = give(npc, "Base.PetrolCan")[1]
    local fc = can and can:getFluidContainer()
    if fc then
        fc:Empty()
        if litres > 0 then fc:addFluid(Fluid.Petrol, litres) end
    end
    return can
end

-- Her things and those in her bags, as { item, box }.
local function allHers(npc)
    local out = {}
    local function walk(box)
        local items = box:getItems()
        for i = 0, items:size() - 1 do
            local item = items:get(i)
            out[#out + 1] = { item = item, box = box }
            if item.getInventory and item:getInventory() then walk(item:getInventory()) end
        end
    end
    walk(npc:getInventory())
    return out
end

-- What she owned before a run of tests (Tests.keepNow): the rest is taken back before each test, in her hands too.
-- Only what a test gave her was taken back, and what the jobs made (rags, boards, meat, a live rabbit of 18 from the
-- traps, full gas cans) piled up until she went down under it (2026-12-14).
function Tests.keepNow(npc)
    npc = npc or her()
    Tests.baseline = {}
    for _, e in ipairs(allHers(npc)) do Tests.baseline[e.item:getID()] = true end
    return #allHers(npc)
end

local function takeBackAll(npc)
    local taken = 0
    for _, e in ipairs(allHers(npc)) do
        local item = e.item
        if not Tests.baseline[item:getID()] and not (npc:getWornItems() and npc:getWornItems():contains(item)) then
            if npc:getPrimaryHandItem() == item then npc:setPrimaryHandItem(nil) end
            if npc:getSecondaryHandItem() == item then npc:setSecondaryHandItem(nil) end
            e.box:DoRemoveItem(item)
            taken = taken + 1
        end
    end
    Tests.given = {}
    return taken
end

-- What earlier tests gave her and she still has (not in her hands or on her): back out of her things.
local function takeBack(npc)
    if Tests.baseline then return takeBackAll(npc) end
    local taken = 0
    for _, item in ipairs(Tests.given) do
        local box = item:getContainer()
        if box and npc:getInventory():containsRecursive(item) and not npc:isEquipped(item)
                and not (npc:getWornItems() and npc:getWornItems():contains(item)) then
            box:DoRemoveItem(item)
            taken = taken + 1
        end
    end
    Tests.given = {}
    return taken
end

local function within(npc, tiles, test)
    local sq = npc:getCurrentSquare()
    if not sq then return nil end
    for dx = -tiles, tiles do
        for dy = -tiles, tiles do
            local s = getCell():getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
            if s then
                local found = test(s)
                if found then return found end
            end
        end
    end
    return nil
end

local function hasTree(s) return s:getTree() ~= nil and s:getTree() or nil end
local function isWater(s)
    local p = s:getProperties()
    return p and p:has(IsoFlagType.water) and s or nil
end

-- A fence or a wall on the square's edges (the first car straddled a picket fence, and she got out on the
-- far side of it).
local function fenced(s)
    for _, flag in ipairs({ IsoFlagType.collideN, IsoFlagType.collideW, IsoFlagType.HoppableN, IsoFlagType.HoppableW }) do
        local props = s:getProperties()
        if props and props:has(flag) then return true end
    end
    return false
end

-- Nothing fenced or walled on the straight line from him to the square (the zombies landed in a fenced
-- yard and never reached her).
local function clearLine(player, s)
    local x0, y0 = player:getX(), player:getY()
    local steps = math.ceil(math.max(math.abs(s:getX() - x0), math.abs(s:getY() - y0)) * 2)
    for i = 1, steps do
        local q = getCell():getGridSquare(x0 + (s:getX() + 0.5 - x0) * i / steps, y0 + (s:getY() + 0.5 - y0) * i / steps, s:getZ())
        if not q or fenced(q) or not q:isOutside() then return false end
    end
    return true
end

-- A free outdoor square in a ring around him, with room around it (for the car), reached in a straight
-- line from him over open ground.
local function openGround(player, from, to, room)
    for r = from, to do
        for dx = -r, r do
            for dy = -r, r do
                if math.abs(dx) == r or math.abs(dy) == r then
                    local s = getCell():getGridSquare(player:getX() + dx, player:getY() + dy, player:getZ())
                    local ok = s and s:isOutside() and s:isFree(false)
                    for ax = -room, room do
                        for ay = -room, room do
                            if ok then
                                local a = getCell():getGridSquare(s:getX() + ax, s:getY() + ay, s:getZ())
                                ok = a ~= nil and a:isOutside() and a:isFree(false) and not a:getVehicleContainer()
                                    and not fenced(a)
                            end
                        end
                    end
                    if ok and clearLine(player, s) then return s end
                end
            end
        end
    end
    return nil
end

-- Every seat's door (and the second door some seats have), unlocked.
function Tests.unlock(car)
    for seat = 0, car:getMaxPassengers() - 1 do
        for _, part in ipairs({ car:getPassengerDoor(seat), car:getPassengerDoor2(seat) }) do
            local door = part and part:getDoor()
            if door then door:setLocked(false) end
        end
    end
end

local function ask(line)
    if not line or line == "" or not LLMNPC_Chat then return end
    local window = LLMNPC_Chat.open(nil, true)
    if window and window.entry then
        window.entry:setText(line)
        window.entry:focus()
    end
end

-- Each test: what it sets up (returns a note and a warning when the place lacks something) and what he asks.
local TESTS = {
    {
        name = "Chop trees",
        line = "Can you chop down two trees around here for wood?",
        setup = function(npc)
            give(npc, "Base.Axe")
            local warn = not within(npc, 15, hasTree) and "No trees within 15 tiles of her: walk her near some first." or nil
            return "Gave her an axe.", warn
        end,
    },
    {
        name = "Barricade a window",
        line = "Board up one of the windows in here, please.",
        setup = function(npc)
            give(npc, "Base.Hammer"); give(npc, "Base.Plank", 4); give(npc, "Base.Nails", 12)
            local sq = npc:getCurrentSquare()
            local warn = not (sq and sq:getBuilding()) and "She is outdoors: bring her inside a house first." or nil
            return "Gave her a hammer, 4 planks and 12 nails.", warn
        end,
    },
    {
        name = "Take furniture apart",
        line = "Take apart one of the chairs or tables in this room.",
        setup = function(npc)
            give(npc, "Base.Hammer"); give(npc, "Base.Screwdriver"); give(npc, "Base.Saw")
            return "Gave her a hammer, a screwdriver and a saw.", nil
        end,
    },
    {
        name = "Fill water",
        line = "Fill those two empty bottles with water.",
        setup = function(npc)
            for _, bottle in ipairs(give(npc, "Base.WaterBottle", 2)) do
                pcall(function() bottle:getFluidContainer():Empty() end)
            end
            return "Gave her 2 empty water bottles (a sink, a rain barrel or a river must be near).", nil
        end,
    },
    {
        name = "Read a book",
        line = "Read the carpentry book I gave you.",
        setup = function(npc)
            give(npc, "Base.BookCarpentry1")
            return "Gave her Carpentry volume 1 (she needs light to read).", nil
        end,
    },
    {
        name = "Fish",
        line = "Catch us a couple of fish.",
        setup = function(npc)
            give(npc, "Base.FishingRod"); give(npc, "Base.Worm", 5)
            local warn = not within(npc, 20, isWater) and "No water within 20 tiles of her: take her to a river or a lake." or nil
            return "Gave her a fishing rod and 5 worms.", warn
        end,
    },
    {
        name = "Garden",
        line = "Plant the carrot seeds in those furrows and water them.",
        setup = function(npc, player)
            give(npc, "Base.CarrotSeed", 12)
            for _, can in ipairs(give(npc, "Base.WateredCan")) do
                pcall(function()
                    local fc = can:getFluidContainer()
                    fc:Empty()
                    fc:addFluid(Fluid.Water, fc:getCapacity())
                end)
            end
            local props = farming_vegetableconf and farming_vegetableconf.props and farming_vegetableconf.props["Carrots"]
            local taught = ""
            if props and props.seasonRecipe and not npc:isRecipeActuallyKnown(props.seasonRecipe) then
                npc:learnRecipe(props.seasonRecipe)
                taught = " Taught her to grow carrots."
            end
            local plowed = 0
            if SFarmingSystem and SFarmingSystem.instance then
                local start = openGround(player, 2, 6, 1)
                if start then
                    for i = 0, 2 do
                        local s = getCell():getGridSquare(start:getX() + i, start:getY(), start:getZ())
                        if s and s:isOutside() and s:isFree(false) and pcall(function() SFarmingSystem.instance:plow(s) end) then
                            plowed = plowed + 1
                        end
                    end
                end
            end
            local warn = plowed == 0 and "Could not plow any furrows here: stand on open ground outdoors." or nil
            return "Plowed " .. plowed .. " furrows near you; gave her 12 carrot seeds and a full watering can." .. taught, warn
        end,
    },
    {
        name = "Dig furrows",
        line = "Dig three new furrows here for a vegetable patch.",
        setup = function(npc, player)
            local ground = 0
            for dx = -8, 8 do
                for dy = -8, 8 do
                    local s = getCell():getGridSquare(player:getX() + dx, player:getY() + dy, player:getZ())
                    if s and s:isOutside() and not s:getBuilding() and pcall(ISFarmingMenu.canDigHereSquare, s)
                        and ISFarmingMenu.canDigHereSquare(s) then ground = ground + 1 end
                end
            end
            local tool = npc:getInventory():getFirstEvalRecurse(function(i) return i:hasTag(ItemTag.DIG_PLOW) end)
            local warn = ground < 3 and "No open dirt or grass to dig within 8 tiles of you: stand on a lawn or a field." or nil
            return ground .. " squares she could dig near you. She digs " .. (tool and ("with her " .. tool:getDisplayName())
                or "by hand (she carries no trowel or shovel)") .. ", next to any furrows already there.", warn
        end,
    },
    {
        name = "Pull up grass",
        line = "Pull up the tall grass around here, a few squares of it.",
        setup = function(npc, player)
            local tall = 0
            for dx = -10, 10 do
                for dy = -10, 10 do
                    local s = getCell():getGridSquare(player:getX() + dx, player:getY() + dy, player:getZ())
                    local objects = s and s:getObjects()
                    for i = 0, (objects and objects:size() or 0) - 1 do
                        local sprite = objects:get(i):getSprite()
                        if sprite and sprite:getProperties() and sprite:getProperties():has(IsoFlagType.canBeRemoved) then
                            tall = tall + 1
                            break
                        end
                    end
                end
            end
            local warn = tall == 0 and "No tall grass within 10 tiles of you: find a patch of it first." or nil
            return tall .. " squares of tall grass within 10 tiles of you.", warn
        end,
    },
    {
        name = "Take this from me",
        line = nil,
        setup = function(npc, player)
            player:getInventory():AddItem("Base.Hammer")
            return "Gave you a hammer. Right-click it in your inventory, pick \"Talk to Amy about this\" and say \"take this\". She should walk over and put it in her things (still yours: \"give it back\" returns it).", nil
        end,
    },
    {
        name = "Set traps",
        line = "Set these two snare traps out here, with the carrots for bait.",
        setup = function(npc)
            give(npc, "Base.TrapSnare", 2); give(npc, "Base.Carrots", 2)
            local sq = npc:getCurrentSquare()
            local warn = (sq and sq:getBuilding()) and "She is indoors: bring her outside first (the woods are best)." or nil
            return "Gave her 2 snare traps and 2 carrots.", warn
        end,
    },
    {
        name = "Check traps",
        line = "Go check the trap over there.",
        setup = function(npc, player)
            -- A snare holding a rabbit, a few tiles from her: placed and filled by the game's own trap code
            -- (as its debug "Add Animal").
            local spot = within(npc, 5, function(s)
                if s:isOutside() and not s:getBuilding() and s:isFree(false) and not s:getTree()
                        and s:getMovingObjects():size() == 0
                        and math.abs(s:getX() - npc:getX()) + math.abs(s:getY() - npc:getY()) >= 3 then
                    return s
                end
            end)
            if not spot then return "No open ground outdoors near her.", "Bring her outside first." end
            local item = npc:getInventory():AddItem("Base.TrapSnare")
            local bo = TrapBO:new(npc, item)
            bo.player = npc:getPlayerNum()
            bo:create(spot:getX(), spot:getY(), spot:getZ(), false, bo:getSprite())
            -- The game registers the trap a tick later: the rabbit goes in then.
            local x, y, z = spot:getX(), spot:getY(), spot:getZ()
            local function addRabbit()
                local trap = STrapSystem.instance:getLuaObjectAt(x, y, z)
                if not trap then return end
                Events.OnTick.Remove(addRabbit)
                for _, a in ipairs(TrapAnimals) do
                    if a.type == "rabbit" then trap:setAnimal(a) end
                end
            end
            Events.OnTick.Add(addRabbit)
            give(npc, "Base.Carrots")
            return "Set a snare with a rabbit in it at " .. x .. "," .. y .. ", and gave her a carrot to bait it again.", nil
        end,
    },
    {
        name = "Tend animals",
        line = "Take care of the animals: water them, feed them, milk the cow and shear the sheep.",
        setup = function(npc)
            -- A cow, a ewe and a hen a few tiles from her (the game's own debug spawning), thirsty and hungry, the
            -- cow full of milk and the ewe of wool.
            local made = {}
            for _, kind in ipairs({ "cow", "ewe", "hen" }) do
                local spot = within(npc, 6, function(s)
                    if s:isOutside() and not s:getBuilding() and s:isFree(false) and s:getMovingObjects():size() == 0
                            and not s:getTree() and math.abs(s:getX() - npc:getX()) + math.abs(s:getY() - npc:getY()) >= 3
                            and not made[s:getX() .. "," .. s:getY()] then
                        return s
                    end
                end)
                local def = AnimalDefinitions.getDef(kind)
                if spot and def then
                    made[spot:getX() .. "," .. spot:getY()] = true
                    local a = addAnimal(getCell(), spot:getX(), spot:getY(), spot:getZ(), kind, def:getBreeds():get(0))
                    a:addToWorld()
                    a:setWild(false)
                    a:getBehavior():setBlockMovement(true)   -- stays put for the test (unpenned animals wander off)
                    a:getStats():set(CharacterStat.THIRST, 0.6)
                    a:getStats():set(CharacterStat.HUNGER, 0.6)
                    -- As the game's debug "Set milk" / "Set wool" (a cow gives milk only after a calf otherwise).
                    if a:getData():canHaveMilk() then
                        a:getData():setMaxMilkActual(10)
                        a:getData():setMilkQuantity(10)
                    end
                    if a:canBeSheared() then a:getData():setWoolQuantity(10, true) end
                end
            end
            -- A bottle, not a bucket: a full bucket weighs 9 and overloaded her (2026-11-25).
            local water = give(npc, "Base.WaterBottle")[1]
            if water and water:getFluidContainer() then water:getFluidContainer():addFluid(Fluid.Water, water:getFluidContainer():getCapacity()) end
            give(npc, "Base.Bucket"); give(npc, "Base.SheepShears"); give(npc, "Base.AnimalFeedBag")
            local sq = npc:getCurrentSquare()
            return "Brought a cow, a ewe and a hen near her (thirsty, hungry, full of milk and wool) and gave her a bottle of water, an empty bucket, shears and a bag of animal feed.",
                (sq and sq:getBuilding()) and "She is indoors: bring her outside first." or nil
        end,
    },
    {
        name = "Herd animals",
        line = "Take the cow, the sheep and the hen into the pen.",
        setup = function(npc)
            -- A cow, a ewe and a hen a few tiles from her, free to walk; two ropes; a pen (an animal zone, unfenced)
            -- 10 or more tiles away, made once and used again.
            local made = {}
            local function open(s, near, far)
                local d = math.abs(s:getX() - npc:getX()) + math.abs(s:getY() - npc:getY())
                return s:isOutside() and not s:getBuilding() and s:isFree(false) and s:getMovingObjects():size() == 0
                    and not s:getTree() and d >= near and d <= far and not made[s:getX() .. "," .. s:getY()]
            end
            for _, kind in ipairs({ "cow", "ewe", "hen" }) do
                local spot = within(npc, 6, function(s) if open(s, 3, 6) then return s end end)
                local def = AnimalDefinitions.getDef(kind)
                if spot and def then
                    made[spot:getX() .. "," .. spot:getY()] = true
                    local a = addAnimal(getCell(), spot:getX(), spot:getY(), spot:getZ(), kind, def:getBreeds():get(0))
                    a:addToWorld()
                    a:setWild(false)
                end
            end
            local pen = DesignationZoneAnimal.getZoneByName("LLMNPC test pen")
            local where = "the test pen from before"
            if not pen then
                local spot = within(npc, 16, function(s)
                    if not open(s, 10, 16) then return nil end
                    for dx = -2, 2 do
                        for dy = -2, 2 do
                            local t = getCell():getGridSquare(s:getX() + dx, s:getY() + dy, s:getZ())
                            if not t or t:getBuilding() or not t:isFree(false) then return nil end
                        end
                    end
                    return s
                end)
                if not spot then return "No open ground for a pen near her.", "Bring her outside onto open ground first." end
                DesignationZoneAnimal.new("LLMNPC test pen", spot:getX() - 2, spot:getY() - 2, spot:getZ(), spot:getX() + 3, spot:getY() + 3, true)
                where = "a new 5 by 5 pen at " .. spot:getX() .. "," .. spot:getY()
            end
            give(npc, "Base.Rope"); give(npc, "Base.Rope")
            local sq = npc:getCurrentSquare()
            return "Brought a cow, a ewe and a hen near her, gave her 2 ropes, and marked " .. where .. " (no fence).",
                (sq and sq:getBuilding()) and "She is indoors: bring her outside first." or nil
        end,
    },
    {
        name = "Slaughter",
        line = "Kill the pig and butcher it.",
        setup = function(npc)
            -- A pig held still a few tiles from her, and a hunting knife (it both kills and butchers).
            local spot = within(npc, 5, function(s)
                if s:isOutside() and not s:getBuilding() and s:isFree(false) and s:getMovingObjects():size() == 0
                        and not s:getTree() and math.abs(s:getX() - npc:getX()) + math.abs(s:getY() - npc:getY()) >= 2 then
                    return s
                end
            end)
            local def = AnimalDefinitions.getDef("sow")
            if not spot or not def then return "No open ground near her.", "Bring her outside onto open ground first." end
            local a = addAnimal(getCell(), spot:getX(), spot:getY(), spot:getZ(), "sow", def:getBreeds():get(0))
            a:addToWorld()
            a:setWild(false)
            a:getBehavior():setBlockMovement(true)
            give(npc, "Base.HuntingKnife")
            return "Brought a pig (a sow) next to her and gave her a hunting knife.", nil
        end,
    },
    {
        name = "Siphon",
        line = "Siphon the gas out of the nearest car into the gas can.",
        setup = function(npc)
            -- 15 litres in the nearest vehicle's tank, an empty gas can and a rubber hose.
            local v = nearestVehicle(npc, 25)
            local tank = v and v:getPartById("GasTank")
            if not tank then return "No vehicle with a gas tank near her.", "Bring her near a car first." end
            tank:setContainerContentAmount(15)
            v:transmitPartModData(tank)
            canWith(npc, 0)
            give(npc, "Base.RubberHose")
            return "Put 15 litres in the nearest car's tank and gave her an empty gas can and a rubber hose.", nil
        end,
    },
    {
        name = "Refuel generator",
        line = "Put the gas into the generator.",
        setup = function(npc)
            -- An empty generator on open ground a few tiles from her, and a full gas can.
            local spot = within(npc, 5, function(s)
                if s:isOutside() and s:isFree(false) and s:getObjects():size() <= 1 and s:getMovingObjects():size() == 0
                        and not s:getTree() and math.abs(s:getX() - npc:getX()) + math.abs(s:getY() - npc:getY()) >= 3 then
                    return s
                end
            end)
            if not spot then return "No open ground near her.", "Bring her outside onto open ground first." end
            local g = IsoGenerator.new(instanceItem("Base.Generator"), getCell(), spot)
            g:setFuel(0)
            canWith(npc, 10)
            return "Put an empty generator at " .. spot:getX() .. "," .. spot:getY() .. " and gave her a full gas can (10 litres).", nil
        end,
    },
    {
        name = "Refuel car",
        line = "Fill up the nearest car from the gas can.",
        setup = function(npc)
            local v = nearestVehicle(npc, 25)
            local tank = v and v:getPartById("GasTank")
            if not tank then return "No vehicle with a gas tank near her.", "Bring her near a car first." end
            tank:setContainerContentAmount(5)
            v:transmitPartModData(tank)
            canWith(npc, 10)
            return "Left 5 litres in the nearest car's tank and gave her a full gas can (10 litres).", nil
        end,
    },
    {
        name = "Gas pump",
        line = "Fill the gas can at the pump.",
        setup = function(npc)
            -- A gas pump (with fuel) put beside the nearest car's filler, once; the car's tank down to 5 litres, and
            -- an empty gas can. Then ask her to fill up the car at the pump.
            local v = nearestVehicle(npc, 25)
            local tank = v and v:getPartById("GasTank")
            local at = tank and tank:getArea() and v:getAreaCenter(tank:getArea())
            if not at then return "No vehicle with a gas tank near her.", "Bring her near a car first." end
            local pump = ISVehiclePartMenu.getNearbyFuelPump(v)
            if not pump then
                local fx, fy = math.floor(at:getX()), math.floor(at:getY())
                for _, d in ipairs({ { 2, 0 }, { -2, 0 }, { 0, 2 }, { 0, -2 }, { 1, 1 }, { -1, 1 }, { 1, -1 }, { -1, -1 } }) do
                    local s = getCell():getGridSquare(fx + d[1], fy + d[2], v:getZ())
                    if s and s:isFree(false) and not s:getVehicleContainer() and not s:getTree() then
                        pump = IsoObject.new(getCell(), s, "location_shop_fossoil_01_12")
                        s:AddTileObject(pump)
                        break
                    end
                end
            end
            if not pump then return "No free square beside the car's filler.", "Try another car." end
            pump:setPipedFuelAmount(200)
            tank:setContainerContentAmount(5)
            v:transmitPartModData(tank)
            canWith(npc, 0)
            return "A gas pump with fuel stands at " .. pump:getX() .. "," .. pump:getY() .. " beside the nearest car (5 litres left in its tank); gave her an empty gas can. After she fills it, ask her to fill up the car at the pump.", nil
        end,
    },
    {
        name = "Generator",
        line = "Read the generator magazine, then hook up the generator and turn it on.",
        setup = function(npc)
            -- The nearest generator (or a new one on open ground), unhooked, off, half fuelled and worn; the magazine
            -- that teaches generators and some electronics scrap.
            local sq = npc:getCurrentSquare()
            local g
            for dx = -15, 15 do
                for dy = -15, 15 do
                    local s = sq and getCell():getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
                    local objects = s and s:getObjects()
                    for i = 0, (objects and objects:size() or 0) - 1 do
                        if instanceof(objects:get(i), "IsoGenerator") then g = objects:get(i) end
                    end
                end
            end
            if not g then
                local spot = within(npc, 5, function(s)
                    if s:isOutside() and s:isFree(false) and s:getObjects():size() <= 1 and s:getMovingObjects():size() == 0
                            and not s:getTree() and math.abs(s:getX() - npc:getX()) + math.abs(s:getY() - npc:getY()) >= 3 then
                        return s
                    end
                end)
                if not spot then return "No open ground near her.", "Bring her outside onto open ground first." end
                g = IsoGenerator.new(instanceItem("Base.Generator"), getCell(), spot)
            end
            g:setActivated(false)
            g:setConnected(false)
            g:setFuel(g:getMaxFuel() / 2)
            g:setCondition(70)
            give(npc, "Base.ElectronicsMag4")
            give(npc, "Base.ElectronicsScrap", 6)
            return "The generator at " .. g:getX() .. "," .. g:getY() .. " is unhooked, off, half fuelled, at 70% condition. Gave her the generator magazine and 6 electronics scrap. Then try: fix the generator, move it next to me, turn it off.", nil
        end,
    },
    {
        name = "Repair",
        line = "Fix up your bat, and patch the holes in your clothes.",
        setup = function(npc)
            -- A worn baseball bat and duct tape; a hole torn in the top she wears, with a needle, thread and ripped sheets.
            local bat = give(npc, "Base.BaseballBat")[1]
            if bat then bat:setCondition(math.max(1, math.floor(bat:getConditionMax() / 3))) end
            give(npc, "Base.DuctTape")
            local holed = npc:addHole(BloodBodyPartType.Torso_Upper)
            npc:resetModel()
            give(npc, "Base.Needle")
            give(npc, "Base.Thread")
            give(npc, "Base.RippedSheets", 2)
            return "Gave her a worn baseball bat (" .. (bat and (bat:getCondition() .. "/" .. bat:getConditionMax()) or "?")
                .. ") and duct tape; " .. (holed and "tore a hole in the top she wears" or "could not tear a hole (nothing worn on her chest?)")
                .. "; gave her a needle, thread and 2 ripped sheets. The duct tape repair needs a table or counter nearby.", nil
        end,
    },
    {
        name = "Clean",
        line = "Clean up the blood around here.",
        setup = function(npc)
            -- Blood splattered on a few squares around her, and bleach and a mop.
            local sq = npc:getCurrentSquare()
            local n = 0
            for _, d in ipairs({ { 1, 0 }, { 2, 1 }, { 0, 2 }, { -1, 1 } }) do
                local s = getCell():getGridSquare(sq:getX() + d[1], sq:getY() + d[2], sq:getZ())
                if s and s:getChunk() then
                    for _ = 1, 3 do s:getChunk():addBloodSplat(s:getX() + ZombRandFloat(0.2, 0.8), s:getY() + ZombRandFloat(0.2, 0.8), s:getZ(), ZombRand(20)) end
                    n = n + 1
                end
            end
            give(npc, "Base.Bleach")
            give(npc, "Base.Mop")
            return "Splattered blood on " .. n .. " squares around her and gave her bleach and a mop.", nil
        end,
    },
    {
        name = "Unbarricade",
        line = "Take the boards off that boarded-up window.",
        setup = function(npc)
            -- A hammer; the window must already be boarded up (the Barricade test does that).
            give(npc, "Base.Hammer")
            return "Gave her a hammer. Stand near a boarded-up window (run the Barricade test first if there is none).", nil
        end,
    },
    {
        name = "Journal",
        line = nil,
        setup = function(npc)
            -- A journal and a pen, and today's entry not written yet: from 18:00 to 23:59, when it is quiet and light
            -- enough, she should write by herself (her brain is told it is time).
            give(npc, "Base.Journal")
            give(npc, "Base.Pen")
            local r = ModData.getOrCreate("LLMNPC_Journal")
            r.writtenDay = nil
            return "Gave her a journal and a pen. Between 18:00 and midnight, somewhere quiet and lit, she should write today's entry by herself. Read it afterwards: ask her to give you the journal, or look in her things.", nil
        end,
    },
    {
        name = "Too much to carry",
        line = nil,
        setup = function(npc, player)
            -- Planks (3 each), then hammers (1.5), until less room is left under the most she takes (1.75 times
            -- her carry limit, LLMNPC_Bridge) than his hammer weighs.
            local inv = npc:getInventory()
            local most = npc:getMaxWeight() * 1.75
            local function room() return most - inv:getCapacityWeight() end
            local added = 0
            while room() >= 4.5 and added < 20 do
                give(npc, "Base.Plank")
                added = added + 1
            end
            while room() >= 1.5 and added < 25 do
                give(npc, "Base.Hammer")
                added = added + 1
            end
            player:getInventory():AddItem("Base.Hammer")
            return "Loaded her to " .. string.format("%.1f", inv:getCapacityWeight()) .. " of the " .. string.format("%.1f", most)
                .. " she takes at most, and gave you a hammer. Drag the hammer into her things, or ask her to take it (\"Talk to Amy about this\"): she should refuse, saying she can't carry any more. The next test takes the planks and nails back.", nil
        end,
    },
    {
        name = "Cook",
        line = "Cook that steak for us.",
        setup = function(npc)
            give(npc, "Base.Steak"); give(npc, "Base.Pan")
            return "Gave her a raw steak and a frying pan (a stove with power, or a lit fire, must be near).", nil
        end,
    },
    {
        name = "Craft",
        line = "Tear those two sheets into rags.",
        setup = function(npc)
            give(npc, "Base.Sheet", 2)
            return "Gave her 2 sheets.", nil
        end,
    },
    {
        name = "Build",
        line = nil,
        setup = function(npc, player)
            -- What one cross takes and no more: planks weigh 3 each, and 8 of them overloaded her (2026-11-21).
            give(npc, "Base.Hammer"); give(npc, "Base.Plank", 2); give(npc, "Base.Nails", 2)
            -- The game hands him a build cursor only for what he could build himself: the same for him.
            local mine = player:getInventory()
            mine:AddItem("Base.Hammer"); mine:AddItem("Base.Plank"); mine:AddItem("Base.Plank")
            mine:AddItem("Base.Nails"); mine:AddItem("Base.Nails")
            return "Gave her a hammer, 2 planks and 2 nails, and you a hammer, 2 planks and 2 nails (the game shows a build cursor only for what you could build yourself). Open Building on the left, search \"Wooden Cross\" (no skill needed), double-click it, and middle-click where she should build it.", nil
        end,
    },
    {
        name = "Forage",
        line = "Forage around here for a bit.",
        setup = function() return "Nothing to give: foraging needs no tools.", nil end,
    },
    {
        name = "Search the house",
        line = "Search this house for a water container.",
        setup = function(npc)
            local sq = npc:getCurrentSquare()
            local warn = not (sq and sq:getBuilding()) and "She is outdoors: bring her inside a house first." or nil
            return "Nothing to give.", warn
        end,
    },
    {
        name = "Bandage me",
        line = "My hand is bleeding, can you bandage it?",
        setup = function(npc, player)
            give(npc, "Base.Bandage", 2)
            -- God mode off for this one: on, it wiped the scratch at once and she found nothing to bandage
            -- (2026-12-14). The job suite turns it on again after the test.
            pcall(function() NpcBody.protectForTests(player, false) end)
            pcall(function() player:getBodyDamage():getBodyPart(BodyPartType.Hand_L):setScratched(true, true) end)
            return "Gave her 2 bandages and scratched your left hand (god mode off for this test).", nil
        end,
    },
    {
        name = "Eat",
        line = "You must be hungry. Eat the apple.",
        setup = function(npc)
            give(npc, "Base.Apple")
            pcall(function() npc:getStats():set(CharacterStat.HUNGER, 0.4) end)
            return "Gave her an apple and made her hungry.", nil
        end,
    },
    {
        name = "Hold a weapon",
        line = "Hold the machete from now on.",
        setup = function(npc)
            give(npc, "Base.Machete")
            return "Gave her a machete.", nil
        end,
    },
    {
        name = "Sleep in a bed",
        line = "You look exhausted. Go sleep in the bed.",
        setup = function(npc)
            pcall(function() npc:getStats():set(CharacterStat.FATIGUE, 0.8) end)
            return "Made her tired (a bed must be within 25 tiles, or she sleeps on the floor).", nil
        end,
    },
    {
        name = "Get in a car",
        line = "Get in the car.",
        setup = function(npc, player)
            local s = openGround(player, 4, 10, 2)
            if not s then return "", "No open ground for a car near you: go outside, onto a road or a lawn." end
            local car = addVehicleDebug("Base.CarNormal", IsoDirections.E, nil, s)
            -- Its doors unlocked (spawned locked, she rightly would not get in).
            if car then Tests.unlock(car) end
            return "Parked a car with unlocked doors at " .. s:getX() .. "," .. s:getY() .. ". After she is in, ask her to get out.", nil
        end,
    },
    {
        name = "Two zombies",
        line = nil,
        setup = function(npc, player)
            local s = openGround(player, 9, 14, 0)
            if not s then return "", "No open ground for them near you." end
            local list = addZombiesInOutfit(s:getX(), s:getY(), s:getZ(), 2, nil, 50)
            -- Headed for her: left alone they never noticed anyone and wandered off.
            for i = 0, (list and list:size() or 0) - 1 do
                local z = list:get(i)
                z:setTarget(npc)
                z:pathToCharacter(npc)
            end
            return "Two zombies at " .. s:getX() .. "," .. s:getY() .. ". You are protected; she fights by herself.", nil
        end,
    },
}

local function run(test)
    local player, npc = getPlayer(), her()
    if not player or not npc or npc:isDead() then return note("She is not here.", true) end
    if math.abs(player:getX() - npc:getX()) > NEAR or math.abs(player:getY() - npc:getY()) > NEAR then
        return note("Stand near her first.", true)
    end
    -- Every test protects him first (a test character died to zombies once, 2026-11-08).
    pcall(function() NpcBody.protectForTests(player, true) end)
    local taken = takeBack(npc)
    -- Down: helped up the way he does it, never healed where she lies (2026-12-14: healed lying down, her state
    -- said up and her body stayed on the ground). The run waits for her to stand.
    if npc:downState():sub(1, 4) == "down" then
        npc:helpUp()
        return note(test.name .. ": she was down; helped her up first. Run it again once she stands.", true)
    end
    -- Hurt or food sick from the last test (standing): well first, or this one tests her injuries, not the job.
    -- Food sickness drained her to the floor again each time she was helped up (2026-12-14).
    local sick = npc:getStats():get(CharacterStat.FOOD_SICKNESS) > 0
    if npc:getHealth() < 0.5 or sick then
        pcall(function()
            npc:getStats():set(CharacterStat.FOOD_SICKNESS, 0)
            npc:recoverForTests()
            npc:getBodyDamage():RestoreToFullHealth()
        end)
    end
    Tests.lastWarn = nil
    local ok, done, warn = pcall(test.setup, npc, player)
    Tests.lastWarn = (not ok and tostring(done)) or warn
    if ok and taken > 0 then done = done .. " (Took back " .. taken .. " things from earlier tests.)" end
    if not ok then return note(test.name .. ": the setup failed: " .. tostring(done), true) end
    pcall(ISInventoryPage.dirtyUI)
    if warn then
        note(test.name .. ": " .. (done ~= "" and (done .. " ") or "") .. warn, true)
    else
        note(test.name .. ": " .. done)
        ask(test.line)
    end
end

local function healHer()
    local npc = her()
    if not npc then return note("She is not here.", true) end
    npc:recoverForTests()
    npc:getBodyDamage():RestoreToFullHealth()
    note("Healed her: full health, no longer weak.")
end

local function fillMenu(context)
    if not her() then return end
    if not (LLMNPC_Options and LLMNPC_Options.testsNow and LLMNPC_Options.testsNow()) then return end
    local root = context:addOption("Job tests (developers)")
    local sub = ISContextMenu:getNew(context)
    context:addSubMenu(root, sub)
    for _, t in ipairs(TESTS) do
        local option = sub:addOption(t.name, t, run)
        local tip = ISWorldObjectContextMenu.addToolTip()
        tip.description = t.line and ("Sets it up, then types: \"" .. t.line .. "\" (Enter sends it).") or "Sets it up."
        option.toolTip = tip
    end
    sub:addOption("Heal her fully", nil, healHer)
end

-- For scripted runs (Tests.run(Tests.byName("Fish"))) and reloads in a running game (one listener).
Tests.list, Tests.run, Tests.heal, Tests.menu = TESTS, run, healHer, fillMenu
function Tests.byName(name)
    for _, t in ipairs(TESTS) do if t.name == name then return t end end
    return nil
end
if not Tests.hooked then
    Tests.hooked = true
    require "LLMNPC_Chat"
    LLMNPC_ChatMenu.add("tests", function(context) return Tests.menu(context) end, 90)
end
