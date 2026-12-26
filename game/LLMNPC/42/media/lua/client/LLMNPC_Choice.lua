-- The choice window (2026-11-28): a visual-novel style scene that fades in over the game, her picture
-- standing behind a dialogue box, her line typed out, and inside the box either a field for the player's answer
-- or, above it, the choices he can make. Drawn in her chat bar's style (rounded panels, soft lines, its colours).
-- Used for her start (his name, then whether she comes along), for asking her along later, and for later big
-- choices.
--   LLMNPC_Choice.askName(line, face, onName, onDone): her line and a field for his name; onName(name) when he
--     answers; her own reply to it (her next spoken line, LLMNPC_Choice.herLine) shows, then a click: onDone().
--   LLMNPC_Choice.ask(line, face, options): her line and the choices, { { text = ..., pick = function() end }, ... }.
require "ISUI/ISPanel"
require "ISUI/ISTextEntryBox"

LLMNPC_Choice = LLMNPC_Choice or {}
local Choice = LLMNPC_Choice

local TM = getTextManager()
local FONT, NAME_FONT, SMALL = UIFont.Medium, UIFont.Medium, UIFont.Small
local FH = TM:getFontHeight(FONT)
local FS = TM:getFontHeight(SMALL)
local FADE_MS = 700
local TYPE_CPS = 45            -- characters a second as her line is typed out
local REPLY_WAIT_MS = 15000    -- how long his name waits for her answer before the window goes on
local INPUT_H = 40
local OPTION_H = FH + 20
local PAD = 28

local function rgb(r, g, b) return { r / 255, g / 255, b / 255 } end
-- Her chat bar's colours (LLMNPC_Chat.NEAR), with these as a fallback.
local function colours()
    return LLMNPC_Chat and LLMNPC_Chat.NEAR or {
        panel = rgb(31, 30, 28), border = rgb(58, 55, 51), text = rgb(236, 231, 223), muted = rgb(180, 173, 163),
        her = rgb(242, 195, 139), input = rgb(21, 20, 19), button = rgb(38, 36, 34), buttonOn = rgb(58, 49, 39),
        accent = rgb(242, 195, 139), herBubble = rgb(50, 44, 37), dark = rgb(34, 25, 15),
    }
end

local nines = {}
local function nine(name)
    local t = nines[name]
    if t == nil and NinePatchTexture then
        t = NinePatchTexture.getSharedTexture("media/ui/LLMNPC/" .. name .. ".png")
        if t then nines[name] = t end
    end
    if t and t:isReady() then return t end
    return nil
end

local function wrap(text, width)
    if LLMNPC_Chat and LLMNPC_Chat.wrapText then return LLMNPC_Chat.wrapText(text, FONT, width) end   -- breaks Chinese too
    local lines, current = {}, ""
    for word in tostring(text):gmatch("%S+") do
        local try = current == "" and word or (current .. " " .. word)
        if current ~= "" and TM:MeasureStringX(FONT, try) > width then
            lines[#lines + 1] = current
            current = word
        else
            current = try
        end
    end
    if current ~= "" then lines[#lines + 1] = current end
    return lines
end

local Panel = ISPanel:derive("LLMNPCChoicePanel")

function Panel:new()
    local w, h = getCore():getScreenWidth(), getCore():getScreenHeight()
    local o = ISPanel:new(0, 0, w, h)
    setmetatable(o, self)
    self.__index = self
    o.background = false
    o.moveWithMouse = false
    o.openedAt = getTimestampMs()
    o.lineAt = getTimestampMs()
    o.line = ""
    o.options = nil
    local bust = LLMNPC_Packs and LLMNPC_Packs.bust("neutral")
    o.tex = bust and getTexture(bust) or nil
    return o
end

function Panel:initialise()
    ISPanel.initialise(self)
    local w, h = self.width, self.height
    self.boxW = math.min(w - 80, 1240)
    self.boxH = math.max(190, math.floor(h * 0.25))
    self.boxX = math.floor((w - self.boxW) / 2)
    self.boxY = h - self.boxH - 36
    self.textX = self.boxX + PAD
    self.textW = self.boxW - 2 * PAD
end

function Panel:box(name, x, y, w, h, c, a)
    local t = nine(name)
    if t then
        t:render(self:getAbsoluteX() + x, self:getAbsoluteY() + y, w, h, c[1], c[2], c[3], a)
    else
        self:drawRect(x, y, w, h, a, c[1], c[2], c[3])
    end
end

function Panel:say(line)
    self.line = line or ""
    self.lineAt = getTimestampMs()
end

function Panel:lineDone()
    return (getTimestampMs() - self.lineAt) / 1000 * TYPE_CPS >= #self.line
end

function Panel:removeEntry()
    if self.entry then
        self:removeChild(self.entry)
        self.entry = nil
    end
    self.onName = nil
end

function Panel:clearControls()
    self.options = nil
    self:removeEntry()
end

-- The choices, above the box: pills in her chat bar's style.
function Panel:showOptions(options)
    self:clearControls()
    self.options = options
    local ow = 0
    for _, o in ipairs(options) do ow = math.max(ow, TM:MeasureStringX(FONT, o.text) + 80) end
    ow = math.min(math.max(ow, 360), self.boxW - 80)
    local total = #options * (OPTION_H + 12) - 12
    local y = self.boxY - total - 26
    for i, o in ipairs(options) do
        o.x, o.y, o.w, o.h = math.floor((self.width - ow) / 2), y + (i - 1) * (OPTION_H + 12), ow, OPTION_H
    end
end

-- The field for his answer, inside the box along its bottom, with a button to send it.
function Panel:showEntry(onName)
    self:clearControls()
    self.onName = onName
    local fw = math.min(460, self.textW - 140)
    self.fieldX, self.fieldY, self.fieldW = self.textX, self.boxY + self.boxH - PAD - INPUT_H, fw
    self.okX, self.okW = self.fieldX + fw + 12, 110
    local entry = ISTextEntryBox:new("", self.fieldX + 16, self.fieldY + math.floor((INPUT_H - FH - 6) / 2), fw - 32, FH + 6)
    entry:initialise()
    entry:instantiate()
    entry.font = FONT
    entry.backgroundColor = { r = 0, g = 0, b = 0, a = 0 }
    entry.borderColor = { r = 0, g = 0, b = 0, a = 0 }
    entry:setMaxTextLength(32)
    entry.onCommandEntered = function() self:sendName() end
    entry:setVisible(false)
    self:addChild(entry)
    self.entry = entry
end

function Panel:sendName()
    if not self.entry or not self.onName then return end
    local name = self.entry:getText()
    if not name or name:gsub("%s", "") == "" then return end
    local go = self.onName
    self:removeEntry()
    go(name)
end

local function inside(x, y, rx, ry, rw, rh)
    return x >= rx and x <= rx + rw and y >= ry and y <= ry + rh
end

function Panel:onMouseDown(x, y)
    if not self:lineDone() then
        self.lineAt = getTimestampMs() - 600000   -- a click shows the rest of her line at once
        return true
    end
    if self.options then
        for _, o in ipairs(self.options) do
            if inside(x, y, o.x, o.y, o.w, o.h) then
                Choice.close()
                if o.pick then o.pick() end
                return true
            end
        end
    end
    if self.entry and self.okX and inside(x, y, self.okX, self.fieldY, self.okW, INPUT_H) then
        self:sendName()
        return true
    end
    if self.onContinue and inside(x, y, self.boxX, self.boxY, self.boxW, self.boxH) then
        local go = self.onContinue
        self.onContinue = nil
        go()
    end
    return true
end

function Panel:prerender()
    local now = getTimestampMs()
    local a = math.min(1, (now - self.openedAt) / FADE_MS)
    local c = colours()
    local mx, my = self:getMouseX(), self:getMouseY()
    -- the game dims a little behind the scene
    self:drawRect(0, 0, self.width, self.height, 0.4 * a, 0, 0, 0)
    -- her picture, rising behind the box's left end, sliding in as it fades in
    if self.tex then
        local th = math.min(math.floor(self.height * 0.6), 640)
        local tw = math.floor(th * self.tex:getWidth() / self.tex:getHeight())
        local slide = math.floor((1 - a) * 40)
        self:drawTextureScaled(self.tex, self.boxX + 30 - slide, self.boxY - th + math.floor(th * 0.28), tw, th, a, 1, 1, 1)
    end
    -- the box
    self:box("round18", self.boxX, self.boxY, self.boxW, self.boxH, c.panel, 0.95 * a)
    self:box("round18_line", self.boxX, self.boxY, self.boxW, self.boxH, c.border, a)
    -- her name, in a pill on the box's top edge
    local name = Choice.speaker or (LLMNPC_Link and LLMNPC_Link.name and LLMNPC_Link.name()) or LLMNPC_T("Survivor")
    local nw, nh = TM:MeasureStringX(NAME_FONT, name) + 36, FH + 12
    local nx, ny = self.boxX + PAD - 6, self.boxY - math.floor(nh / 2)
    self:box("pill", nx, ny, nw, nh, c.herBubble, a)
    self:box("pill_line", nx, ny, nw, nh, c.border, a)
    self:drawText(name, nx + 18, ny + 6, c.her[1], c.her[2], c.her[3], a, NAME_FONT)
    -- her line, typed out
    local shown = math.floor((now - self.lineAt) / 1000 * TYPE_CPS)
    local text = string.sub(self.line, 1, math.max(0, shown))
    local y = self.boxY + PAD + 10
    for _, l in ipairs(wrap(text, self.textW)) do
        self:drawText(l, self.textX, y, c.text[1], c.text[2], c.text[3], a, FONT)
        y = y + FH + 6
    end
    local ready = self:lineDone() and a >= 1
    if ready and self.onContinue then
        local hint = LLMNPC_T("click to go on")
        self:drawText(hint, self.boxX + self.boxW - PAD - TM:MeasureStringX(SMALL, hint), self.boxY + self.boxH - PAD - FS,
            c.muted[1], c.muted[2], c.muted[3], 0.8, SMALL)
    end
    -- his answer: the field and its button, inside the box
    if self.entry then
        if ready then
            self:box("pill", self.fieldX, self.fieldY, self.fieldW, INPUT_H, c.input, 1)
            self:box("pill_line", self.fieldX, self.fieldY, self.fieldW, INPUT_H, c.border, 1)
            if self.entry:getText() == "" then
                self:drawText(LLMNPC_T("Your name..."), self.fieldX + 16, self.fieldY + math.floor((INPUT_H - FH) / 2), c.muted[1], c.muted[2],
                    c.muted[3], 0.7, FONT)
            end
            local over = inside(mx, my, self.okX, self.fieldY, self.okW, INPUT_H)
            self:box("pill", self.okX, self.fieldY, self.okW, INPUT_H, over and c.buttonOn or c.button, 1)
            self:box("pill_line", self.okX, self.fieldY, self.okW, INPUT_H, over and c.accent or c.border, 1)
            local label = LLMNPC_T("Tell her")
            self:drawText(label, self.okX + math.floor((self.okW - TM:MeasureStringX(FONT, label)) / 2),
                self.fieldY + math.floor((INPUT_H - FH) / 2), c.text[1], c.text[2], c.text[3], 1, FONT)
            if not self.entry:isVisible() then
                self.entry:setVisible(true)
                self.entry:focus()
            end
        end
    end
    -- the choices, above the box
    if self.options and ready then
        for _, o in ipairs(self.options) do
            local over = inside(mx, my, o.x, o.y, o.w, o.h)
            self:box("round18", o.x, o.y, o.w, o.h, over and c.buttonOn or c.panel, over and 0.97 or 0.92)
            self:box("round18_line", o.x, o.y, o.w, o.h, over and c.accent or c.border, 1)
            local tc = over and c.her or c.text
            self:drawText(o.text, o.x + math.floor((o.w - TM:MeasureStringX(FONT, o.text)) / 2), o.y + math.floor((o.h - FH) / 2),
                tc[1], tc[2], tc[3], 1, FONT)
        end
    end
    if self.waitingSince and now - self.waitingSince > (self.replyWaitMs or REPLY_WAIT_MS) then
        self.waitingSince = nil
        if self.afterReply then
            local go = self.afterReply
            self.afterReply = nil
            go()
        end
    end
end

-- Her picture by face (2026-11-29): "neutral" is her cold face (the bust with the neutral portrait's face,
-- scripts/art/bust_neutral.py); anything else, the smiling bust.
-- "weeping" (2026-12-09: her father's pendant): art to come; until then her neutral bust.
local function panel(face)
    local p = Choice.instance
    if not p then
        p = Panel:new()
        p:initialise()
        p:addToUIManager()
        Choice.instance = p
    end
    local path = LLMNPC_Packs and LLMNPC_Packs.bust(face)
    p.tex = (path and getTexture(path)) or p.tex
    p:setVisible(true)
    p:bringToTop()
    return p
end

function Choice.isOpen()
    return Choice.instance ~= nil
end

function Choice.close()
    local p = Choice.instance
    if not p then return end
    p:clearControls()
    p:setVisible(false)
    p:removeFromUIManager()
    Choice.instance = nil
end

function Choice.ask(line, face, options)
    local p = panel(face)
    p.thenOptions = nil
    p.onContinue = nil
    p.afterReply = nil
    p.waitingSince = nil
    p:say(line)
    p:showOptions(options)
end

function Choice.askName(line, face, onName, onDone)
    local p = panel(face)
    p.replyWaitMs = nil
    p.onContinue = nil
    p:say(line)
    p:showEntry(function(name)
        p:say("...")
        p.waitingSince = getTimestampMs()
        p.afterReply = onDone
        onName(name)
    end)
end

-- One line of hers, then a click closes the window (and goes on to onDone, if given).
function Choice.tell(line, face, onDone)
    local p = panel(face)
    p.thenOptions = nil
    p.options = nil
    p.afterReply = nil
    p.waitingSince = nil
    p:say(line)
    p.onContinue = function()
        Choice.close()
        if onDone then onDone() end
    end
end

-- "..." until her next spoken line, shown; then a click: onNext() (it may wait again, or close the window).
function Choice.await(face, onNext, waitMs)
    local p = panel(face)
    p.thenOptions = nil
    p.replyWaitMs = waitMs
    p.options = nil
    p.onContinue = nil
    p:say("...")
    p.streaming = nil
    p.waitingSince = getTimestampMs()
    p.afterReply = onNext
end

-- "..." until her next spoken line, shown with the choices under it (a question of hers he answers). If her line
-- does not come within waitMs, fallback is shown instead.
function Choice.awaitThenAsk(face, options, waitMs, fallback)
    local p = panel(face)
    p.replyWaitMs = waitMs
    p.options = nil
    p.onContinue = nil
    p:say("...")
    p.streaming = nil
    p.waitingSince = getTimestampMs()
    p.thenOptions = options
    p.afterReply = function()
        p.thenOptions = nil
        p:say(fallback or "...")
        p:showOptions(options)
    end
end

-- Her next spoken line while the window waits on her answer to his name: shown, then a click goes on.
-- Her line as it streams in, word by word, the same moment it grows in her bubble (2026-12-11: the two were
-- out of step: the window used to wait for the whole line, then type it again from the start).
function Choice.herStream(text)
    local p = Choice.instance
    if not p or not p.waitingSince or not text or text == "" then return end
    if not p.streaming then
        p.streaming = true
        p:say(text)
    else
        p.line = text
    end
end

function Choice.herLine(text)
    local p = Choice.instance
    if not p or not p.waitingSince then return end
    p.waitingSince = nil
    if p.streaming then
        p.streaming = nil
        p.line = text
    else
        p:say(text)
    end
    if p.thenOptions then
        local options = p.thenOptions
        p.thenOptions = nil
        p.afterReply = nil
        p:showOptions(options)
        return
    end
    local go = p.afterReply
    p.afterReply = nil
    p.onContinue = function()
        if go then go() end
    end
end
