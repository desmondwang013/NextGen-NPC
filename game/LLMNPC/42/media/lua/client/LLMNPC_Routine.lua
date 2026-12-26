-- Her chores at home (2026-12-10). Only when he asks, and only at HOME (her brain's "chores" step checks that):
-- she stays at the spot where she was told, and every ROUND_MINUTES game minutes asks the job whether anything needs
-- doing (LLMNPC_Work.pending: the job's own way of picking its next target, so there is no list of conditions to
-- keep). If so she does it with the job's own actions, then walks back to her spot and waits for the next round.
-- Any other order (follow, wait somewhere, anything that moves her) ends the chores; told again later, a new cycle
-- starts. For now one job: animal care.
--
-- State for her brain: "chores=<hex of n|running|words>" or "n|failed|why" (NativeBody.updateChores).

LLMNPC_Routine = LLMNPC_Routine or {}
local R = LLMNPC_Routine

R.ROUND_MINUTES = 20     -- game minutes between looks
R.TILES = 20             -- how far round her spot she looks
R.DANGER_TILES = 15      -- a zombie this close: no chores this round
R.BACK_SECONDS = 60      -- walking back to her spot gives up after this
R.ROUND_SECONDS = 240    -- a round that runs longer (stuck on a path) is called off; the next one tries again
-- Commands that do not take her away from her chores (talk, looks, a bite or a drink of her own); any other ends
-- them. "bubble" (her line over her head, added 2026-12-14) was missing until 2026-12-24: the first thing she said
-- ended her chores, and her brain went on believing she was at them.
R.KEEP = { say = true, bubble = true, eat = true, drink = true, face = true, felt = true, emote = true, shout = true, mark = true, priority = true,
    rules = true, wake = true, spawn = true, gesture = true, chores = true, routine = true }

local active = nil
local n = 0
R.report = R.report or ""

local function report(kind, words)
    n = n + 1
    R.report = n .. "|" .. kind .. "|" .. (words or "")
end

local function log(text) print("[LLMNPC] chores: " .. text) end

local function minutes() return getGameTime():getWorldAgeHours() * 60 end

local function zombieNear(npc)
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do
        local z = list:get(i)
        if not z:isDead() and math.abs(z:getX() - npc:getX()) < R.DANGER_TILES and math.abs(z:getY() - npc:getY()) < R.DANGER_TILES then
            return true
        end
    end
    return false
end

local WORDS = { animals = "look after the animals" }

-- "<job>|<arg>" from her brain, e.g. "animals|all:" or "animals|feed:chicken".
function R.start(npc, text)
    local job, arg = tostring(text or ""):match("^([^|]*)|(.*)$")
    job = (job and job ~= "") and job or "animals"
    arg = arg or "all:"
    if not LLMNPC_Work or not LLMNPC_Work.pending then
        report("failed", "you cannot do chores right now")
        return
    end
    local _, why, cannot = LLMNPC_Work.pending(job, arg, R.TILES)
    -- Nothing of that kind here (a home with no animals), but set times on her timetable (the garden at nine):
    -- her chores are those times (2026-12-24: "stay home and do your chores" failed for want of animals, with a
    -- garden to water at nine).
    local timed = LLMNPC_Schedule and #LLMNPC_Schedule.entries() > 0
    if cannot and not timed then
        report("failed", why)
        log("cannot start: " .. tostring(why))
        return
    end
    active = { npc = npc, job = job, arg = arg, x = npc:getX(), y = npc:getY(), z = npc:getZ(), phase = "waiting",
        nextLook = 0, lacks = "", last = "" }
    -- Kept with the world: after a save and reload she is still at her chores (LLMNPC_Bridge: chores_saved).
    ModData.getOrCreate("LLMNPC").chores = job .. "|" .. arg
    if cannot then
        report("running", "at home with your chores: at the set times on your timetable you do what it says here, then come back to this spot")
    elseif LLMNPC_Schedule and not LLMNPC_Schedule.rounds() then
        report("running", "at home with your chores: at the set times on your timetable you " .. (WORDS[job] or job) .. " here, then come back to this spot")
    else
        report("running", "at home with your chores: every little while you " .. (WORDS[job] or job) .. " here, then come back to this spot")
    end
    log("started " .. job .. " " .. arg)
end

function R.stop()
    ModData.getOrCreate("LLMNPC").chores = nil
    if not active then return end
    log("stopped")
    active = nil
end

-- "<job>|<arg>" when she was at her chores at the last save, else "".
function R.saved()
    return ModData.getOrCreate("LLMNPC").chores or ""
end

function R.isActive() return active ~= nil end

function R.state() return R.report end

-- For his view of her schedule (LLMNPC_ScheduleUI): nil when she is not at her chores, else
-- { phase = "waiting"|"working"|"returning", what = <the round she is on, words>, last = <what the last round did>,
--   nextRound = <game minutes to her next look, or nil when rounds are off> }.
function R.view()
    local a = active
    if not a then return nil end
    local nextRound = nil
    if not LLMNPC_Schedule or LLMNPC_Schedule.rounds() then nextRound = math.max(0, math.ceil(a.nextLook - minutes())) end
    return { phase = a.phase, what = a.label or "", last = a.last or "", nextRound = nextRound }
end

-- Her job's words about her ("you carry no water") as his window says them ("she carries no water"), roughly.
local function aboutHer(text)
    text = " " .. tostring(text or "") .. " "
    text = text:gsub(" you carry ", " she carries "):gsub(" you have ", " she has "):gsub(" you are ", " she is ")
        :gsub(" you ", " she "):gsub(" your ", " her ")
    return text:match("^%s*(.-)%s*$")
end

-- One chore: starts it if there is anything to do; false and why if not. label: his words ("09:00 Collect the
-- eggs"); words: hers ("collect the eggs, at 09:00 on your timetable").
local function startRound(a, kind, arg, count, label, words)
    local has, why = LLMNPC_Work.pending(kind, arg, R.TILES)
    if not has then return false, why end
    a.phase = "working"
    a.since = getTimestampMs()
    a.label = label
    log("a round: " .. kind .. " " .. arg)
    report("running", "doing your chores: you " .. words)
    LLMNPC_Work.start(kind, arg, count, R.TILES)
    return true
end

function R.tick()
    local a = active
    if not a then return end
    local npc = a.npc
    if not npc or npc:isDead() then
        active = nil
        return
    end
    if a.phase == "working" then
        if LLMNPC_Work.busy() and getTimestampMs() - a.since < R.ROUND_SECONDS * 1000 then return end
        if LLMNPC_Work.busy() then
            log("round took too long: called off")
            LLMNPC_Work.stop()
        end
        -- The job is over: back to her spot.
        a.phase = "returning"
        a.since = getTimestampMs()
        npc:walkTo(a.x, a.y, a.z)
        -- What the round came to, from the job's own report ("<n>|done|animals|..|..|watered 2 animals").
        local _, ev, _, _, _, detail = tostring(LLMNPC_Work.state() or ""):match("^([^|]*)|([^|]*)|([^|]*)|([^|]*)|([^|]*)|(.*)$")
        local did = (ev == "done" or ev == "failed") and detail and detail ~= "" and (": " .. detail) or ""
        a.last = (a.label or LLMNPC_T("A chore")) .. ((not LLMNPC_Text.translated() and (ev == "done" or ev == "failed") and detail and detail ~= "")
            and (": " .. aboutHer(detail)) or "")
        a.label = nil
        report("running", "you did a round of chores" .. did .. "; going back to your spot")
        return
    end
    if a.phase == "returning" then
        local gap = math.sqrt((npc:getX() - a.x) ^ 2 + (npc:getY() - a.y) ^ 2)
        if gap < 1.5 or getTimestampMs() - a.since > R.BACK_SECONDS * 1000 then
            a.phase = "waiting"
            report("running", "at home with your chores, waiting for the next round")
        end
        return
    end
    -- Waiting at her spot. A set time on her timetable comes first (LLMNPC_Schedule, 2026-12-12).
    local S = LLMNPC_Schedule
    local entry, key, day = nil, nil, nil
    if S then entry, key, day = S.due() end
    if entry then
        if zombieNear(npc) then return end
        S.markDone(key, day)
        local kind, arg, count = S.run(entry)
        if not kind then return end
        local label = S.clock(entry.at) .. " " .. S.words(entry)
        local words = S.words(entry, true):lower() .. ", at " .. S.clock(entry.at) .. " on your timetable"
        local started, why = startRound(a, kind, arg, count, label, words)
        if not started then
            if LLMNPC_Text.translated() then   -- the reason is her job's own English words: left out
                a.last = LLMNPC_T(why ~= "" and "%1: couldn't" or "%1: nothing to do", label)
            else
                a.last = label .. (why ~= "" and (": couldn't, " .. aboutHer(why)) or ": nothing to do")
            end
            if why ~= "" and LLMNPC_Packs then
                LLMNPC_Packs.tell("At home with your chores, it is time to " .. words .. ", but you can't: " .. why .. ". Tell him when it fits.", false)
            end
        end
        return
    end
    -- Her looks in between, unless he turned them off.
    if S and not S.rounds() then return end
    if minutes() < a.nextLook then return end
    if zombieNear(npc) then
        a.nextLook = minutes() + 2
        return
    end
    a.nextLook = minutes() + R.ROUND_MINUTES
    -- Nothing of that kind at this home (no animals): only her set times, and no word about it each round.
    local _, _, cannot = LLMNPC_Work.pending(a.job, a.arg, R.TILES)
    if cannot then return end
    local has, why = startRound(a, a.job, a.arg, 1, LLMNPC_T("Check on the animals"), WORDS[a.job] or a.job)
    if has then
        return
    elseif why ~= "" and why ~= a.lacks then
        -- Something needs doing but she lacks what it takes: told once, until it changes.
        a.lacks = why
        if LLMNPC_Packs then
            LLMNPC_Packs.tell("At home with your chores, you can't do all of them: " .. why .. ". Tell him when it fits.", false)
        end
    end
end

if not R.ticking then
    R.ticking = true
    local ticks = 0
    Events.OnTick.Add(function()
        ticks = ticks + 1
        if ticks % 60 ~= 0 then return end
        local ok, err = pcall(LLMNPC_Routine.tick)   -- looked up each time: a reloaded file takes over
        if not ok then log("tick failed: " .. tostring(err)) end
    end)
end
