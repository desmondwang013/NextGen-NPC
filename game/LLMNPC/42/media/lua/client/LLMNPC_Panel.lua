-- Her panel (2026-11-12): everything about her in one window, one click away (her face on the
-- game's left sidebar, or the person button in her chat bar). It shows her status (needs, hands, skills).
-- Health opens the game's own health window on her (Down.examine; until 2026-12-21 a list of her wounds
-- here, where none could be treated). Her things open in the game's own loot window (Inventory
-- button; LLMNPC_Link.openInventory), never a list of ours. Drawn like her chat bar, with its helpers
-- (LLMNPC_Chat.box, .text, .iconButton ...). Idea from the Companion Dogs mod's status window; our own
-- code. Data from the bridge: LLMNPC_Link.character(), LLMNPC_Link.openInventory().

require "ISUI/ISPanel"
require "ISUI/ISUI3DModel"

LLMNPC_Panel = ISPanel:derive("LLMNPC_Panel")

local TM = getTextManager()
local FS = TM:getFontHeight(UIFont.Small)
local FM = TM:getFontHeight(UIFont.Medium)
local LINE_H = FS + 4
-- CW: the column of text and bars. Her standing figure moved to her equipment window (LLMNPC_Equip,
-- 2026-11-20), with what she wears.
local PAD = 18
-- Wide enough for the four buttons in this font (at a large font "Equipment" sat on "Health",
-- 2026-11-20): each pill is its label and 36, with 8 between them.
local function pillW(label) return TM:MeasureStringX(UIFont.Small, label) + 36 end
local CW = math.max(560, PAD + pillW(LLMNPC_T("Health")) + 8 + pillW(LLMNPC_T("Equipment")) + 8 + pillW(LLMNPC_T("Inventory")) + 8 + pillW(LLMNPC_T("Live view")) + PAD)
local W = CW
local BUTTON = 36
local PORTRAIT = 96
-- Tall enough for her name, what she is doing and how she feels, at any font size.
local HEADER = math.max(PORTRAIT + 28, 14 + 14 + FM + FS + FS + 12)
-- Status is the tallest tab: its rows decide the panel's height.
local STATUS_H = (LINE_H + 2) + 7 * (LINE_H + 6) + 8 + (LINE_H + 2) + (LINE_H + 12) + (LINE_H + 2) + 5 * (LINE_H + 2) + PAD
local SKILL_NAMES = { Strength = "Strength", Fitness = "Fitness", Aiming = "Aiming", Blunt = "Long blunt",
    Axe = "Axe", SmallBlade = "Short blade", Nimble = "Nimble", Sneak = "Sneaking", FirstAid = "First aid" }

local function link() return LLMNPC_Link end
local C = LLMNPC_Chat

local function bondLabel()
    if not LLMNPC_Affinity then return "" end
    local level, bond = LLMNPC_Affinity.level(), LLMNPC_Affinity.bond()
    if bond == "love" then return LLMNPC_T("In love with you") end
    if level <= 1 then return LLMNPC_T("Wary of you") end
    if level <= 4 then return LLMNPC_T("Friendly, a little guarded") end
    if level <= 6 then return LLMNPC_T("Close to you") end
    if level <= 9 then return LLMNPC_T("You matter to her") end
    return LLMNPC_T("Family")
end

function LLMNPC_Panel:new(x, y)
    local h = HEADER + 56 + STATUS_H
    local o = ISPanel.new(self, x, y, W, h)
    o.background = false
    o.tab = "status"
    o.hits = {}
    o.scroll = 0
    o.moveWithMouse = false
    return o
end

-- The bar's helpers draw on any element that has a hits list.
for _, name in ipairs({ "box", "disc", "icon", "text", "mouseIn", "hit", "iconButton", "drawFace" }) do
    LLMNPC_Panel[name] = function(self, ...) return C[name](self, ...) end
end

function LLMNPC_Panel:hitAt(x, y)
    for i = #self.hits, 1, -1 do
        local h = self.hits[i]
        if x >= h.x and x < h.x + h.w and y >= h.y and y < h.y + h.h then return h end
    end
    return nil
end

function LLMNPC_Panel:onMouseDown(x, y)
    local h = self:hitAt(x, y)
    if h then
        self.pressed = h
        return true
    end
    self.dragging = true
    self.grabX, self.grabY = getMouseX() - self:getAbsoluteX(), getMouseY() - self:getAbsoluteY()
    return true
end

function LLMNPC_Panel:onMouseMove()
    if self.dragging then
        self:setX(getMouseX() - self.grabX)
        self:setY(getMouseY() - self.grabY)
    end
end

function LLMNPC_Panel:onMouseMoveOutside()
    self:onMouseMove()
end

function LLMNPC_Panel:onMouseUp(x, y)
    if self.dragging then
        self.dragging = false
        return true
    end
    local h, p = self:hitAt(x, y), self.pressed
    if h and p and h.x == p.x and h.y == p.y then h.action() end
    self.pressed = nil
    return true
end

function LLMNPC_Panel:onMouseUpOutside()
    self.dragging = false
    self.pressed = nil
end


-- A bar from 0 to 1, coloured from calm to alarming (or the other way for health).
function LLMNPC_Panel:bar(label, value, y, good, c)
    local x, w = PAD, CW - PAD * 2
    self:text(label, x, y, c.text)
    -- The label column fits the longest label in this font ("Unhappiness" ran into its bar).
    local lw = math.max(150, TM:MeasureStringX(UIFont.Small, LLMNPC_T("Unhappiness")) + 18)
    local bx, bw = x + lw, w - lw
    local by = y + (FS - 10) / 2 + 1
    self:box("round6", bx, by, bw, 12, c.input)
    local v = math.max(0, math.min(1, value or 0))
    local bad = good and (1 - v) or v
    local col = bad > 0.6 and { 0.92, 0.42, 0.32 } or (bad > 0.3 and { 0.95, 0.75, 0.32 } or { 0.55, 0.82, 0.48 })
    if v > 0.02 then self:box("round6", bx, by, math.max(12, bw * v), 12, col) end
end

function LLMNPC_Panel:drawStatus(info, c, y)
    self:text(LLMNPC_T("How she is"), PAD, y, c.muted)
    y = y + LINE_H + 2
    -- Like the player's own bars: full when she is well, emptying as hunger, thirst and the rest grow.
    for _, row in ipairs({ { "Health", info.health }, { "Hunger", 1 - info.hunger }, { "Thirst", 1 - info.thirst },
        { "Tiredness", 1 - info.tired }, { "Pain", 1 - info.pain }, { "Stress", 1 - info.stress },
        { "Unhappiness", 1 - info.unhappy } }) do
        self:bar(LLMNPC_T(row[1]), row[2], y, true, c)
        y = y + LINE_H + 6
    end
    y = y + 8
    self:text(LLMNPC_T("In her hands"), PAD, y, c.muted)
    y = y + LINE_H + 2
    local hands = info.primary and (info.primary .. (info.secondary and (", " .. info.secondary) or "")) or LLMNPC_T("nothing")
    self:text(hands, PAD, y, c.text)
    y = y + LINE_H + 12
    self:text(LLMNPC_T("Skills"), PAD, y, c.muted)
    y = y + LINE_H + 2
    -- Two columns: name above, ten small marks after it.
    local colW = (CW - PAD * 2) / 2
    for i, skill in ipairs(info.skills) do
        local col = (i - 1) % 2
        local row = math.floor((i - 1) / 2)
        local x = PAD + col * colW
        local ry = y + row * (LINE_H + 2)
        self:drawTextZoomed(LLMNPC_T(SKILL_NAMES[skill.name] or skill.name), x, ry + 2, 0.85, c.text[1], c.text[2], c.text[3], 1, UIFont.Small)
        local bx = x + colW - 10 * 11 - 8
        for m = 1, 10 do
            local sc = m <= skill.level and c.accent or c.input
            self:drawRect(bx + (m - 1) * 11, ry + (FS - 8) / 2 + 1, 8, 8, 1, sc[1], sc[2], sc[3])
        end
    end
end

function LLMNPC_Panel:prerender()
    self.hits = {}
    local c = C.NEAR
    local info = link() and link().character and link().character() or nil
    self:box("round18", 0, 0, self.width, self.height, c.card, 0.97)
    self:box("round18_line", 0, 0, self.width, self.height, c.border)
    self:iconButton(self.width - 10 - BUTTON, 10, BUTTON, "close", false, c, function() LLMNPC_Panel.close() end)
    if not info then
        self:text(LLMNPC_T("She is not here."), PAD, PAD, c.muted)
        return
    end
    -- Header: her face, name, what she is doing, how she feels about you (words, never a number).
    local px, py = PAD, 14
    self:disc(px - 3, py - 3, PORTRAIT + 6, c.panel, 1)
    self:disc(px, py, PORTRAIT, { 138 / 255, 116 / 255, 88 / 255 })
    if not self:drawFace(px + 2, py + 2, PORTRAIT - 4) then
        self:drawTextCentre(string.sub(info.name, 1, 1), px + PORTRAIT / 2, py + PORTRAIT / 2 - FM / 2, c.her[1], c.her[2], c.her[3], 1, UIFont.Medium)
    end
    local tx = px + PORTRAIT + 16
    self:text(info.name, tx, py + 6, c.her, UIFont.Medium)
    local doing = link().doing and link().doing() or ""
    -- Both lines stay inside the card, left of the close button.
    local room = self.width - 10 - BUTTON - 8 - tx
    self:drawTextZoomed(C.fitText(doing ~= "" and doing or LLMNPC_T("nearby"), room / 0.85), tx, py + 10 + FM, 0.85, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
    local bond = bondLabel()
    if bond ~= "" then self:text(C.fitText(bond, self.width - PAD - tx), tx, py + 14 + FM + FS, c.text) end
    -- Four buttons, each opening a window of its own: her health, what she wears, her things, a live picture of her. One row across the
    -- card, equal widths, lined up with the box below, each a filled and outlined button (2026-12-22: the old
    -- ones had no visible shape and sat crowded at the right, so they read as loose text).
    local ty = HEADER
    local note = function(text) self.note, self.noteUntil = text, getTimestampMs() + 3000 end
    local buttons = {
        { "Health", function()
            local near = LLMNPC_Items and LLMNPC_Items.herInReach and LLMNPC_Items.herInReach()
            if not (near and LLMNPC_Down and LLMNPC_Down.examine and LLMNPC_Down.examine(getPlayer())) then
                note(LLMNPC_T("Come closer to check her wounds."))
            end
        end },
        { "Equipment", function() if LLMNPC_Equip then LLMNPC_Equip.toggle() end end },
        { "Inventory", function()
            if not (link() and link().openInventory and link().openInventory()) then note(LLMNPC_T("Come closer to see her things.")) end
        end },
        -- A live picture of her wherever she is (LLMNPC_View): the one button that works at any distance.
        { "Live view", function()
            if not LLMNPC_View then return end
            local result = LLMNPC_View.toggle()
            if result ~= "ok" then note(LLMNPC_T(tostring(result))) end
        end },
    }
    local gap, bh = 8, 38
    local bw = math.floor((CW - 16 - gap * (#buttons - 1)) / #buttons)
    for i, button in ipairs(buttons) do
        local bx = 8 + (i - 1) * (bw + gap)
        local over = self:mouseIn(bx, ty, bw, bh)
        self:box("round12", bx, ty, bw, bh, over and c.accent or c.area)
        if not over then self:box("round12_line", bx, ty, bw, bh, c.border) end
        local tc = over and c.dark or c.text
        self:drawTextCentre(LLMNPC_T(button[1]), bx + bw / 2, ty + (bh - FS) / 2, tc[1], tc[2], tc[3], 1, UIFont.Small)
        self:hit(bx, ty, bw, bh, button[2])
    end
    if self.note and getTimestampMs() < (self.noteUntil or 0) then
        local nw = TM:MeasureStringX(UIFont.Small, self.note) * 0.85
        self:drawTextZoomed(self.note, CW - PAD - nw, ty - FS - 6, 0.85, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
    end
    local y = ty + 56
    self:box("round12", 8, y - 10, CW - 16, self.height - y + 2, c.area)
    self:drawStatus(info, c, y)
end

function LLMNPC_Panel:render()
end

function LLMNPC_Panel.open()
    local panel = LLMNPC_Panel.instance
    if not panel then
        local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
        panel = LLMNPC_Panel:new(math.floor(sw / 2 - W / 2), math.floor(sh / 2 - 300))
        panel:initialise()
        panel:addToUIManager()
        LLMNPC_Panel.instance = panel
    end
    panel:setVisible(true)
    panel:bringToTop()
    return panel
end

function LLMNPC_Panel.close()
    local panel = LLMNPC_Panel.instance
    if panel then
        panel:setVisible(false)
        panel:removeFromUIManager()
        LLMNPC_Panel.instance = nil
    end
end

function LLMNPC_Panel.toggle()
    if LLMNPC_Panel.instance then LLMNPC_Panel.close() else LLMNPC_Panel.open() end
end

-- Her face on the game's left sidebar, below its own buttons: one click opens the panel.
LLMNPC_SidebarButton = ISPanel:derive("LLMNPC_SidebarButton")

function LLMNPC_SidebarButton:new(x, y, w, h)
    local o = ISPanel.new(self, x, y, w, h)
    o.background = false
    o.hits = {}
    return o
end

function LLMNPC_SidebarButton:prerender()
    if not (link() and link().character and link().character()) then return end
    if LLMNPC_Story and LLMNPC_Story.recruited and not LLMNPC_Story.recruited() then return end   -- not before she joins him
    local size = math.min(self.width, self.height) - 4
    local x, y = (self.width - size) / 2, (self.height - size) / 2
    local over = self:isMouseOver()
    C.disc(self, x, y, size, over and C.NEAR.accent or { 138 / 255, 116 / 255, 88 / 255 })
    local face = C.restingFace and C.restingFace()
    if face then
        self:drawTextureScaled(face, x + 2, y + 2, size - 4, size - 4, 1, 1, 1, 1)
    else
        C.disc(self, x + 2, y + 2, size - 4, C.NEAR.panel)
    end
end

function LLMNPC_SidebarButton:onMouseUp()
    if LLMNPC_Story and LLMNPC_Story.recruited and not LLMNPC_Story.recruited() then return true end
    LLMNPC_Panel.toggle()
    return true
end

local function addSidebarButton(sidebar)
    if not sidebar or sidebar.llmnpcButton or not sidebar.invBtn then return end
    sidebar.llmnpcButton = true
    local bottom = 0
    for _, child in pairs(sidebar.children or {}) do
        if child.getBottom and child:isVisible() then bottom = math.max(bottom, child:getBottom()) end
    end
    local w, h = sidebar.invBtn:getWidth(), sidebar.invBtn:getHeight()
    local button = LLMNPC_SidebarButton:new(0, bottom + 10, w, h)
    button:initialise()
    sidebar:addChild(button)
    sidebar.llmnpcButton = button
    sidebar:setHeight(button:getBottom())
    pcall(function() sidebar:addMouseOverToolTipItem(button, LLMNPC_Link and LLMNPC_Link.name and LLMNPC_Link.name() or LLMNPC_T("Companion")) end)
end

local function addToSidebar(sidebar)
    local ok, err = pcall(addSidebarButton, sidebar)
    if not ok then print("[LLMNPC] could not add her sidebar button: " .. tostring(err)) end
end

if ISEquippedItem and not ISEquippedItem.llmnpcHooked then
    local createChildren = ISEquippedItem.createChildren
    function ISEquippedItem:createChildren()
        createChildren(self)
        addToSidebar(self)
    end
    ISEquippedItem.llmnpcHooked = true
end

LLMNPC_Panel.addToSidebar = addToSidebar

-- The sidebar may already be built when this file loads (it was, 2026-11-12): add to it at game start.
Events.OnGameStart.Add(function()
    if ISEquippedItem and ISEquippedItem.instance then addToSidebar(ISEquippedItem.instance) end
end)
