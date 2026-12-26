-- Her schedule window (2026-12-12): two tracks. "Now": what she is doing and what comes next (her brain's
-- current order and steps, BrainLink.doingNow; her chores round, LLMNPC_Routine.view). "Timetable": her day at home
-- on a 24-hour strip, the set times listed below it, and a row to add one (LLMNPC_Schedule). He edits it here or
-- asks her in chat. Opened from her menu (right-click Amy > Amy's schedule, or the button in her bar). Drawn like her
-- status panel. Set times need a watch on her (LLMNPC_Schedule.hasWatch): without one, the add row says so.

require "ISUI/ISPanel"

LLMNPC_ScheduleUI = ISPanel:derive("LLMNPC_ScheduleUI")
local UI = LLMNPC_ScheduleUI

local TM = getTextManager()
local FS = TM:getFontHeight(UIFont.Small)
local FM = TM:getFontHeight(UIFont.Medium)
local LINE = FS + 8
local PAD = 18
local FOOT = "She keeps to this while she's at her chores at home. You can also ask her in chat."
local CHECKS = "Also check on the animals every 20 minutes"
local NO_WATCH = "Give her a wristwatch or a pocket watch to keep set times."
local W = math.max(600, TM:MeasureStringX(UIFont.Small, CHECKS) + 220,
    math.ceil(TM:MeasureStringX(UIFont.Small, FOOT) * 0.85) + 18 * 2 + 36 + 18)
local BUTTON = 36
local TOP = 18 + FM + 8 + FS + 18     -- under the title and its line, as in her equipment window
local C = LLMNPC_Chat
local STRIP_H = 34
local ROW = math.max(32, FS + 14)
local STEP_MINUTES = 30
local SNAP_MINUTES = 15       -- a time clicked or dragged on the strip, to the quarter hour
local WORDS_HINT = "Or in your own words, at that time:"

-- Her steps, in his words (her brain's module names).
local STEP_WORDS = {
    follow = "Following you", wait = "Waiting", rest = "Resting", move_to = "Walking somewhere", move_dir = "Moving",
    loot_container = "Searching", pick_up = "Picking things up", fight = "Fighting", heal = "Treating wounds",
    flee = "Getting away", eat = "Eating", drink = "Drinking", sleep = "Sleeping", give = "Handing something over",
    take = "Taking something", wash = "Washing", force_open = "Forcing a way in", get_in = "Getting in the car",
    craft = "Making something", cook = "Cooking", forage = "Foraging", build = "Building", barricade = "Boarding up",
    chop_trees = "Chopping trees", scrap_furniture = "Taking furniture apart", fill_water = "Fetching water",
    read = "Reading", fish = "Fishing", garden = "Gardening", trap = "Seeing to traps",
    tend_animals = "Looking after the animals", chores = "Chores at home", herd_animals = "Herding animals",
    haul = "Hauling things", unbarricade = "Taking boards down", clean = "Cleaning", repair = "Repairing",
    journal = "Writing her journal", lights = "Seeing to the lights", generator = "Working the generator",
    drop = "Putting things down", fuel = "Refuelling", slaughter_animals = "Butchering", get_out = "Getting out",
    equip = "Changing what she holds",
}

local function stepWords(module) return LLMNPC_T(STEP_WORDS[module] or module) end

local function duration(minutes)
    minutes = math.floor(minutes + 0.5)
    if minutes < 1 then return LLMNPC_T("now") end
    if minutes < 60 then return LLMNPC_T("in %1 min", minutes) end
    local h, m = math.floor(minutes / 60), minutes % 60
    return m > 0 and LLMNPC_T("in %1 h %2 min", h, m) or LLMNPC_T("in %1 h", h)
end

-- Shortened with "..." to fit a width.
local function fit(text, width)
    if TM:MeasureStringX(UIFont.Small, text) <= width then return text end
    while #text > 1 and TM:MeasureStringX(UIFont.Small, text .. "...") > width do text = text:sub(1, -2) end
    return text .. "..."
end

-- Her brain's view of what she is doing: { intent, step, of, now = {module, state}, next = {modules}, standing }.
local function brainNow()
    local out = { next = {} }
    local ok, text = pcall(function() return BrainLink.doingNow() end)
    if not ok or not text then return out end
    for line in tostring(text):gmatch("[^\n]+") do
        local key, value = line:match("^(%a+)=(.*)$")
        if key == "intent" then out.intent = value
        elseif key == "step" then out.step, out.of = value:match("^(%d+)/(%d+)$")
        elseif key == "now" then
            local module, _, state = value:match("^([^|]*)|([^|]*)|([^|]*)")
            out.now = { module = module, state = state }
        elseif key == "next" then out.next[#out.next + 1] = value:match("^([^|]*)")
        elseif key == "standing" then out.standing = value:match("^([^|]*)")
        end
    end
    return out
end

function UI:new(x, y)
    local o = ISPanel.new(self, x, y, W, 600)
    o.background = false
    o.hits = {}
    o.addAt = 7 * 60
    o.addTask = 2       -- animals, "feed"
    o.moveWithMouse = false
    o.changes = {}      -- what he changed here, said to her when he closes the window
    return o
end

-- Her own-words box (2026-12-14): he writes a chore his way; she reads it once and says back what she'll do.
function UI:createChildren()
    ISPanel.createChildren(self)
    local e = ISTextEntryBox:new("", PAD, 0, 200, ROW)
    e:initialise()
    e:instantiate()
    e.font = UIFont.Small
    e.onCommandEntered = function() self:askWords() end
    e.onOtherKey = function(_, key) if key == Keyboard.KEY_ESCAPE then e:unfocus() end end
    self:addChild(e)
    e:setVisible(false)
    self.wordsBox = e
end

-- What he changed, in his words to her, one line (one answer from her) when the window closes.
function UI:noteChange(text)
    self.changes[#self.changes + 1] = text
end

local function lowerFirst(text) return text:sub(1, 1):lower() .. text:sub(2) end

function UI:sayChanges()
    if #self.changes == 0 then return end
    local parts = self.changes
    local list = #parts == 1 and parts[1] or (table.concat(parts, LLMNPC_T(", "), 1, #parts - 1) .. LLMNPC_T(" and ") .. parts[#parts])
    local name = LLMNPC_Link and LLMNPC_Link.name and LLMNPC_Link.name() or ""
    self.changes = {}
    if not (LLMNPC_Link and LLMNPC_Link.send) then return end
    LLMNPC_Link.noteExchange("the player changed your timetable at home himself, in your schedule window; it is set "
        .. "already (your timetable shows it): just answer him")
    LLMNPC_Link.send(LLMNPC_T("%1, I changed your schedule: %2.", name, list))
end

function UI:askWords()
    local S = LLMNPC_Schedule
    local box = self.wordsBox
    local words = box and box:getText() or ""
    words = words:gsub("^%s+", ""):gsub("%s+$", "")
    if words == "" or not (LLMNPC_Link and LLMNPC_Link.send) then return end
    box:setText("")
    box:unfocus()
    local at = S.clock(self.addAt)
    S.expectWords(self.addAt, words)
    LLMNPC_Link.noteExchange("the player wants something in your timetable at home, every day at " .. at
        .. ", in his own words: \"" .. words .. "\". Read it once now: if one of your routine tasks does it, add that "
        .. "task at " .. at .. " (a routine change) and say back in a few words what you will do then; if none of them "
        .. "does it, say so plainly and change nothing")
    LLMNPC_Link.send(LLMNPC_T("Every day at %1: %2.", at, words))
end

for _, name in ipairs({ "box", "disc", "icon", "text", "mouseIn", "hit", "iconButton" }) do
    UI[name] = function(self, ...) return C[name](self, ...) end
end

function UI:hitAt(x, y)
    for i = #self.hits, 1, -1 do
        local h = self.hits[i]
        if x >= h.x and x < h.x + h.w and y >= h.y and y < h.y + h.h then return h end
    end
    return nil
end

function UI:stripMinute(x)
    local s = self.stripBox
    local m = (x - s.x) / s.w * 1440
    return LLMNPC_Schedule.wrap(math.floor(m / SNAP_MINUTES + 0.5) * SNAP_MINUTES)
end

function UI:onMouseDown(x, y)
    -- The strip (2026-12-14): a set time dragged to another; a click elsewhere on it picks the time to add.
    local s = self.stripBox
    if s and x >= s.x - 8 and x < s.x + s.w + 8 and y >= s.y - 4 and y < s.y + s.h + 4 then
        local S = LLMNPC_Schedule
        for _, e in ipairs(S.entries()) do
            local ex = s.x + s.w * e.at / 1440
            if math.abs(x - ex) <= 8 then
                self.dragEntry, self.dragFrom = e, e.at
                return true
            end
        end
        self.addAt = self:stripMinute(math.max(s.x, math.min(s.x + s.w - 1, x)))
        return true
    end
    local h = self:hitAt(x, y)
    if h then
        self.pressed = h
        return true
    end
    self.dragging = true
    self.grabX, self.grabY = getMouseX() - self:getAbsoluteX(), getMouseY() - self:getAbsoluteY()
    return true
end

function UI:onMouseMove()
    if self.dragEntry and self.stripBox then
        local s = self.stripBox
        local x = math.max(s.x, math.min(s.x + s.w - 1, self:getMouseX()))
        self.dragEntry.at = self:stripMinute(x)
        return
    end
    if self.dragging then
        self:setX(getMouseX() - self.grabX)
        self:setY(getMouseY() - self.grabY)
    end
end

function UI:onMouseMoveOutside() self:onMouseMove() end

function UI:onMouseUp(x, y)
    if self.dragEntry then
        local e, from = self.dragEntry, self.dragFrom
        self.dragEntry = nil
        if e.at ~= from then
            local S = LLMNPC_Schedule
            table.sort(S.entries(), function(a, b) return a.at < b.at end)
            self:noteChange(LLMNPC_T("%1 at %2 now, not %3", lowerFirst(S.words(e)), S.clock(e.at), S.clock(from)))
        end
        return true
    end
    if self.dragging then
        self.dragging = false
        return true
    end
    local h, p = self:hitAt(x, y), self.pressed
    if h and p and h.x == p.x and h.y == p.y then h.action() end
    self.pressed = nil
    return true
end

function UI:onMouseUpOutside()
    if self.dragEntry then self:onMouseUp(self:getMouseX(), self:getMouseY()) end
    self.dragging = false
    self.pressed = nil
end

-- Wheel over the time in the add row: half an hour a notch.
function UI:onMouseWheel(del)
    if self.timeBox and self:mouseIn(self.timeBox.x, self.timeBox.y, self.timeBox.w, self.timeBox.h) then
        self.addAt = LLMNPC_Schedule.wrap(self.addAt - del * STEP_MINUTES)
        return true
    end
    -- Over the chore: the next or the one before in the drop-down's order.
    if self.pickBox and self:mouseIn(self.pickBox.x, self.pickBox.y, self.pickBox.w, self.pickBox.h) then
        local n = #LLMNPC_Schedule.choices()
        self.addTask = (self.addTask - 1 + (del > 0 and 1 or -1)) % n + 1
        return true
    end
    return false
end

-- A button as in her status and equipment windows: lit on hover.
function UI:pill(label, x, y, w, h, c, action)
    local over = self:mouseIn(x, y, w, h)
    self:box("pill", x, y, w, h, over and c.accent or c.button)
    local tc = over and c.dark or c.text
    self:drawTextCentre(label, x + w / 2, y + (h - FS) / 2, tc[1], tc[2], tc[3], 1, UIFont.Small)
    if action then self:hit(x, y, w, h, action) end
end

-- A part of the window: its area, and its name in small muted words, as her status window's parts.
function UI:section(title, y, h, c)
    self:box("round12", 8, y, W - 16, h, c.area)
    self:text(title, PAD, y + 10, c.muted)
    return y + 14 + FS + 6
end

-- The chore drop-down (2026-12-12: rather than arrows), drawn as her windows: her jobs on the left; the one
-- under the mouse (or clicked) shows its tasks on the right; a click on a task picks it. A click anywhere else shuts it.
LLMNPC_SchedulePick = ISPanel:derive("LLMNPC_SchedulePick")
local Pick = LLMNPC_SchedulePick
for _, name in ipairs({ "box", "text", "mouseIn" }) do
    Pick[name] = function(self, ...) return C[name](self, ...) end
end

function Pick:new(owner, x, y)
    local S = LLMNPC_Schedule
    local jw, tw, rows = 0, 0, #S.ORDER
    for _, job in ipairs(S.ORDER) do
        local J = S.JOBS[job]
        jw = math.max(jw, TM:MeasureStringX(UIFont.Small, J.label or job))
        rows = math.max(rows, #J.tasks)
        for _, task in ipairs(J.tasks) do tw = math.max(tw, TM:MeasureStringX(UIFont.Small, S.words({ job = job, task = task }))) end
    end
    jw, tw = jw + 44, tw + 28
    local o = ISPanel.new(self, x, y, 6 + jw + 6 + tw + 6, 6 + rows * ROW + 6)
    o.background = false
    o.owner, o.jw, o.tw = owner, jw, tw
    local pick = S.choices()[owner.addTask]
    o.job = pick and pick.job or S.ORDER[1]
    return o
end

function Pick:rowAt(x, y)
    local i = math.floor((y - 6) / ROW) + 1
    if y < 6 or i < 1 then return nil end
    if x >= 6 and x < 6 + self.jw then return "job", i end
    if x >= 12 + self.jw and x < 12 + self.jw + self.tw then return "task", i end
    return nil
end

function Pick:prerender()
    local S = LLMNPC_Schedule
    local c = C.NEAR
    self:box("round12", 0, 0, self.width, self.height, c.card, 0.99)
    self:box("round12_line", 0, 0, self.width, self.height, c.border)
    local where, row = self:rowAt(self:getMouseX(), self:getMouseY())
    if where == "job" and S.ORDER[row] then self.job = S.ORDER[row] end
    local pick = S.choices()[self.owner.addTask] or {}
    for i, job in ipairs(S.ORDER) do
        local y = 6 + (i - 1) * ROW
        local on = job == self.job
        if on then self:box("round6", 6, y, self.jw, ROW, c.button) end
        self:text(LLMNPC_T(S.JOBS[job].label or job), 16, y + (ROW - FS) / 2, on and c.her or c.text)
        self:text(">", 6 + self.jw - 18, y + (ROW - FS) / 2, c.muted)
    end
    local x = 12 + self.jw
    self:drawRect(x - 3, 10, 1, self.height - 20, 0.5, c.border[1], c.border[2], c.border[3])
    for i, task in ipairs(S.JOBS[self.job].tasks) do
        local y = 6 + (i - 1) * ROW
        local over = where == "task" and row == i
        if over then self:box("round6", x, y, self.tw, ROW, c.accent) end
        local chosen = pick.job == self.job and pick.task == task
        self:text(S.words({ job = self.job, task = task }), x + 12, y + (ROW - FS) / 2,
            over and c.dark or chosen and c.her or c.text)
    end
end

function Pick:render() end
function Pick:onMouseDown() return true end

function Pick:onMouseUp(x, y)
    local S = LLMNPC_Schedule
    local where, row = self:rowAt(x, y)
    if where == "job" and S.ORDER[row] then
        self.job = S.ORDER[row]
    elseif where == "task" then
        local task = S.JOBS[self.job].tasks[row]
        if task then
            for i, ch in ipairs(S.choices()) do
                if ch.job == self.job and ch.task == task then self.owner.addTask = i end
            end
            Pick.shut()
        end
    end
    return true
end

function Pick:onMouseDownOutside()
    Pick.shutAt = getTimestampMs()
    Pick.shut()
end

function Pick.shut()
    local p = Pick.instance
    if p then
        p:setVisible(false)
        p:removeFromUIManager()
        Pick.instance = nil
    end
end

-- Under the box at x, y (h high), or over it when the screen ends first.
function UI:openPicker(x, y, h)
    -- The click that shut it, on the box itself, does not open it again.
    if Pick.instance or getTimestampMs() - (Pick.shutAt or 0) < 250 then return Pick.shut() end
    local p = Pick:new(self, self:getAbsoluteX() + x, self:getAbsoluteY() + y + h + 4)
    if p:getY() + p:getHeight() > getCore():getScreenHeight() then p:setY(self:getAbsoluteY() + y - 4 - p:getHeight()) end
    p:initialise()
    p:addToUIManager()
    p:bringToTop()
    Pick.instance = p
end

-- A small arrow pointing down, its top centred at x, y.
function UI:arrowDown(x, y, c)
    for i = 0, 4 do
        local w = 9 - i * 2
        self:drawRect(x - w / 2, y + i, w, 1, 1, c[1], c[2], c[3])
    end
end

-- "Now": what she is doing, what comes next, her chores round.
function UI:drawNow(c, y)
    local lines = {}
    local function add(text, color, mark) lines[#lines + 1] = { text = text, color = color or c.text, mark = mark } end
    local name = LLMNPC_Link and LLMNPC_Link.name and LLMNPC_Link.name() or "She"
    local brain = brainNow()
    local view = LLMNPC_Routine and LLMNPC_Routine.view and LLMNPC_Routine.view() or nil
    local doing = LLMNPC_Link and LLMNPC_Link.doing and LLMNPC_Link.doing() or ""
    if view then
        add(view.phase == "working" and (view.what ~= "" and view.what or LLMNPC_T("Doing a chore"))
            or view.phase == "returning" and LLMNPC_T("Going back to her spot") or LLMNPC_T("At home, between chores"), c.text, "now")
        if view.last ~= "" then add(LLMNPC_T("Previous: %1", view.last), c.muted) end
        -- What comes next: her next set time, or her next check on the animals, the sooner first.
        local S = LLMNPC_Schedule
        local soon = {}
        local entry, wait = nil, nil
        if S and S.hasWatch() then entry, wait = S.nextEntry() end
        if entry then soon[#soon + 1] = { wait = wait, text = S.clock(entry.at) .. " " .. S.words(entry) } end
        if view.nextRound then soon[#soon + 1] = { wait = view.nextRound, text = LLMNPC_T("Check on the animals") } end
        table.sort(soon, function(a, b) return a.wait < b.wait end)
        for i, n in ipairs(soon) do
            add(LLMNPC_T(i == 1 and "Next: %1" or "After that: %1", n.text .. " (" .. duration(n.wait) .. ")"), c.muted, "next")
        end
    elseif brain.now then
        local head = brain.intent and brain.intent ~= "" and not LLMNPC_Text.translated() and brain.intent or stepWords(brain.now.module)
        if doing ~= "" and (brain.now.module == "follow" or brain.now.module == "wait") then head = doing:sub(1, 1):upper() .. doing:sub(2) end
        add(head, c.text, "now")
        if brain.step then
            add(LLMNPC_T("Step %1 of %2: %3", brain.step, brain.of, stepWords(brain.now.module)), c.muted)
        end
        for i, module in ipairs(brain.next) do
            if i > 4 then break end
            add(LLMNPC_T(i == 1 and "Next: %1" or "After that: %1", stepWords(module)), c.muted, "next")
        end
        if brain.standing and brain.standing ~= brain.now.module and #brain.next == 0 then
            add(LLMNPC_T("After that: back to %1", stepWords(brain.standing):lower()), c.muted, "next")
        end
    else
        add(doing ~= "" and (doing:sub(1, 1):upper() .. doing:sub(2)) or LLMNPC_T("%1 has nothing to do right now", name), c.text, "now")
    end
    local top = y
    local h = 14 + FS + 6 + #lines * LINE + 12
    y = self:section(LLMNPC_T("Now"), y, h, c)
    for _, l in ipairs(lines) do
        local x = PAD
        if l.mark == "now" then
            self:disc(x, y + FS / 2 - 3, 10, c.accent)
        elseif l.mark == "next" then
            self:disc(x, y + FS / 2 - 3, 10, c.border, 1, "circle_line")
        end
        self:text(fit(l.text, W - PAD * 2 - 24), x + 20, y, l.color)
        y = y + LINE
    end
    return top + h + 10
end

-- The day on a strip: hour ticks, her set times, her checks on the animals in between, now.
function UI:drawStrip(c, x, y, w)
    local S = LLMNPC_Schedule
    self.stripBox = { x = x, y = y, w = w, h = STRIP_H }
    self:box("round6", x, y, w, STRIP_H, c.input)
    -- The time picked to add, as a faint mark.
    if S.hasWatch() then
        local ax = x + w * self.addAt / 1440
        self:drawRect(ax - 1, y + 3, 2, STRIP_H - 6, 0.6, c.her[1], c.her[2], c.her[3])
    end
    if S.rounds() then
        self:drawRect(x + 2, y + STRIP_H / 2 - 3, w - 4, 6, 0.4, c.accent[1], c.accent[2], c.accent[3])
    end
    for hour = 0, 24, 3 do
        local tx = x + w * hour / 24
        self:drawRect(tx, y + STRIP_H - 6, 1, 6, 0.6, c.muted[1], c.muted[2], c.muted[3])
        local label = string.format("%02d", hour % 24 == 0 and hour or hour)
        local lw = TM:MeasureStringX(UIFont.Small, label)
        self:drawTextZoomed(label, math.max(x, math.min(x + w - lw * 0.8, tx - lw * 0.4)), y + STRIP_H + 2, 0.8,
            c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
    end
    local over = nil
    for _, e in ipairs(S.entries()) do
        local ex = x + w * e.at / 1440
        local on = e == self.dragEntry or (not self.dragEntry and self:mouseIn(ex - 8, y, 16, STRIP_H))
        self:disc(ex - 7, y + STRIP_H / 2 - 7, 14, on and c.text or c.her)
        if on then over = e end
    end
    local nowX = x + w * S.now() / 1440
    self:drawRect(nowX - 1, y - 4, 2, STRIP_H + 8, 1, c.you[1], c.you[2], c.you[3])
    self:drawTextZoomed(LLMNPC_T("now"), nowX - TM:MeasureStringX(UIFont.Small, LLMNPC_T("now")) * 0.4, y - 4 - FS * 0.8, 0.8,
        c.you[1], c.you[2], c.you[3], 1, UIFont.Small)
    if over then
        local label = S.clock(over.at) .. "  " .. S.words(over)
        local lw = TM:MeasureStringX(UIFont.Small, label) + 16
        local lx = math.max(x, math.min(x + w - lw, x + w * over.at / 1440 - lw / 2))
        self:box("round6", lx, y - FS - 14, lw, FS + 8, c.buttonOn)
        self:text(label, lx + 8, y - FS - 10, c.text)
    end
end

function UI:drawAddRow(c, y)
    local S = LLMNPC_Schedule
    local tasks = S.choices()
    if self.addTask > #tasks then self.addTask = 1 end
    local bw = ROW
    local x = PAD
    self:pill("-", x, y, bw, ROW, c, function() self.addAt = S.wrap(self.addAt - STEP_MINUTES) end)
    x = x + bw + 4
    local tw = TM:MeasureStringX(UIFont.Small, "00:00") + 24
    self.timeBox = { x = x, y = y, w = tw, h = ROW }
    self:box("round6", x, y, tw, ROW, c.input)
    self:drawTextCentre(S.clock(self.addAt), x + tw / 2, y + (ROW - FS) / 2, c.her[1], c.her[2], c.her[3], 1, UIFont.Small)
    x = x + tw + 4
    self:pill("+", x, y, bw, ROW, c, function() self.addAt = S.wrap(self.addAt + STEP_MINUTES) end)
    x = x + bw + 12
    local longest = 0
    for _, t in ipairs(tasks) do longest = math.max(longest, TM:MeasureStringX(UIFont.Small, S.words(t))) end
    local kw = longest + 48
    local pick = tasks[self.addTask]
    local over = self:mouseIn(x, y, kw, ROW)
    self:box("round6", x, y, kw, ROW, over and c.button or c.input)
    self:text(S.words(pick), x + 12, y + (ROW - FS) / 2, c.text)
    self:arrowDown(x + kw - 18, y + ROW / 2 - 2, c.muted)
    local px, py = x, y
    self:hit(x, y, kw, ROW, function() self:openPicker(px, py, ROW) end)
    self.pickBox = { x = x, y = y, w = kw, h = ROW }
    x = x + kw + 12
    local aw = TM:MeasureStringX(UIFont.Small, LLMNPC_T("Add")) + 36
    self:pill(LLMNPC_T("Add"), math.min(x, W - PAD - aw), y, aw, ROW, c, function()
        if not S.add(self.addAt, pick.task, "", pick.job) then
            self.note, self.noteUntil = LLMNPC_T("That's as many set times as she keeps."), getTimestampMs() + 3000
        else
            self:noteChange(LLMNPC_T("%1 at %2", lowerFirst(S.words(pick)), S.clock(self.addAt)))
        end
    end)
    y = y + ROW + 8
    -- His own words for that time.
    self:text(LLMNPC_T(WORDS_HINT), PAD, y, c.muted)
    y = y + FS + 6
    local askW = TM:MeasureStringX(UIFont.Small, LLMNPC_T("Ask her")) + 36
    local box = self.wordsBox
    if box then
        box:setX(PAD)
        box:setY(y)
        box:setWidth(W - PAD * 2 - askW - 12)
        box:setHeight(ROW)
        box:setVisible(true)
    end
    self:pill(LLMNPC_T("Ask her"), W - PAD - askW, y, askW, ROW, c, function() self:askWords() end)
    return y + ROW + 12
end

function UI:drawTimetable(c, y)
    local S = LLMNPC_Schedule
    local entries = S.entries()
    local top = y
    local listRows = math.max(1, #entries)
    local h = 14 + FS + 6 + (FS + 10) + STRIP_H + FS + 18 + listRows * ROW + 10 + ROW + 12 + ROW + 10
        + (S.hasWatch() and (FS + 6 + ROW + 8) or 0)
    y = self:section(LLMNPC_T("Timetable at home"), y, h, c)
    -- Space above the strip for "now" and a hovered time's label.
    y = y + FS + 10
    local sx, sw = PAD + 4, W - (PAD + 4) * 2
    self:drawStrip(c, sx, y, sw)
    y = y + STRIP_H + FS + 18
    -- The set times.
    if #entries == 0 then
        self:text(S.hasWatch() and LLMNPC_T("No set times yet. Add one below, or ask her.") or LLMNPC_T("No set times yet."), PAD,
            y + (ROW - FS) / 2, c.muted)
        y = y + ROW
    end
    for i, e in ipairs(entries) do
        local rx, rw = PAD, W - PAD * 2
        if self:mouseIn(rx, y, rw, ROW) then self:box("round6", rx - 6, y, rw + 12, ROW, c.button) end
        self:text(S.clock(e.at), rx + 6, y + (ROW - FS) / 2, c.her)
        self:text(S.words(e), rx + 80, y + (ROW - FS) / 2, c.text)
        local bx = rx + rw - ROW + 4
        self:iconButton(bx, y + 2, ROW - 4, "close", false, c, function()
            self:noteChange(LLMNPC_T("no more %1 at %2", lowerFirst(S.words(e)), S.clock(e.at)))
            S.removeAt(i)
        end)
        y = y + ROW
    end
    y = y + 10
    -- Add a time: [-] 07:00 [+]  [Feed the animals v]  [Add]; the chore from a drop-down of her jobs. Without a
    -- watch, a line saying she needs one instead.
    self.timeBox, self.pickBox = nil, nil
    if self.wordsBox and not S.hasWatch() then self.wordsBox:setVisible(false) end
    if not S.hasWatch() then
        self:text(fit(LLMNPC_T(NO_WATCH), W - PAD * 2), PAD, y + (ROW - FS) / 2, c.her)
        y = y + ROW + 12
    else
        y = self:drawAddRow(c, y)
    end
    -- Her checks on the animals in between the set times.
    local on = S.rounds()
    local cb = ROW - 8
    self:box("round6", PAD, y + 4, cb, cb, on and c.accent or c.input)
    if on then self:box("round6", PAD + cb * 0.28, y + 4 + cb * 0.28, cb * 0.44, cb * 0.44, c.dark) end
    self:text(LLMNPC_T(CHECKS), PAD + cb + 12, y + (ROW - FS) / 2, c.text)
    self:hit(PAD, y, W - PAD * 2, ROW, function()
        S.setRounds(not S.rounds())
        self:noteChange(S.rounds() and LLMNPC_T("check on the animals every 20 minutes again") or LLMNPC_T("no more checks on the animals in between"))
    end)
    return top + h + 10
end

function UI:prerender()
    self.hits = {}
    local c = C.NEAR
    self:box("round18", 0, 0, self.width, self.height, c.card, 0.97)
    self:box("round18_line", 0, 0, self.width, self.height, c.border)
    local name = LLMNPC_Link and LLMNPC_Link.name and LLMNPC_Link.name() or "Her"
    self:iconButton(self.width - 10 - BUTTON, 10, BUTTON, "close", false, c, function() UI.close() end)
    -- Title, and under it one line in small muted words (a note for a moment), as her equipment window.
    self:text(LLMNPC_T("%1's schedule", name), PAD, 18, c.her, UIFont.Medium)
    local line = self.note and getTimestampMs() < (self.noteUntil or 0) and self.note or LLMNPC_T(FOOT)
    self:drawTextZoomed(line, PAD, 18 + FM + 8, 0.85, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
    local y = TOP - 10
    if not LLMNPC_Schedule then return end
    y = self:drawNow(c, y)
    y = self:drawTimetable(c, y)
    if math.abs(self.height - (y + 2)) > 1 then self:setHeight(y + 2) end
end

function UI:render() end

function UI.open()
    local ui = UI.instance
    if not ui then
        local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
        ui = UI:new(math.floor(sw / 2 - W / 2), math.floor(sh / 2 - 320))
        ui:initialise()
        ui:addToUIManager()
        UI.instance = ui
    end
    ui:setVisible(true)
    ui:bringToTop()
    return ui
end

function UI.close()
    Pick.shut()
    local ui = UI.instance
    if ui then
        pcall(ui.sayChanges, ui)
        ui:setVisible(false)
        ui:removeFromUIManager()
        UI.instance = nil
    end
end

function UI.toggle()
    if UI.instance then UI.close() else UI.open() end
end
