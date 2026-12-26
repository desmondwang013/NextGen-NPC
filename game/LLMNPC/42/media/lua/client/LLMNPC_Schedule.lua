-- Her timetable at home (2026-12-12). Times of day when she sees to the animals while at her chores at home
-- (LLMNPC_Routine), and whether she also looks in on them in between ("rounds", the every-little-while looks that
-- were all her chores had before). Set two ways: he edits it in her schedule window (LLMNPC_ScheduleUI), or he asks
-- her in chat and her brain's reply carries a "routine" change (Contract.checkRoutine -> commands.routine -> apply).
-- Kept with the world. Her brain sees it every turn (state "routine", Narrator.routineLine).
--
-- An entry: { at = <minute of the day, 0..1439>, job = "animals", task = "feed", which = "chicken" or "" }.
-- Each job in S.JOBS says which of her jobs (LLMNPC_Work's kinds) a task runs, with what, and how much; another
-- joins by adding itself there (and to Contract.ROUTINE_TASKS and Narrator.ROUTINE_WORDS for her brain).

LLMNPC_Schedule = LLMNPC_Schedule or {}
local S = LLMNPC_Schedule

local function log(text) print("[LLMNPC] schedule: " .. text) end

-- Minutes into the day, 0..1439. Not "% 1440": the game's Lua keeps the sign (-200 % 1440 is -200), and an 18:00
-- time looked at 08:58 came out "late" and due (2026-12-12).
local function wrap(minutes) return minutes - math.floor(minutes / 1440) * 1440 end
S.wrap = wrap

-- Each job: its name in his drop-down, its tasks in the order a player picks from, words for each (his view and hers), and how a task runs:
-- run(task, which) -> the Work kind, its arg, how many (2026-12-13: the garden, water, generator, lights, traps).
S.JOBS = {
    animals = {
        label = "Animals",
        tasks = { "all", "feed", "water", "eggs", "milk", "shear", "clean", "treat" },
        words = { all = "See to all the animals", feed = "Feed the animals", water = "Water the animals",
            eggs = "Collect the eggs", milk = "Milk the animals", shear = "Shear the sheep", clean = "Clean the coop",
            treat = "See to the dog's hurts" },
        run = function(task, which) return "animals", task .. ":" .. (which or ""), 1 end,
    },
    garden = {
        label = "Garden",
        tasks = { "all", "water", "harvest", "grass" },
        words = { all = "Tend the garden", water = "Water the garden", harvest = "Harvest the garden",
            grass = "Pull up the weeds" },
        -- 99: no number, so every plot that needs it (a number under 50 is "that many plots at most" since
        -- 2026-12-17, and the 1 passed here watered one plot of six, 2026-12-24).
        run = function(task) return "garden", task .. ":", task == "grass" and 10 or 99 end,
    },
    water = {
        label = "Water",
        tasks = { "fill" },
        words = { fill = "Fill the water bottles" },
        run = function() return "fill", "", 1 end,
    },
    generator = {
        label = "Generator",
        tasks = { "refuel", "on", "off" },
        words = { refuel = "Refuel the generator", on = "Turn the generator on", off = "Turn the generator off" },
        run = function(task)
            if task == "refuel" then return "fuel", "refuel|", 20 end
            return "generator", task .. "||", 1
        end,
    },
    lights = {
        label = "Lights",
        tasks = { "off", "on" },
        words = { off = "Turn the lights off", on = "Turn the lights on" },
        run = function(task) return "lights", task .. "|building|", 1 end,
    },
    traps = {
        label = "Traps",
        tasks = { "check" },
        words = { check = "Check the traps" },
        run = function() return "trap", "check", 1 end,
    },
    -- TV and radio (2026-12-14): the Life and Living show teaches her; the radio, for what is going on.
    media = {
        label = "TV and radio",
        tasks = { "tv", "radio" },
        words = { tv = "Watch Life and Living on TV", radio = "Listen to the radio" },
        run = function(task) return "media", (task == "radio" and "radio||30" or "tv||60"), 1 end,
    },
}
S.ORDER = { "animals", "garden", "water", "generator", "lights", "traps", "media" }

-- Every job and task, in order: the choices in his window.
function S.choices()
    local out = {}
    for _, job in ipairs(S.ORDER) do
        for _, task in ipairs(S.JOBS[job].tasks) do out[#out + 1] = { job = job, task = task } end
    end
    return out
end

-- How an entry runs: Work kind, arg, count; nil for one that is not known (an old save, a removed job).
function S.run(e)
    local job = S.JOBS[e.job or "animals"]
    if not job or not job.words[e.task] then return nil end
    return job.run(e.task, e.which)
end

-- Set times need a watch (2026-12-12): a wristwatch (the game's AlarmClockClothing) or a pocket watch, worn or
-- anywhere in her bags. Without one her set times wait (kept, not run) and he can't add any; the checks on the
-- animals in between go on. Looked up at most once a second (his window asks every frame).
local watchSeen = { at = -1, has = false }
function S.hasWatch()
    local now = getTimestampMs()
    if now - watchSeen.at < 1000 then return watchSeen.has end
    local npc = LLMNPC_Link and LLMNPC_Link.npc and LLMNPC_Link.npc()
    local has = false
    if npc and npc:getInventory() then
        has = npc:getInventory():getFirstEvalRecurse(function(item)
            return instanceof(item, "AlarmClockClothing") or item:getFullType() == "Base.Pocketwatch"
        end) ~= nil
    end
    watchSeen.at, watchSeen.has = now, has
    return has
end

S.MOST = 24             -- entries at most
S.LATE_MINUTES = 90     -- a time missed by less than this (she was busy, zombies about) is still done when she can

local function store()
    local md = ModData.getOrCreate("LLMNPC")
    md.routine = md.routine or { rounds = true, entries = {} }
    md.routine.entries = md.routine.entries or {}
    return md.routine
end

function S.entries() return store().entries end
function S.rounds() return store().rounds ~= false end
function S.setRounds(on) store().rounds = on and true or false end

-- plain: in English, for her brain; without it, as the player reads it.
function S.words(e, plain)
    local job = S.JOBS[e.job or "animals"]
    local text = job and job.words[e.task] or e.task
    if not plain then text = LLMNPC_T(text) end
    if e.which and e.which ~= "" then text = text .. " (" .. e.which .. ")" end
    -- A time he put in his own words (2026-12-14): his words first, the job she took them for after.
    if e.said and e.said ~= "" then text = "\"" .. e.said .. "\": " .. text end
    return text
end

-- His own words for a time (2026-12-14): her brain reads them once, when he writes them, and puts the job it
-- takes them for in her timetable; the next add for that time, within a minute, keeps his words with it.
local pendingWords = nil
function S.expectWords(minute, words)
    pendingWords = { at = wrap(math.floor(minute)), words = words, untilMs = getTimestampMs() + 60000 }
end

function S.clock(minute)
    minute = wrap(minute)
    return string.format("%02d:%02d", math.floor(minute / 60), minute % 60)
end

local function sortEntries(list)
    table.sort(list, function(a, b) return a.at < b.at end)
end

-- One entry per time and task: the same again replaces it.
function S.add(minute, task, which, job)
    local list = store().entries
    minute = wrap(math.floor(minute))
    job = job or "animals"
    which = which or ""
    for i = #list, 1, -1 do
        local e = list[i]
        if e.at == minute and e.task == task and e.job == job then table.remove(list, i) end
    end
    if #list >= S.MOST then return false end
    list[#list + 1] = { at = minute, job = job, task = task, which = which }
    sortEntries(list)
    return true
end

function S.removeAt(index)
    table.remove(store().entries, index)
end

-- Everything at that time, or only that job's task there.
function S.remove(minute, task, job)
    local list = store().entries
    for i = #list, 1, -1 do
        local e = list[i]
        if e.at == minute and (not task or e.task == task) and (not job or (e.job or "animals") == job) then
            table.remove(list, i)
        end
    end
end

function S.clear() store().entries = {} end

local function minuteOf(hhmm)
    local h, m = tostring(hhmm):match("^(%d+):(%d+)$")
    if not h then return nil end
    return tonumber(h) * 60 + tonumber(m)
end

-- Her brain's change: "clear;rounds=on;add=07:00/feed/chicken;remove=18:00/".
function S.apply(line)
    local changed = {}
    for part in tostring(line or ""):gmatch("[^;]+") do
        if part == "clear" then
            S.clear()
            changed[#changed + 1] = "cleared"
        elseif part:match("^rounds=") then
            S.setRounds(part == "rounds=on")
            changed[#changed + 1] = part
        else
            -- add=07:00/garden.water/ (a task without its job is animal care's, as before)
            local key, at, task, which = part:match("^(%a+)=([^/]*)/([^/]*)/?(.*)$")
            local minute = at and minuteOf(at)
            local job, t = (task or ""):match("^(%a+)%.(%a+)$")
            if not job then job, t = "animals", task end
            if key == "add" and minute and S.JOBS[job] and not S.hasWatch() then
                changed[#changed + 1] = "not added " .. at .. " (no watch)"
            elseif key == "add" and minute and S.JOBS[job] then
                local task = t ~= "" and t or S.JOBS[job].tasks[1]
                S.add(minute, task, which or "", job)
                if pendingWords and getTimestampMs() < pendingWords.untilMs and pendingWords.at == wrap(minute) then
                    for _, e in ipairs(store().entries) do
                        if e.at == wrap(minute) and e.job == job and e.task == task then e.said = pendingWords.words end
                    end
                    pendingWords = nil
                end
                changed[#changed + 1] = "add " .. at .. " " .. job .. "." .. t
            elseif key == "remove" and minute then
                S.remove(minute, t ~= "" and t or nil, task ~= "" and job or nil)
                changed[#changed + 1] = "remove " .. at .. " " .. (task or "")
            end
        end
    end
    log("from her brain: " .. table.concat(changed, ", "))
end

-- For her brain: "rounds=on;07:00 animals.feed;09:00 animals.eggs:chicken;21:00 lights.off" ("" when she has no
-- timetable, keeps the default and has a watch); "watch=no" first when she has none.
function S.state()
    local r = store()
    local parts = { "rounds=" .. (r.rounds ~= false and "on" or "off") }
    for _, e in ipairs(r.entries) do
        parts[#parts + 1] = S.clock(e.at) .. " " .. (e.job or "animals") .. "." .. e.task .. ((e.which and e.which ~= "") and (":" .. e.which) or "")
    end
    local watch = S.hasWatch()
    if #parts == 1 and r.rounds ~= false and watch then return "" end
    if not watch then table.insert(parts, 1, "watch=no") end
    return table.concat(parts, ";")
end

local function dayMinute()
    local t = getGameTime()
    return t:getHour() * 60 + t:getMinutes()
end
S.now = dayMinute

-- The entry whose time has come and that she has not done today, or nil (LLMNPC_Routine asks while she waits).
-- done: entry key -> the world day it was last done.
function S.due(done)
    if not S.hasWatch() then return nil end
    done = done or S.doneDays()
    local nowMin, worldMin = dayMinute(), getGameTime():getWorldAgeHours() * 60
    for _, e in ipairs(store().entries) do
        local key = e.at .. "|" .. e.job .. "|" .. e.task .. "|" .. (e.which or "")
        local late = wrap(nowMin - e.at)        -- 23:30 looked at 00:10 is 40 minutes late
        local day = math.floor((worldMin - late) / 1440)   -- the day this time came round on
        if late < S.LATE_MINUTES and done[key] ~= day then
            return e, key, day
        end
    end
    return nil
end

-- Which set times she has done, by the world day (kept with the world: a reload does not repeat one).
function S.doneDays()
    local r = store()
    r.done = r.done or {}
    return r.done
end

function S.markDone(key, day) S.doneDays()[key] = day end

-- The next set time from now: entry, minutes until it.
function S.nextEntry()
    local nowMin, best, wait = dayMinute(), nil, nil
    for _, e in ipairs(store().entries) do
        local d = wrap(e.at - nowMin)
        if d == 0 then d = 1440 end   -- the one on now is under way: the next is another
        if not wait or d < wait then best, wait = e, d end
    end
    return best, wait
end

