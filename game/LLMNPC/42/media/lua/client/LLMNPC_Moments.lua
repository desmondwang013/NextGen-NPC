-- Moments (2026-12-11): small staging tools a character pack's scenes use, and one more pack hook.
--   Moments.pushIn(steps) / Moments.pullBack(): the view zooms in a few steps for a close moment, and back out after.
--   Moments.fade(inMs, holdMs, outMs, onBlack): the screen fades to black and back (a kiss, a cut in time); onBlack
--     runs while it is fully black.
--   Pack hook beforeSelfBandage(npc, player, action): he is about to bandage himself; returning true means the pack
--     takes the moment, and his own action does not start (Amy's level 9 event: she does it for him).

require "LLMNPC_Packs"

LLMNPC_Moments = LLMNPC_Moments or {}
local M = LLMNPC_Moments

local function log(text) print("[LLMNPC] moments: " .. text) end

-- The game's zoom steps (a mouse wheel notch each). Back out to exactly his own zoom after, a step at a time once
-- each has settled: already as close as it goes, a push does nothing and the pull must not zoom him out past it.
function M.pushIn(steps)
    if M.zoomWas then return end
    M.zoomWas = getCore():getZoom(0)
    for _ = 1, steps or 2 do pcall(function() getCore():doZoomScroll(0, -1) end) end
end

function M.pullBack()
    if not M.zoomWas then return end
    M.pulling = { target = M.zoomWas, last = -1, at = getTimestampMs(), started = getTimestampMs() }
    M.zoomWas = nil
end

function M.tick()
    if M.near then M.nearing() end
    if M.hugUntil and getTimestampMs() >= M.hugUntil then
        local after = M.hugAfter
        M.hugAfter, M.hugUntil = nil, nil
        for _, h in ipairs(M.hugHands or {}) do
            pcall(function()
                local c, first, second = h[1], h[2], h[3]
                if first and c:getInventory():contains(first) and not c:getPrimaryHandItem() then c:setPrimaryHandItem(first) end
                if second and c:getInventory():contains(second) and not c:getSecondaryHandItem() then c:setSecondaryHandItem(second) end
            end)
        end
        M.hugHands = nil
        if after then after() end
    end
    local pull = M.pulling
    if not pull then return end
    local now = getTimestampMs()
    if now - pull.at < 300 then return end
    pull.at = now
    local zoom = getCore():getZoom(0)
    if zoom >= pull.target - 0.01 or now - pull.started > 4000 then
        M.pulling = nil
    elseif math.abs(zoom - pull.last) < 0.001 then
        pcall(function() getCore():doZoomScroll(0, 1) end)
    end
    pull.last = zoom
end

M.Fade = M.Fade or ISUIElement:derive("LLMNPC_Fade")

function M.Fade:prerender()
    local t = getTimestampMs() - self.start
    local a
    if t < self.inMs then
        a = t / self.inMs
    elseif t < self.inMs + self.holdMs then
        a = 1
        if not self.blackDone then
            self.blackDone = true
            if self.onBlack then pcall(self.onBlack) end
        end
    elseif t < self.inMs + self.holdMs + self.outMs then
        a = 1 - (t - self.inMs - self.holdMs) / self.outMs
    else
        self:removeFromUIManager()
        M.fading = nil
        return
    end
    self:drawRect(0, 0, self.width, self.height, a, 0, 0, 0)
end

function M.fade(inMs, holdMs, outMs, onBlack)
    if M.fading then M.fading:removeFromUIManager() end
    local ui = M.Fade:new(0, 0, getCore():getScreenWidth(), getCore():getScreenHeight())
    ui:initialise()
    ui.start, ui.inMs, ui.holdMs, ui.outMs, ui.onBlack = getTimestampMs(), inMs, holdMs, outMs, onBlack
    ui:addToUIManager()
    ui:setAlwaysOnTop(true)
    M.fading = ui
end

-- A hug and a kiss. The game has neither; until 2026-12-24 the hug borrowed its box-packing clip and left a gap between
-- them. Now each has a clip of our own per side (scripts/anim/couple.py), made for two people standing HUG_GAP apart: the
-- step in and the lean are in the clip, since the game pushes two characters apart when they stand nearer than 0.48.
M.HUG_GAP = 0.6         -- tiles between them; the clips are made for exactly this
M.TOGETHER = {
    hug = { his = "LLMNPC_Hug", hers = "LLMNPC_HugBack", seconds = 5.0 },
    kiss = { his = "LLMNPC_KissHim", hers = "LLMNPC_KissHer", seconds = 6.0 },
}
LLMNPC_HugAction = ISBaseTimedAction:derive("LLMNPC_HugAction")
function LLMNPC_HugAction:isValid() return true end
function LLMNPC_HugAction:waitToStart() return false end
function LLMNPC_HugAction:update() end
function LLMNPC_HugAction:start()
    self:setActionAnim(self.anim)
    self:setOverrideHandModels(nil, nil)
end
function LLMNPC_HugAction:stop() ISBaseTimedAction.stop(self) end
function LLMNPC_HugAction:perform() ISBaseTimedAction.perform(self) end
function LLMNPC_HugAction:adjustMaxTime(maxTime) return maxTime end      -- as long as hers, whatever his hands or mood
function LLMNPC_HugAction:new(character, anim, ticks)
    local o = ISBaseTimedAction.new(self, character)
    o.anim, o.maxTime, o.stopOnWalk, o.stopOnRun, o.stopOnAim = anim, ticks, false, false, false
    o.useProgressBar = false
    return o
end

local function apart(npc, player)
    local dx, dy = player:getX() - npc:getX(), player:getY() - npc:getY()
    return math.sqrt(dx * dx + dy * dy), dx, dy
end

-- His spot in front of her: on the side he comes from, else the nearest side with room; nil when there is none.
local function spotBefore(npc, player)
    local d, dx, dy = apart(npc, player)
    if d < 0.01 then dx, dy, d = 1, 0, 1 end
    local from = npc:getSquare()
    for _, turn in ipairs({ 0, 45, -45, 90, -90, 135, -135, 180 }) do
        local c, s = math.cos(math.rad(turn)), math.sin(math.rad(turn))
        local x = npc:getX() + (dx * c - dy * s) / d * M.HUG_GAP
        local y = npc:getY() + (dx * s + dy * c) / d * M.HUG_GAP
        local to = getCell():getGridSquare(math.floor(x), math.floor(y), math.floor(npc:getZ()))
        if to and from and (to == from or (not from:isBlockedTo(to) and to:isFree(false))) then return x, y end
    end
    return nil
end

local function playTogether(t)
    local npc, player, how = t.npc, t.player, M.TOGETHER[t.kind]
    local ok = pcall(function()
        npc:holdStill(how.seconds + 1)
        -- Empty hands for it: a held weapon keeps his arm down. Back in hand after. (Her pose hides hers.)
        M.hugHands = { { player, player:getPrimaryHandItem(), player:getSecondaryHandItem() } }
        player:setPrimaryHandItem(nil) player:setSecondaryHandItem(nil)
        npc:faceThisObject(player) player:faceThisObject(npc)
        ISTimedActionQueue.clear(player)
        ISTimedActionQueue.add(LLMNPC_HugAction:new(player, how.his, how.seconds * 50))
        npc:pose(how.hers, how.seconds)
    end)
    if not ok then log(t.kind .. ": could not play") end
    M.hugAfter, M.hugUntil = t.after, getTimestampMs() + how.seconds * 1000 + 200
end

-- The last bit of the way, a few frames at a time: he walked here, but a walk ends only roughly on its spot.
local function nearing()
    local t = M.near
    if not t then return end
    local now = getTimestampMs()
    if t.npc:isDead() or t.player:isDead() then M.near = nil return end
    if t.walking then
        local moving = ISTimedActionQueue.isPlayerDoingAction(t.player)
        if moving and now - t.since < 4000 then return end
        ISTimedActionQueue.clear(t.player)
        t.walking, t.since = false, now
        t.fromX, t.fromY = t.player:getX(), t.player:getY()
        t.toX, t.toY = spotBefore(t.npc, t.player)
        local slide = t.toX and math.sqrt((t.toX - t.fromX) ^ 2 + (t.toY - t.fromY) ^ 2)
        M.lastSlide = slide
        local mine, his = t.player:getSquare(), slide and
            getCell():getGridSquare(math.floor(t.toX), math.floor(t.toY), math.floor(t.npc:getZ()))
        if not slide or slide > 0.3 or not mine or not his or (mine ~= his and mine:isBlockedTo(his)) then
            -- He could not get to her: the old way, a short fade, rather than the two of them holding the air.
            log(t.kind .. ": no way to stand together, a fade instead")
            M.near = nil
            M.fade(700, 1200, 900, t.after)
            return
        end
        t.slideMs = math.max(1, slide * 900)
        t.npc:faceThisObject(t.player) t.player:faceThisObject(t.npc)
    end
    local f = math.min(1, (now - t.since) / t.slideMs)
    if t.toX then
        local x, y = t.fromX + (t.toX - t.fromX) * f, t.fromY + (t.toY - t.fromY) * f
        t.player:setX(x) t.player:setY(y) t.player:setLastX(x) t.player:setLastY(y)
    end
    if f >= 1 then
        M.near = nil
        playTogether(t)
    end
end
M.nearing = nearing

-- kind: "hug" or "kiss". He walks up to her, they face each other and it plays; after() once it is over.
function M.together(kind, npc, player, after)
    if M.near or M.hugUntil then
        if after then after() end
        return
    end
    local t = { kind = kind, npc = npc, player = player, after = after, walking = false, since = getTimestampMs() }
    npc:holdStill(6)
    npc:faceThisObject(player)
    ISTimedActionQueue.clear(player)
    local x, y = spotBefore(npc, player)
    if x and math.sqrt((x - player:getX()) ^ 2 + (y - player:getY()) ^ 2) > 0.12 then
        pcall(function()
            local walk = ISWalkToTimedActionF:new(player, Vector3f.new(x, y, npc:getZ()))
            walk.useProgressBar = false
            ISTimedActionQueue.add(walk)
        end)
    end
    t.walking = true
    M.near = t
end

function M.embrace(npc, player, after) M.together("hug", npc, player, after) end
function M.kiss(npc, player, after) M.together("kiss", npc, player, after) end

-- His own bandage on himself (the health panel, the inventory menu: both queue ISApplyBandage).
local function hook()
    if M.hooked or not ISTimedActionQueue or not ISTimedActionQueue.add then return end
    M.hooked = true
    local add = ISTimedActionQueue.add
    ISTimedActionQueue.add = function(action, ...)
        if action and action.Type == "ISApplyBandage" and action.doIt and action.character == action.otherPlayer
            and action.character == LLMNPC_Base.player() then
            local npc = LLMNPC_Packs.her
            if npc and not npc:isDead() then
                local ok, taken = pcall(LLMNPC_Packs.call, "beforeSelfBandage", npc, action.character, action)
                if ok and taken == true then
                    log("his bandage is hers to do")
                    return ISTimedActionQueue.getTimedActionQueue(action.character)
                end
            end
        end
        return add(action, ...)
    end
end
hook()
Events.OnGameStart.Add(hook)
Events.OnTick.Add(function() pcall(M.tick) end)
