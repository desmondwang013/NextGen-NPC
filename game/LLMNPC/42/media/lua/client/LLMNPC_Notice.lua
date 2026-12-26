-- A short notice at the top of the screen when something big happens (2026-11-28): "Amy has joined you",
-- with a line or two on what that means. Sized to its text, above the game's windows; shows for a few seconds,
-- fades out; a click closes it sooner. A key or button written {{like this}} in a line is drawn as a key cap
-- (2026-11-29: show the keys as keys, as they are bound).
require "ISUI/ISPanel"

LLMNPC_Notice = ISPanel:derive("LLMNPC_Notice")

local SHOW_MS, FADE_MS = 8000, 1200
local PAD, GAP = 16, 6
local KPAD = 6          -- either side of a key cap's label
local KEY_MIN = 30      -- the narrowest key cap (a lone comma reads as a key)

local function measure(font, text) return getTextManager():MeasureStringX(font, text) end
local function height(font) return getTextManager():getFontHeight(font) end

-- A line as its pieces: words, and key caps from {{...}}. space: a space before it.
local function pieces(font, text)
    local out, pos, space = {}, 1, false
    -- by hand: Kahlua's gmatch lost the spaces before words (2026-11-30)
    local function words(chunk)
        local i = 1
        while i <= #chunk do
            local c = string.sub(chunk, i, i)
            if c == " " or c == "\t" or c == "\n" then
                space = true
                i = i + 1
            else
                local j = i
                -- Chinese has no spaces: each character is a piece, so a line may break after any of them.
                while j < #chunk and string.byte(chunk, i) < 0x2E80 do
                    local d = string.sub(chunk, j + 1, j + 1)
                    if d == " " or d == "\t" or d == "\n" or string.byte(d) >= 0x2E80 then break end
                    j = j + 1
                end
                out[#out + 1] = { text = string.sub(chunk, i, j), space = space and #out > 0 }
                space = false
                i = j + 1
            end
        end
    end
    while pos <= #text do
        local s, e, label = string.find(text, "{{(.-)}}", pos)
        words(s and string.sub(text, pos, s - 1) or string.sub(text, pos))
        if not s then break end
        out[#out + 1] = { text = label, key = true, space = space and #out > 0 }
        space = false
        pos = e + 1
    end
    for _, p in ipairs(out) do
        p.tw = measure(font, p.text)
        p.w = p.key and math.max(KEY_MIN, p.tw + KPAD * 2) or p.tw
    end
    return out
end

-- The pieces in rows no wider than maxW (2026-11-29: the last line ran off the box). Each row: { w, pieces }.
local function wrap(font, text, maxW)
    local sp = measure(font, "a a") - measure(font, "aa")   -- a lone space measures short (2 px for 6)
    local rows, row = {}, { w = 0 }
    for _, p in ipairs(pieces(font, text)) do
        local add = (p.space and #row > 0 and sp or 0) + p.w
        if #row > 0 and row.w + add > maxW then
            rows[#rows + 1] = row
            row = { w = 0 }
            add = p.w
        end
        p.x = row.w + add - p.w
        row[#row + 1] = p
        row.w = row.w + add
    end
    if #row > 0 then rows[#rows + 1] = row end
    return rows
end

function LLMNPC_Notice:new(title, given)
    local th, lh = height(UIFont.Medium), height(UIFont.Small)
    local sw = getCore():getScreenWidth()
    local face = math.max(48, th + 2 * (lh + GAP))
    -- the widest the text may be: the box keeps 40 px clear of each screen edge
    local maxW = math.max(200, math.min(720, sw - 80 - (PAD + face + PAD) - PAD * 3))
    local lines = {}
    for _, l in ipairs(given) do
        for _, row in ipairs(wrap(UIFont.Small, l, maxW)) do lines[#lines + 1] = row end
    end
    local textW = measure(UIFont.Medium, title)
    for _, row in ipairs(lines) do textW = math.max(textW, row.w) end
    local textH = th + GAP + #lines * (lh + GAP)
    face = math.max(48, math.min(face, textH))
    local w = PAD + face + PAD + math.ceil(textW * 1.1) + PAD * 3
    local h = PAD + math.max(face, textH) + PAD
    local x = math.floor((sw - w) / 2)
    local y = math.floor(getCore():getScreenHeight() * 0.12)
    local o = ISPanel.new(self, x, y, w, h)
    o.title, o.lines, o.face, o.textX = title, lines, face, PAD + face + PAD
    o.shownAt = getTimestampMs()
    o.background = false
    o.moveWithMouse = false
    return o
end

function LLMNPC_Notice:render()
    local C = LLMNPC_Chat
    local near = C and C.NEAR
    local age = getTimestampMs() - self.shownAt
    if age > SHOW_MS + FADE_MS then
        LLMNPC_Notice.close()
        return
    end
    local a = age > SHOW_MS and 1 - (age - SHOW_MS) / FADE_MS or 1
    local panel = near and near.panel or { 0.12, 0.12, 0.11 }
    local accent = near and near.accent or { 0.95, 0.76, 0.55 }
    local text = near and near.text or { 0.93, 0.9, 0.87 }
    self:drawRect(0, 0, self.width, self.height, 0.95 * a, panel[1], panel[2], panel[3])
    self:drawRectBorder(0, 0, self.width, self.height, a, accent[1], accent[2], accent[3])
    local tex = C and C.restingFace and C.restingFace()
    if tex then
        local fy = math.floor((self.height - self.face) / 2)
        if C.disc and a >= 1 then C.disc(self, PAD, fy, self.face, accent) end
        self:drawTextureScaled(tex, PAD + 2, fy + 2, self.face - 4, self.face - 4, a, 1, 1, 1)
    end
    local y = PAD
    self:drawText(self.title, self.textX, y, accent[1], accent[2], accent[3], a, UIFont.Medium)
    y = y + height(UIFont.Medium) + GAP
    local lh = height(UIFont.Small)
    for _, row in ipairs(self.lines) do
        for _, p in ipairs(row) do
            local x = self.textX + p.x
            if p.key then
                -- a key cap: a lighter face, the accent edge, its label in the accent
                self:drawRect(x, y - 2, p.w, lh + 3, 0.9 * a, panel[1] + 0.12, panel[2] + 0.12, panel[3] + 0.12)
                self:drawRectBorder(x, y - 2, p.w, lh + 3, a, accent[1], accent[2], accent[3])
                self:drawRect(x + 1, y + lh, p.w - 2, 1, 0.6 * a, accent[1], accent[2], accent[3])
                self:drawText(p.text, x + math.floor((p.w - p.tw) / 2), y, accent[1], accent[2], accent[3], a, UIFont.Small)
            else
                self:drawText(p.text, x, y, text[1], text[2], text[3], a, UIFont.Small)
            end
        end
        y = y + lh + GAP
    end
end

function LLMNPC_Notice:onMouseUp()
    LLMNPC_Notice.close()
    return true
end

function LLMNPC_Notice.close()
    local n = LLMNPC_Notice.instance
    LLMNPC_Notice.instance = nil
    if n then n:removeFromUIManager() end
end

-- lines: one string or a list of them.
function LLMNPC_Notice.show(title, lines)
    LLMNPC_Notice.close()
    if type(lines) ~= "table" then lines = { tostring(lines or "") } end
    local n = LLMNPC_Notice:new(title, lines)
    n:initialise()
    n:addToUIManager()
    n:setAlwaysOnTop(true)
    LLMNPC_Notice.instance = n
    pcall(function() getSoundManager():playUISound("UIActivateMainMenuItem") end)
    return n
end
