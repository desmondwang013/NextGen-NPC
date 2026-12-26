-- Her down and out, and the player's help: treatment, help up, a rest in a bed (split from the bridge, 2026-12-11).
require "LLMNPC_Bridge"

local L = LLMNPC_Link
local function her() return L.npc() end
-- Down and out (NpcDowned, 2026-11-15): her clocks, the outcome's affinity, the line her brain
-- hears when they meet again, the player's treatment (bandage her, then help her up), and her asking
-- for a rest in a bed while she is weak. (Carrying her to a bed was set aside: docs/archive.)
LLMNPC_Down = LLMNPC_Down or {}
local Down = LLMNPC_Down
local CAME_TO_TILES = 12
local CAME_TO_MS = 10000
local REST_ASK_TILES = 8
local REST_ASK_QUIET_TILES = 15
local REST_ASK_EVERY_HOURS = 6.0   -- a reminder of how she is, not a nag (2026-11-16: every 6 game hours)
local HOME_REACH_TILES = 12

local function downHome()
    local spot = BrainLink and BrainLink.homeSpot and BrainLink.homeSpot() or ""
    local x, y, z = spot:match("^([%-%d%.]+),([%-%d%.]+),([%-%d%.]+)$")
    if x then return tonumber(x), tonumber(y), tonumber(z), true end
    local o = L.saved().origin
    if o then return o.x, o.y, o.z, false end
    return nil
end

local function onDownOutcome(outcome)
    local record = L.saved()
    local A = LLMNPC_Affinity
    if outcome == "rescued" then
        if not record.rescuedOnce and A and A.add then A.add(A.RESCUED or 100, "treated her and helped her up", nil) end
        record.rescuedOnce = true
    elseif outcome == "abandoned" then
        if A and A.add then A.add(-(A.ABANDONED or 80), "left her lying", nil) end
    end
    record.downCommentN = (record.downCommentN or 0) + 1
    record.downComment = record.downCommentN .. ":" .. outcome
    record.downCommentUntil = nil
    L.log("down: " .. outcome)
end

-- A treatment of his under way on her (the medical check, a bandage, a splint ...): every one the health
-- panel starts is a timed action of his with her as the other player.
local function treatingHer(player)
    local queue = ISTimedActionQueue.getTimedActionQueue(player)
    local current = queue and queue.queue and queue.queue[1]
    return current ~= nil and current.otherPlayer == her()
end

-- The health window open on her, with the mouse on it: he is choosing a treatment, and she keeps still (a step of
-- hers closes the game's window). Only with the mouse on it: a window left open aside held her frozen (2026-11-16).
local function choosingTreatment()
    local window = ISMedicalCheckAction and ISMedicalCheckAction.getHealthWindowForPlayer(her())
    return window ~= nil and window:getIsVisible() and window:isReallyVisible() and window:isMouseOver()
end

function Down.tick(player)
    if not her() then return "up" end
    -- She holds still while he treats her: only while an action of his on her runs. The open health panel
    -- held her: left open after a bandage, she stood frozen through every order after (2026-11-16).
    if player and (treatingHer(player) or choosingTreatment()) then her():holdStill(2) end
    her():downTick(player)
    local outcome = her():takeDownOutcome()
    if outcome ~= "" then onDownOutcome(outcome) end
    local phase = her():downPhase()
    if phase == "gone" then
        local x, y, z = downHome()
        if x then her():setDownHome(x, y, z) end
    end
    if her():lyingBed() then Down.lieOnBed() end
    return phase
end

-- The line for her brain, for a few seconds once they are together again and she is up.
function Down.cameTo(player)
    local record = L.saved()
    if not record.downComment or not her() or her():downPhase() ~= "up" or not player then return nil end
    if math.abs(player:getX() - her():getX()) > CAME_TO_TILES or math.abs(player:getY() - her():getY()) > CAME_TO_TILES then
        return nil
    end
    local now = getTimestampMs()
    record.downCommentUntil = record.downCommentUntil or (now + CAME_TO_MS)
    local line = record.downComment
    if now > record.downCommentUntil then
        record.downComment = nil
        record.downCommentUntil = nil
    end
    return line
end

local function zombiesWithin(who, tiles)
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do
        local z = list:get(i)
        if not z:isDead() and not LLMNPC_Others.is(z) and math.abs(z:getX() - who:getX()) <= tiles and math.abs(z:getY() - who:getY()) <= tiles then return true end
    end
    return false
end

-- Weak, up, the player near, nothing close, and home (or anywhere with no home): time to ask for a rest
-- in a bed. Once an hour of game time at most; the number tells her brain it is a new ask.
local restAskUntil = 0
function Down.restAsk(player)
    if not her() or not player or not her():isWeak() or her():downPhase() ~= "up" or her():sleepingNow() then return nil end
    local record = L.saved()
    local now = getTimestampMs()
    if record.restAskN and now < restAskUntil then return tostring(record.restAskN) end
    if math.abs(player:getX() - her():getX()) > REST_ASK_TILES or math.abs(player:getY() - her():getY()) > REST_ASK_TILES then return nil end
    local hours = getGameTime():getWorldAgeHours()
    if record.restAskAt and hours - record.restAskAt < REST_ASK_EVERY_HOURS then return nil end
    if zombiesWithin(her(), REST_ASK_QUIET_TILES) then return nil end
    local hx, hy, _, isHome = downHome()
    if isHome and (math.abs(her():getX() - hx) > HOME_REACH_TILES or math.abs(her():getY() - hy) > HOME_REACH_TILES) then return nil end
    record.restAskAt = hours
    record.restAskN = (record.restAskN or 0) + 1
    restAskUntil = now + CAME_TO_MS
    L.log("down: she asks to rest")
    return tostring(record.restAskN)
end

-- Resting in a bed (NpcCare's bed rest, while she is weak). Vanilla's get-on-bed (a debug option in B42) is run on her directly, since her own action
-- queue does not run: its spots beside the bed and its action are caught, she is put at the nearest
-- spot and the action started. The engine does not move her with the climb-in, and its asleep pose
-- hung over the side, so she is then placed along the bed, facing the foot, her head on the pillow
-- (0.7 of a tile in from the head end). On a double bed she takes the half she is nearer, not the
-- middle. The headboard is opposite the sprite's Facing property (a double bed facing W has it east;
-- SeatingManager's facing names the half, not the head; 2026-11-14).
-- (Her body holds her up on the mattress every frame: NpcBody.ON_MATTRESS.)
local HEAD = { W = { 1, 0 }, E = { -1, 0 }, N = { 0, 1 }, S = { 0, -1 } }
local PILLOW = 0.7
local lyingTriedAt = 0
local lyingFails = 0
local lyingAction, lyingFrom   -- the one climb onto the bed under way, and where she stood before it

-- Across the bed: the middle of a single bed; on a wider one, the middle of the half she is nearer.
local function across(start, width, mine)
    if width < 2 then return start + width / 2 end
    if mine < start + width / 2 then return start + width / 2 - 0.42 end
    return start + width / 2 + 0.42
end

local function bedPose(bed)
    local square = bed:getSquare()
    local sprite = bed:getSprite()
    local grid = sprite and sprite:getSpriteGrid()
    local x0, y0, w, h = square:getX(), square:getY(), 1, 1
    if grid then
        x0, y0 = square:getX() - grid:getSpriteGridPosX(sprite), square:getY() - grid:getSpriteGridPosY(sprite)
        w, h = grid:getWidth(), grid:getHeight()
    end
    local facing = sprite and sprite:getProperties() and sprite:getProperties():get("Facing")
    local head = HEAD[facing or ""] or HEAD.W
    -- In his bed with him (2026-12-10): the half he is not on.
    local rx, ry = her():getX(), her():getY()
    if her():sharingHisBed() then
        local p = LLMNPC_Base.player() or her()
        rx, ry = 2 * (x0 + w / 2) - p:getX(), 2 * (y0 + h / 2) - p:getY()
    end
    local x, y
    if head[1] ~= 0 then
        x = x0 + w / 2 + head[1] * (w / 2 - PILLOW)
        y = across(y0, h, ry)
    else
        x = across(x0, w, rx)
        y = y0 + h / 2 + head[2] * (h / 2 - PILLOW)
    end
    return x, y, -head[1], -head[2]
end

local function startGetOnBed(bed)
    local caught = {}
    local oldNearest, oldAdd = ISPathFindAction.pathToNearest, ISTimedActionQueue.add
    ISPathFindAction.pathToNearest = function(_, _, locations) caught.locations = locations; return { ignoreAction = true } end
    ISTimedActionQueue.add = function(action) if action and action.Type == "ISGetOnBedAction" then caught.action = action end end
    local ok = pcall(ISWorldObjectContextMenu.onGetOnBed, her(), bed)
    ISPathFindAction.pathToNearest, ISTimedActionQueue.add = oldNearest, oldAdd
    if not ok or not caught.locations or not caught.action then return false end
    local best, bestGap = nil, nil
    for i = 1, #caught.locations, 3 do
        local x, y = caught.locations[i], caught.locations[i + 1]
        local gap = (x - her():getX()) ^ 2 + (y - her():getY()) ^ 2
        if not bestGap or gap < bestGap then best, bestGap = { x, y }, gap end
    end
    lyingFrom = { her():getX(), her():getY() }
    her():setX(best[1]); her():setLastX(best[1]); her():setY(best[2]); her():setLastY(best[2])
    caught.action:waitToStart()
    caught.action:start()
    lyingAction = caught.action
    return true
end

-- One climb onto the bed that never got there, undone (2026-12-14: a new climb every 8 s, each one moving her
-- to a get-on spot, left her standing asleep in a closet with no animation, then frozen in one pose after waking):
-- the climb stopped, the bed's variables cleared, back where she stood, her animation set up again.
local function undoGetOnBed()
    if lyingAction then pcall(function() lyingAction:stop() end) end
    lyingAction = nil
    pcall(function() her():setOnBed(false) end)
    her():setVariable("OnBedStarted", false)
    pcall(function() her():clearVariable("OnBedAnim") end)
    if lyingFrom then
        her():setX(lyingFrom[1]); her():setLastX(lyingFrom[1]); her():setY(lyingFrom[2]); her():setLastY(lyingFrom[2])
    end
    lyingFrom = nil
    pcall(function() her():rebuildAnimation() end)
end

function Down.lieOnBed()
    local bed = her():lyingBed()
    if not bed then return end
    if her():isOnBed() and her():getVariableBoolean("OnBedStarted") then
        lyingAction, lyingFrom = nil, nil   -- on it: nothing to undo
        if her():getVariableString("OnBedAnim") ~= "Asleep" then her():setVariable("OnBedAnim", "Asleep") end
        local x, y, fx, fy = bedPose(bed)
        if math.abs(her():getX() - x) > 0.05 or math.abs(her():getY() - y) > 0.05 then
            her():setX(x); her():setLastX(x); her():setY(y); her():setLastY(y)
        end
        her():setTargetAndCurrentDirection(fx, fy)
        return
    end
    local now = getTimestampMs()
    if lyingAction then
        -- One climb at a time, given 12 s: on the bed by then, or it is undone and the bed given up.
        if now - lyingTriedAt < 12000 then return end
        L.log("down: never got onto the bed in 12 s: climb undone, bed given up")
        undoGetOnBed()
        her():lyingBedFailed()
        return
    end
    if now - lyingTriedAt < 8000 then return end
    lyingTriedAt = now
    if startGetOnBed(bed) then
        lyingFails = 0
        L.log("down: getting her onto the bed")
        return
    end
    lyingFails = lyingFails + 1
    L.log("down: could not get her onto the bed")
    if lyingFails >= 2 then
        lyingFails = 0
        her():lyingBedFailed()
    end
end

-- Her open wounds: every part that needs a bandage and has none, bleeding or not. (Until 2026-12-20 only the
-- bleeding ones: a bite that had stopped bleeding was left open, went on costing her health, and she was helped up
-- only to drop again within seconds, three times in a row.)
local function bleedingParts()
    local parts = her():getBodyDamage():getBodyParts()
    local out = {}
    for i = 0, parts:size() - 1 do
        local part = parts:get(i)
        if (part:bleeding() or part:getBandageNeededDamageLevel() > 0) and not part:bandaged() then out[#out + 1] = part end
    end
    return out
end

-- What there is to dress her with: his dressings first, then her own (supplies are shared; down, she cannot use them).
local function bandagesOf(player)
    local out = {}
    for _, inv in ipairs({ player:getInventory(), her():getInventory() }) do
        local found = inv:getAllEvalRecurse(function(item) return item:isCanBandage() end)
        for i = 0, found:size() - 1 do out[#out + 1] = found:get(i) end
    end
    return out
end

-- "Help Amy up": about ten seconds crouched beside her giving her a hand; then she rises.
LLMNPC_HelpUpAction = ISBaseTimedAction:derive("LLMNPC_HelpUpAction")

function LLMNPC_HelpUpAction:isValid()
    return her() ~= nil and her():downPhase() == "down" and #bleedingParts() == 0
end

function LLMNPC_HelpUpAction:waitToStart()
    self.character:faceThisObject(her())
    return self.character:shouldBeTurning()
end

function LLMNPC_HelpUpAction:update()
    self.character:faceThisObject(her())
end

function LLMNPC_HelpUpAction:start()
    self:setActionAnim("Loot")
    self:setAnimVariable("LootPosition", "Low")
end

function LLMNPC_HelpUpAction:perform()
    her():helpUp()
    ISBaseTimedAction.perform(self)
end

function LLMNPC_HelpUpAction:complete()
    return true
end

function LLMNPC_HelpUpAction:new(character)
    local o = ISBaseTimedAction.new(self, character)
    o.maxTime = 500
    o.stopOnWalk = true
    o.stopOnRun = true
    return o
end

-- The game's health window for her, or the one a mod put in its place: the game's own medical check, run at once.
-- (2026-12-20/21: its two-second bar read as a treatment done, and her panel's own list of wounds could not
-- treat any.) From "Treat Amy" while she stands and from the Health button of her panel.
function Down.examine(player)
    if not her() or not player then return false end
    her():holdStill(15)
    local herSquare = her():getSquare()
    if herSquare then luautils.walkAdj(player, herSquare, true) end
    local check = ISMedicalCheckAction:new(player, her())
    check.maxTime = 1
    ISTimedActionQueue.add(check)
    return true
end

-- "Treat Amy" (2026-11-15/16): one option that does what her state needs. Down: every bleeding
-- wound bandaged (the game's own bandaging), then "help her up". Up: the game's own Medical Check on her,
-- her health panel with every treatment (bandage, disinfect, stitch, splint ...), as for another player.
-- She stands still while it is open (the game stops a treatment when the patient moves).
local function tip(option, text)
    local t = ISToolTip:new()
    t.description = text
    option.toolTip = t
end

-- His right-click menu: the game's own options on her that ours replace come out of it.
local function cleanMenu(context, nearHer)
    if not her() then return end
    local down = her():downPhase() == "down"
    local function noWake()
        context:removeOptionByName(getText("ContextMenu_Wake_Other", L.name()))
        context:removeOptionByName("Wake up " .. L.name())
    end
    -- She counts as asleep while down, so the game offers to wake her; that is not how she comes to.
    if down then noWake() end
    if not nearHer then return end
    -- The game's own "Medical Check" on her goes too: Treat Amy is that, once she is with him.
    context:removeOptionByName(getText("ContextMenu_Medical_Check"))
    -- Before she has joined him, nothing of ours on her (2026-11-28); asleep, our own wake instead.
    if not LLMNPC_Story.recruited() or her():sleepingNow() then noWake() end
end

-- Ours, in her menu (right-click Amy > ..., or the button in her bar), when he is by her or clicked her: wake her,
-- treat her, the pack's own (a hug). Before she has joined him only Treat while she is down: she does not get up alone.
local function fillMenu(menu, player, near)
    if not near or not her() or not player then return end
    local down = her():downPhase() == "down"
    if not down and not LLMNPC_Story.recruited() then return end
    if not down and her():sleepingNow() then
        -- Asleep on the floor or in bed (2026-11-16): our own wake, which also gets her out of bed.
        menu:addOption(LLMNPC_T("Wake %1 up", L.name()), nil, function()
            L.clearSleepTalks()
            her():wakeUp("shaken")
        end)
    end
    if not down and LLMNPC_Packs then LLMNPC_Packs.call("herMenu", her(), player, menu) end
    if not down then
        local option = menu:addOption(LLMNPC_T("Treat %1", L.name()), nil, function() Down.examine(player) end)
        local wounds = bleedingParts()
        tip(option, #wounds > 0 and LLMNPC_T("Check her wounds and treat them (%1 open).", #wounds) or LLMNPC_T("Check her wounds and treat them."))
        return
    end
    local wounds = bleedingParts()
    local bandages = bandagesOf(player)
    local option = menu:addOption(LLMNPC_T("Treat %1", L.name()), nil, function()
        her():holdStill(12 + 8 * #wounds)
        local herSquare = her():getSquare()
        if herSquare then luautils.walkAdj(player, herSquare, true) end
        for i, part in ipairs(wounds) do
            local item = bandages[i]
            if not item then break end
            ISInventoryPaneContextMenu.transferIfNeeded(player, item)
            ISTimedActionQueue.add(ISApplyBandage:new(player, her(), item, part, true))
        end
        if down and #wounds <= #bandages then ISTimedActionQueue.add(LLMNPC_HelpUpAction:new(player)) end
    end)
    local plan = {}
    if #wounds > 0 then plan[#plan + 1] = LLMNPC_T(#wounds == 1 and "Bandage 1 open wound" or "Bandage %1 open wounds", #wounds) end
    if down then plan[#plan + 1] = LLMNPC_T("help her up") end
    if #wounds > 0 and #bandages == 0 then
        option.notAvailable = true
        tip(option, LLMNPC_T(#wounds == 1 and "You need 1 bandage for her open wounds; the two of you have none."
            or "You need %1 bandages for her open wounds; the two of you have none.", #wounds))
    elseif #wounds > #bandages then
        -- Fewer dressings than wounds: what there is goes on, and she stays down until the rest are dressed
        -- (until 2026-12-21 the option was off, and three bandages for five wounds helped nobody).
        local short = #wounds - #bandages
        tip(option, LLMNPC_T("Bandage %1 of her %2 open wounds. She needs %3 more before she can get up.", #bandages, #wounds, short))
    else
        tip(option, table.concat(plan, LLMNPC_T(", then ")) .. (LLMNPC_Text.translated() and "" or "."))
    end
end

Down.cleanMenu, Down.fill = cleanMenu, fillMenu
require "LLMNPC_Chat"
LLMNPC_ChatMenu.add("care", function(context, player, near) fillMenu(context, player, near) end, 20)
