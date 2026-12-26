-- How Amy feels about the player (2026-11-12): levels 0-10, 100 points a level, kept with the save.
-- Points come from simple events only: time spent together, zombies killed while together, and how the
-- player's lines land (her brain judges each one: warm, neutral, hurtful). They fade a little each day,
-- and fall when she is kept waiting too long or not spoken to for too long. At the top of levels 4, 6
-- and 9 the normal ways stop: going on needs one of her events or quests (LLMNPC_Affinity.unlockGate).
-- Pace: the top in about 6-8 hours of normal play, gates aside. Love mode only from level 7, and only once he has
-- shown he wants it more than once (2026-12-11: an accumulating slot, not one line): each line her brain judges
-- "romantic" fills it by one, "platonic" empties it by one, at most one of either an in-game hour. Full
-- (ROMANCE_NEEDED): love mode; empty again: friends. Any level from 7 up, level 10 included.
-- Shown to her brain as a level and a bond, never to the player as a number.

LLMNPC_Affinity = LLMNPC_Affinity or {}
local A = LLMNPC_Affinity

A.PER_LEVEL = 100
A.START = 200                 -- level 2: she chose to come along, nothing more yet
A.TOGETHER_PER_HOUR = 3       -- each in-game hour both alive and within 20 tiles
A.KILL_TOGETHER = 2           -- a zombie killed by either of them with the other within 15 tiles
A.KILL_DAILY_CAP = 40
A.FELT = { warm = 3, neutral = 0, hurtful = -12, romantic = 3, platonic = 0 }
A.TALK_DAILY_CAP = 30         -- for the gains; hurtful lines always count
A.GIFT = 3                    -- the player's explicit gift ("Give to Amy as a gift"); the first one a day counts
A.DECAY_PER_DAY = 15
A.RESCUED = 100               -- carried to a bed when she was down; the first rescue of a save only (2026-11-14)
A.ABANDONED = 80              -- left lying until she gave up waiting (every time)
A.WAIT_HOURS = 4              -- kept waiting longer than this: -3 an hour after
A.WAIT_LOSS_PER_HOUR = 3
A.SILENCE_HOURS = 12          -- near her and not a word for this long: -2 an hour after
A.SILENCE_LOSS_PER_HOUR = 2
A.LOSS_DAILY_CAP = 25         -- waiting and silence together, a day
A.GATES = { 4, 6, 9 }         -- normal gains stop at the top of these levels until unlocked
A.LOVE_FROM = 7
A.ROMANCE_NEEDED = 3          -- romantic lines (one an in-game hour at most) before love mode
A.ROMANCE_EVERY_HOURS = 1
-- What she does because he asks, by level (2026-11-14): hand him things she carries from 3, put on
-- clothes, shoes or bags because he asks from 4. Below that she says no, and her brain knows it first.
A.GIVE_FROM = 3
A.WEAR_FROM = 4
A.JOURNAL_FROM = 7             -- her journal is private: she hands it over only this close (2026-11-26)

local function store()
    local record = ModData.getOrCreate("LLMNPC")
    local a = record.affinity
    if not a then
        a = { points = A.START, gates = {}, bond = "friend", day = -1, gained = {}, lastTalk = nil, hour = nil }
        record.affinity = a
    end
    a.gates = a.gates or {}
    a.gained = a.gained or {}
    return a
end

local function hoursNow()
    return getGameTime():getWorldAgeHours()
end

local function dayNow()
    return math.floor(hoursNow() / 24)
end

local function log(text)
    print("[LLMNPC] affinity: " .. text)
end

-- The highest point total the normal ways can reach now (the top of the next locked gate).
local function ceiling(a)
    for _, gate in ipairs(A.GATES) do
        if not a.gates[tostring(gate)] then return (gate + 1) * A.PER_LEVEL - 1 end
    end
    return 10 * A.PER_LEVEL
end

-- "give" or "wear": whether she does it at his asking now.
function A.allows(what)
    local from = what == "give" and A.GIVE_FROM or what == "wear" and A.WEAR_FROM or what == "journal" and A.JOURNAL_FROM or nil
    return from ~= nil and A.level() >= from
end

-- What she does at his asking now, for her brain's state: "give/wear", "give" or "".
function A.trust()
    local out = {}
    if A.allows("give") then out[#out + 1] = "give" end
    if A.allows("wear") then out[#out + 1] = "wear" end
    if A.allows("journal") then out[#out + 1] = "journal" end
    return table.concat(out, "/")
end

function A.level()
    local a = store()
    return math.max(0, math.min(10, math.floor(a.points / A.PER_LEVEL)))
end

function A.bond()
    local a = store()
    return (a.bond == "love" and A.level() >= A.LOVE_FROM) and "love" or "friend"
end

function A.points()
    return store().points
end

-- A change from the normal ways. kind names the daily cap it counts against (kill, talk, loss) or nil.
function A.add(points, reason, kind)
    if points == 0 then return end
    local a = store()
    local today = dayNow()
    if a.day ~= today then a.day = today; a.gained = {} end
    if kind and points > 0 then
        local cap = kind == "kill" and A.KILL_DAILY_CAP or (kind == "talk" and A.TALK_DAILY_CAP or nil)
        local so = a.gained[kind] or 0
        if cap then
            points = math.min(points, cap - so)
            if points <= 0 then return end
        end
        a.gained[kind] = so + points
    elseif kind == "loss" and points < 0 then
        local so = a.gained.loss or 0
        points = math.max(points, -(A.LOSS_DAILY_CAP - so))
        if points >= 0 then return end
        a.gained.loss = so - points
    end
    local before = A.level()
    local target = a.points + points
    if points > 0 then target = math.min(target, math.max(a.points, ceiling(a))) end
    a.points = math.max(0, math.min(10 * A.PER_LEVEL, target))
    local after = A.level()
    if after ~= before then log(string.format("level %d -> %d (%s)", before, after, reason)) end
end

-- One of her events or quests opened the gate at the top of this level (4, 6 or 9).
function A.unlockGate(level, reason)
    store().gates[tostring(level)] = true
    log("gate " .. level .. " opened (" .. tostring(reason) .. ")")
end

function A.gateOpen(level)
    return store().gates[tostring(level)] == true
end

-- At the top of this level with its gate still shut: her event for it is due (the bed at 4, 2026-12-10).
-- Near the top counts: at the cap the points wobble a little (a sharp word, a bad day).
A.GATE_NEAR = 25
function A.atGate(level)
    return not A.gateOpen(level) and A.points() >= (level + 1) * A.PER_LEVEL - A.GATE_NEAR
end

-- Her brain's judgement of the player's last line.
function A.felt(kind)
    local a = store()
    a.lastTalk = hoursNow()
    if a.romance == nil then a.romance = (a.bond == "love") and A.ROMANCE_NEEDED or 0 end
    local now = hoursNow()
    local spaced = not a.romanceAt or now - a.romanceAt >= A.ROMANCE_EVERY_HOURS
    if kind == "romantic" and A.level() >= A.LOVE_FROM and spaced and a.romance < A.ROMANCE_NEEDED then
        a.romance, a.romanceAt = a.romance + 1, now
        log("romance " .. a.romance .. "/" .. A.ROMANCE_NEEDED)
        if a.romance >= A.ROMANCE_NEEDED and a.bond ~= "love" then
            a.bond = "love"
            log("love mode")
        end
    elseif kind == "platonic" and spaced and a.romance > 0 then
        a.romance, a.romanceAt = a.romance - 1, now
        log("romance " .. a.romance .. "/" .. A.ROMANCE_NEEDED)
        if a.romance == 0 and a.bond == "love" then
            a.bond = "friend"
            log("back to friendship")
        end
    end
    local points = A.FELT[kind]
    if points then A.add(points, "felt " .. kind, points > 0 and "talk" or nil) end
end

-- True when this gift counted (the first of the in-game day).
-- A gift (2026-12-20): the first of a day counts. A lasting thing (not food, drink or a dressing, which are used
-- up) counts only the first time she is given one of its kind: a lighter handed over, taken back and given again earns
-- nothing more, and does not spend the day's gift. Kept by kind, in her record, not on the thing.
-- True: points; false: the day's gift is spent; "again": she has had one of these from him.
function A.gift(item)
    local a = store()
    a.giftKinds = a.giftKinds or {}
    local kind = item and item:getFullType() or nil
    local usedUp = item == nil or instanceof(item, "Food") or item:isCanBandage()
        or (item:getFluidContainer() ~= nil and not item:getFluidContainer():isEmpty())
    if kind and not usedUp and a.giftKinds[kind] then return "again" end
    local today = dayNow()
    if a.giftDay == today then return false end
    a.giftDay = today
    if kind and not usedUp then a.giftKinds[kind] = true end
    A.add(A.GIFT, "a gift", nil)
    return true
end

function A.heard()
    store().lastTalk = hoursNow()
end

-- A zombie died; who killed it ("her", "player"), and how far apart they were.
function A.killed(who, apart)
    if (who == "her" or who == "player") and apart and apart <= 15 then A.add(A.KILL_TOGETHER, "killed together", "kill") end
end

-- Called about once a game minute by the bridge: time together, the daily fade, waiting and silence.
-- apart: tiles between them (nil when she is not there); waiting: she has been told to stay.
function A.tick(apart, waiting)
    local a = store()
    local now = hoursNow()
    if not a.hour then a.hour = now end
    local hours = now - a.hour
    if hours < 1 then return end
    a.hour = now
    hours = math.min(hours, 24)   -- a long sleep or a skipped day counts once
    local today = dayNow()
    if a.decayDay ~= today then
        if a.decayDay then A.add(-A.DECAY_PER_DAY, "a day passed", nil) end
        a.decayDay = today
    end
    if apart and apart <= 20 then A.add(math.floor(A.TOGETHER_PER_HOUR * hours), "time together", nil) end
    if waiting then
        a.waitSince = a.waitSince or now - hours
        if now - a.waitSince > A.WAIT_HOURS then
            A.add(-math.floor(A.WAIT_LOSS_PER_HOUR * hours), "kept waiting", "loss")
        end
    else
        a.waitSince = nil
    end
    a.lastTalk = a.lastTalk or now
    if apart and apart <= 20 and now - a.lastTalk > A.SILENCE_HOURS then
        A.add(-math.floor(A.SILENCE_LOSS_PER_HOUR * hours), "not spoken to", "loss")
    end
end
