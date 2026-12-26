-- Her equipment window (2026-11-20): how she looks (the game's own 3D view of her live body) and what she
-- wears and holds, part of the body by part. One part can hold several things at once (underwear, a T-shirt, a
-- sweater and a jacket on her torso): each part lists its layers, the outermost first, in the game's own
-- wearing order (its body location order). Once she lets the player dress her (affinity "wear") and he is
-- beside her, he drags clothes or a weapon from his inventory onto the window to put them on her, and takes a
-- layer off with its button (it stays in her things). The idea of parts around her figure with stacked layers
-- is from the Stay With Me mod's equipment window; the code is our own. Drawn like her panel, with the chat
-- bar's helpers. The putting on and taking off is the bridge's (LLMNPC_Link.dress / .undress).

require "ISUI/ISPanel"
require "ISUI/ISUI3DModel"

LLMNPC_Equip = ISPanel:derive("LLMNPC_Equip")

local TM = getTextManager()
local FS = TM:getFontHeight(UIFont.Small)
local FM = TM:getFontHeight(UIFont.Medium)
local PAD = 18
local BUTTON = 36
local ICON = 34
-- Columns sized to the player's font (large fonts cut "Back and shoulders" and the layer names short).
local LIST_W = math.max(240, TM:MeasureStringX(UIFont.Small, LLMNPC_T("Back and shoulders")) + ICON + 40)
local FIG_W = math.max(270, FS * 9)
local LAYER_W = math.max(300, TM:MeasureStringX(UIFont.Small, "Military Shirt - Olive")
    + TM:MeasureStringX(UIFont.Small, LLMNPC_T("Take off")) + ICON + 70)
local W = PAD + LIST_W + 12 + FIG_W + 12 + LAYER_W + PAD
local TOP = 18 + FM + 8 + FS + 18
local ROW = math.max(46, FS * 2 + 12)

local function link() return LLMNPC_Link end
local C = LLMNPC_Chat

-- The parts of her body, top to bottom, and the game's body locations each holds (lower case, no "_").
-- Anything else worn (a mod's own locations) shows under Other.
local PARTS = {
    { "hands_held", "In her hands", {} },
    { "head", "Head", { "hat", "fullhat", "fullsuithead", "fullsuitheadscba" } },
    { "face", "Face", { "mask", "maskeyes", "maskfull", "eyes", "lefteye", "righteye", "scba", "scbanotank", "nose",
        "ears", "eartop", "makeupfullface", "makeupeyes", "makeupeyesshadow", "makeuplips" } },
    { "neck", "Neck", { "neck", "necktexture", "necklace", "necklacelong", "scarf", "gorget" } },
    { "torso", "Torso", { "underweartop", "tanktop", "tshirt", "shortsleeveshirt", "shirt", "torso1", "torso1legs1",
        "sweater", "sweaterhat", "jersey", "dress", "longdress", "vesttexture", "bodycostume", "jacket", "jacketdown",
        "jacketbulky", "jackethat", "jackethatbulky", "jacketsuit", "fullsuit", "boilersuit", "fulltop", "bathrobe",
        "fullrobe", "torsoextra", "torsoextravest", "torsoextravestbullet", "cuirass" } },
    { "back", "Back and shoulders", { "back", "satchel", "webbing", "ammostrap", "shoulderholster", "sportshoulderpad",
        "sportshoulderpadontop", "shoulderpadleft", "shoulderpadright", "tail" } },
    { "arms", "Arms and hands", { "hands", "handsleft", "handsright", "leftwrist", "rightwrist", "leftarm", "rightarm",
        "forearmleft", "forearmright", "elbowleft", "elbowright", "leftmiddlefinger", "rightmiddlefinger",
        "leftringfinger", "rightringfinger" } },
    { "waist", "Waist", { "belt", "beltextra", "fannypackfront", "fannypackback", "codpiece", "bellybutton" } },
    { "legs", "Legs", { "underwear", "underwearbottom", "underwearextra1", "underwearextra2", "legs1", "legs5", "pants",
        "pantsskinny", "pantsextra", "shortpants", "shortsshort", "skirt", "longskirt", "thighleft", "thighright",
        "kneeleft", "kneeright" } },
    { "feet", "Feet", { "socks", "shoes", "calfleft", "calfright", "calflefttexture", "calfrighttexture", "gaiterleft",
        "gaiterright", "ankleholster" } },
    { "other", "Other", {} },
}
-- Worn by the game for wounds, not clothes: never listed.
local NOT_CLOTHES = { bandage = true, wound = true, zeddmg = true }

local PART_OF = {}
for _, part in ipairs(PARTS) do
    for _, loc in ipairs(part[3]) do PART_OF[loc] = part[1] end
end

local function norm(loc)
    local s = string.lower(tostring(loc or ""))
    s = s:gsub("^.*:", ""):gsub("[^a-z0-9]", "")
    return s
end

-- "base:short_sleeve_shirt" or "ShortSleeveShirt" -> "short sleeve shirt"
local function pretty(loc)
    local s = tostring(loc or ""):gsub("^.*:", ""):gsub("_", " ")
    s = s:gsub("(%l)(%u)", "%1 %2")
    return LLMNPC_T(string.lower(s))
end

-- What she wears and holds, by part: each a list of { item, where, order }, the outermost first.
local function collect(body)
    local parts = {}
    for _, part in ipairs(PARTS) do parts[part[1]] = {} end
    if not body then return parts end
    local primary, secondary = body:getPrimaryHandItem(), body:getSecondaryHandItem()
    if primary then
        parts.hands_held[#parts.hands_held + 1] = { item = primary,
            where = secondary == primary and LLMNPC_T("both hands") or LLMNPC_T("main hand"), order = 2 }
    end
    if secondary and secondary ~= primary then
        parts.hands_held[#parts.hands_held + 1] = { item = secondary, where = LLMNPC_T("other hand"), order = 1 }
    end
    local worn = body:getWornItems()
    if not worn then return parts end
    local group = nil
    pcall(function() group = worn:getBodyLocationGroup() end)
    for i = 0, worn:size() - 1 do
        local entry = worn:get(i)
        local item, loc = entry:getItem(), entry:getLocation()
        local key = norm(loc)
        if item and not NOT_CLOTHES[key] then
            local order = i
            if group then pcall(function() order = group:indexOf(loc) end) end
            local list = parts[PART_OF[key] or "other"]
            list[#list + 1] = { item = item, where = pretty(loc), order = tonumber(order) or i }
        end
    end
    for _, list in pairs(parts) do
        table.sort(list, function(a, b) return a.order > b.order end)
    end
    return parts
end

-- What she carries (her bags too) that could go on each part, by part: the game says where each thing is worn
-- (its body location), a weapon goes in her hands (2026-12-22: "automatically detect which items fit in which
-- slot. So we can equip her stuff there, not just take off"). Not what she wears or holds already.
local function fitting(body)
    local fits = {}
    for _, part in ipairs(PARTS) do fits[part[1]] = {} end
    if not (body and LLMNPC_Items and LLMNPC_Items.wearPlace) then return fits end
    local worn = body:getWornItems()
    local function look(container, depth)
        local items = container:getItems()
        for i = 0, items:size() - 1 do
            local item = items:get(i)
            local on = body:getPrimaryHandItem() == item or body:getSecondaryHandItem() == item or (worn and worn:contains(item))
            if not on then
                local ok, place = pcall(LLMNPC_Items.wearPlace, item)
                if ok and place then
                    local id = place == "hands" and "hands_held" or (PART_OF[norm(place)] or "other")
                    if not NOT_CLOTHES[norm(place)] then
                        fits[id][#fits[id] + 1] = { item = item, where = place == "hands" and "weapon" or pretty(place) }
                    end
                end
            end
            if depth < 3 and instanceof(item, "InventoryContainer") then look(item:getInventory(), depth + 1) end
        end
    end
    pcall(look, body:getInventory(), 0)
    for _, list in pairs(fits) do
        table.sort(list, function(a, b) return a.item:getDisplayName() < b.item:getDisplayName() end)
    end
    return fits
end

function LLMNPC_Equip:onMouseWheel(del)
    self.scroll = math.max(0, (self.scroll or 0) + (del > 0 and 1 or -1))
    return true
end

function LLMNPC_Equip:new(x, y)
    local h = TOP + #PARTS * (ROW + 4) + 56
    local o = ISPanel.new(self, x, y, W, h)
    o.background = false
    o.hits = {}
    o.part = "torso"
    o.moveWithMouse = false
    return o
end

for _, name in ipairs({ "box", "disc", "icon", "text", "mouseIn", "hit", "iconButton" }) do
    LLMNPC_Equip[name] = function(self, ...) return C[name](self, ...) end
end

local function figureBox(panel)
    return PAD + LIST_W + 12, TOP, FIG_W, panel.height - TOP - 56
end

function LLMNPC_Equip:createChildren()
    ISPanel.createChildren(self)
    local x, y, w, h = figureBox(self)
    local figure = ISUI3DModel:new(x, y, w, h)
    figure:initialise()
    figure:instantiate()
    self:addChild(figure)
    pcall(function() figure:setState("idle") end)
    pcall(function() figure:setDirection(IsoDirections.S) end)
    pcall(function() figure:setIsometric(false) end)
    pcall(function() figure:setDoRandomExtAnimations(false) end)
    figure:setAnimateWhilePaused(true)
    -- A drop on her figure is a drop on the window (the figure takes the mouse for turning her).
    local panel = self
    local up = figure.onMouseUp
    figure.onMouseUp = function(f, mx, my)
        if ISMouseDrag.dragging then return panel:dropDragged() end
        if up then return up(f, mx, my) end
    end
    self.figure = figure
end

-- What she wears and holds, as one string: the figure takes her body again when it changes (it did not
-- show a jacket put on her through this window).
local function outfitKey(body)
    local parts = {}
    pcall(function()
        local worn = body:getWornItems()
        for i = 0, worn:size() - 1 do parts[#parts + 1] = tostring(worn:get(i):getItem():getID()) end
        local a, b = body:getPrimaryHandItem(), body:getSecondaryHandItem()
        parts[#parts + 1] = a and tostring(a:getID()) or "-"
        parts[#parts + 1] = b and tostring(b:getID()) or "-"
    end)
    return table.concat(parts, ",")
end

-- The figure follows her body (a new body after a reload or respawn), hidden while she is not here.
function LLMNPC_Equip:updateFigure(body)
    local figure = self.figure
    if not figure then return end
    local hair = nil
    if body then pcall(function() hair = body:getHumanVisual():getHairModel() end) end
    local outfit = body and outfitKey(body) or ""
    if body ~= self.figureBody or hair ~= self.figureHair or outfit ~= self.figureOutfit then
        self.figureBody, self.figureHair, self.figureOutfit = body, hair, outfit
        if body then pcall(function()
            figure:setCharacter(nil)
            figure:setCharacter(body)
        end) end
    end
    figure:setVisible(body ~= nil)
end

function LLMNPC_Equip:say(text)
    self.note, self.noteUntil = text, getTimestampMs() + 4000
end

-- Things dragged from his inventory: each put on her, or why not.
function LLMNPC_Equip:dropDragged()
    local dragged = ISMouseDrag.dragging
    ISMouseDrag.dragging = nil
    ISMouseDrag.draggingFocus = nil
    if not dragged or not (link() and link().dress) then return true end
    local items = ISInventoryPane.getActualItems(dragged)
    local put, last = 0, nil
    for _, item in ipairs(items) do
        local ok, why = link().dress(item)
        if ok then put = put + 1 elseif why then last = why end
        if not ok and link().mayDress and not link().mayDress() then break end   -- too far, or she won't have it
    end
    if last then self:say(last) elseif put > 0 then self:say(LLMNPC_T("Done.")) end
    return true
end

function LLMNPC_Equip:hitAt(x, y)
    for i = #self.hits, 1, -1 do
        local h = self.hits[i]
        if x >= h.x and x < h.x + h.w and y >= h.y and y < h.y + h.h then return h end
    end
    return nil
end

function LLMNPC_Equip:onMouseDown(x, y)
    local h = self:hitAt(x, y)
    if h then
        self.pressed = h
        return true
    end
    self.dragging = true
    self.grabX, self.grabY = getMouseX() - self:getAbsoluteX(), getMouseY() - self:getAbsoluteY()
    return true
end

function LLMNPC_Equip:onMouseMove()
    if self.dragging then
        self:setX(getMouseX() - self.grabX)
        self:setY(getMouseY() - self.grabY)
    end
end

function LLMNPC_Equip:onMouseMoveOutside()
    self:onMouseMove()
end

function LLMNPC_Equip:onMouseUp(x, y)
    if ISMouseDrag.dragging then return self:dropDragged() end
    if self.dragging then
        self.dragging = false
        return true
    end
    local h, p = self:hitAt(x, y), self.pressed
    if h and p and h.x == p.x and h.y == p.y then h.action() end
    self.pressed = nil
    return true
end

function LLMNPC_Equip:onMouseUpOutside()
    self.dragging = false
    self.pressed = nil
end

-- An item's icon, in its colour when the game tints it (a dyed shirt, a coloured bag).
function LLMNPC_Equip:itemIcon(item, x, y, size)
    local tex = item and item:getTex()
    if not tex then return end
    local r, g, b = 1, 1, 1
    pcall(function()
        if item:getVisual() and item:getClothingItem() and item:getClothingItem():getAllowRandomTint() then
            local tint = item:getVisual():getTint(item:getClothingItem())
            r, g, b = tint:getRedFloat(), tint:getGreenFloat(), tint:getBlueFloat()
        end
    end)
    self:drawTextureScaledAspect(tex, x, y, size, size, 1, r, g, b)
end

function LLMNPC_Equip:pill(label, x, y, c, action, enabled)
    local w = TM:MeasureStringX(UIFont.Small, label) + 24
    local h = FS + 12
    local over = enabled and self:mouseIn(x - w, y, w, h)
    self:box("pill", x - w, y, w, h, over and c.accent or c.button)
    local tc = over and c.dark or (enabled and c.text or c.muted)
    self:drawTextCentre(label, x - w / 2, y + 6, tc[1], tc[2], tc[3], 1, UIFont.Small)
    if enabled then self:hit(x - w, y, w, h, action) end
end

local function fitText(text, width)
    return C.fitText and C.fitText(text, width) or text
end

function LLMNPC_Equip:prerender()
    self.hits = {}
    local c = C.NEAR
    local body = link() and link().npc and link().npc() or nil
    if body and body:isDead() then body = nil end
    self:box("round18", 0, 0, self.width, self.height, c.card, 0.97)
    local dropping = ISMouseDrag.dragging ~= nil and self:isMouseOver()
    self:box("round18_line", 0, 0, self.width, self.height, dropping and c.accent or c.border)
    self:iconButton(self.width - 10 - BUTTON, 10, BUTTON, "close", false, c, function() LLMNPC_Equip.close() end)
    local name = link() and link().name and link().name() or LLMNPC_T("Survivor")
    self:text(LLMNPC_T("%1's equipment", name), PAD, 18, c.her, UIFont.Medium)
    local may, why = false, nil
    if link() and link().mayDress then may, why = link().mayDress() end
    local status = may and LLMNPC_T("Put on what she carries from the list on the right, or drag something of yours onto this window.")
        or (why or "")
    if self.note and getTimestampMs() < (self.noteUntil or 0) then status = self.note end
    self:drawTextZoomed(fitText(status, (self.width - PAD * 2 - BUTTON - 10) / 0.85), PAD, 18 + FM + 8, 0.85,
        c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
    self:updateFigure(body)
    local fx, fy, fw, fh = figureBox(self)
    self:box("round12", fx, fy, fw, fh, c.area)
    if not body then
        self:text(LLMNPC_T("She is not here."), PAD, TOP, c.muted)
        return
    end
    local parts = collect(body)
    local fits = fitting(body)
    -- The parts of her body, each with its outermost thing and how many layers.
    local y = TOP
    for _, part in ipairs(PARTS) do
        local id, label = part[1], LLMNPC_T(part[2])
        local list = parts[id]
        if id ~= "other" or #list > 0 then
            local on = self.part == id
            local over = self:mouseIn(PAD, y, LIST_W, ROW)
            self:box("round12", PAD, y, LIST_W, ROW, on and c.buttonOn or (over and c.button or c.area))
            self:box("round6", PAD + 6, y + (ROW - ICON - 4) / 2, ICON + 4, ICON + 4, c.input)
            if list[1] then self:itemIcon(list[1].item, PAD + 8, y + (ROW - ICON) / 2, ICON) end
            local tx = PAD + ICON + 18
            self:text(label, tx, y + 6, on and c.accent or c.text)
            local sub = #list == 0 and LLMNPC_T("nothing") or (#list == 1 and list[1].item:getDisplayName()
                or (list[1].item:getDisplayName() .. " +" .. (#list - 1)))
            self:drawTextZoomed(fitText(sub, (LIST_W - ICON - 26) / 0.85), tx, y + 8 + FS, 0.85,
                c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
            -- A small mark: she carries something that could go here.
            if #fits[id] > 0 then
                local n = tostring(#fits[id])
                local nw = TM:MeasureStringX(UIFont.Small, n) * 0.85 + 14
                self:box("pill", PAD + LIST_W - nw - 8, y + 6, nw, FS + 2, on and c.card or c.button)
                self:drawTextZoomed(n, PAD + LIST_W - nw - 1, y + 7, 0.85, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
            end
            self:hit(PAD, y, LIST_W, ROW, function() self.part = id; self.scroll = 0 end)
            y = y + ROW + 4
        end
    end
    -- The chosen part's layers, the outermost first, each with its button.
    local lx = fx + fw + 12
    local list = parts[self.part] or {}
    local title = ""
    for _, part in ipairs(PARTS) do if part[1] == self.part then title = LLMNPC_T(part[2]) end end
    self:box("round12", lx, TOP, LAYER_W, self.height - TOP - 56, c.area)
    self:text(title, lx + 12, TOP + 10, c.accent)
    local count = #list == 0 and LLMNPC_T("nothing here") or (#list == 1 and LLMNPC_T("1 thing") or LLMNPC_T("%1 layers, the outermost first", #list))
    if self.part == "hands_held" and #list > 0 then count = #list == 1 and LLMNPC_T("1 thing") or LLMNPC_T("2 things") end
    self:drawTextZoomed(count, lx + 12, TOP + 12 + FS, 0.85, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
    -- One list, scrolled by the wheel: what is on this part, then what she carries that could go on it.
    local held = self.part == "hands_held"
    local rows = {}
    for _, layer in ipairs(list) do
        rows[#rows + 1] = { layer = layer, button = held and LLMNPC_T("Put away") or LLMNPC_T("Take off"), off = true }
    end
    local spare = fits[self.part] or {}
    if #spare > 0 then rows[#rows + 1] = { header = held and LLMNPC_T("She carries, to hold") or LLMNPC_T("She carries, fits here") } end
    for _, layer in ipairs(spare) do
        rows[#rows + 1] = { layer = layer, button = held and LLMNPC_T("Hold") or LLMNPC_T("Put on") }
    end
    local ry = TOP + 20 + FS * 2
    local bottom = self.height - 60
    local room = math.max(1, math.floor((bottom - ry) / (ROW + 4)))
    self.scroll = math.max(0, math.min(self.scroll or 0, math.max(0, #rows - room)))
    for i = 1 + self.scroll, #rows do
        local row = rows[i]
        if row.header then
            if ry + FS + 10 > bottom then break end
            self:drawTextZoomed(row.header, lx + 12, ry + 6, 0.85, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
            ry = ry + FS + 12
        else
            if ry + ROW > bottom then break end
            local layer, item = row.layer, row.layer.item
            local bw = TM:MeasureStringX(UIFont.Small, row.button) + 24
            self:box("round12", lx + 6, ry, LAYER_W - 12, ROW, row.off and c.card or c.input)
            self:itemIcon(item, lx + 12, ry + (ROW - ICON) / 2, ICON)
            local tx = lx + ICON + 20
            local textW = LAYER_W - ICON - 20 - bw - 24
            self:text(fitText(item:getDisplayName(), textW), tx, ry + 6, c.text)
            self:drawTextZoomed(fitText(layer.where, textW / 0.85), tx, ry + 8 + FS, 0.85, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
            local off = row.off
            self:pill(row.button, lx + LAYER_W - 14, ry + (ROW - FS - 12) / 2, c, function()
                local ok, whyNot
                if off then ok, whyNot = link().undress(item) else ok, whyNot = link().dress(item) end
                if not ok and whyNot then self:say(whyNot) end
            end, may)
            ry = ry + ROW + 4
        end
    end
    if #rows > room then
        self:drawTextZoomed((self.scroll + room < #rows) and LLMNPC_T("scroll for more") or LLMNPC_T("end of list"), lx + LAYER_W - 12
            - TM:MeasureStringX(UIFont.Small, LLMNPC_T("scroll for more")) * 0.85, TOP + 12 + FS, 0.85, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
    end
    local hint = LLMNPC_T("Everything she carries is under Inventory in her panel when she is beside you.")
    self:drawTextZoomed(fitText(hint, (self.width - PAD * 2) / 0.85), PAD, self.height - 36, 0.85,
        c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
end

function LLMNPC_Equip:render()
end

function LLMNPC_Equip.open()
    local panel = LLMNPC_Equip.instance
    if not panel then
        local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
        panel = LLMNPC_Equip:new(0, 0)
        panel:setX(math.max(0, math.floor((sw - panel.width) / 2)))
        panel:setY(math.max(0, math.floor((sh - panel.height) / 2)))
        panel:initialise()
        panel:addToUIManager()
        LLMNPC_Equip.instance = panel
    end
    panel:setVisible(true)
    panel:bringToTop()
    return panel
end

function LLMNPC_Equip.close()
    local panel = LLMNPC_Equip.instance
    if panel then
        panel:setVisible(false)
        panel:removeFromUIManager()
        LLMNPC_Equip.instance = nil
    end
end

function LLMNPC_Equip.toggle()
    if LLMNPC_Equip.instance then LLMNPC_Equip.close() else LLMNPC_Equip.open() end
end

-- Tests: what she carries that could go on each part ("torso: Sweater (sweater) | ...").
function LLMNPC_Equip.describeFits()
    local body = link() and link().npc and link().npc() or nil
    local fits = fitting(body)
    local out = {}
    for _, part in ipairs(PARTS) do
        local names = {}
        for _, layer in ipairs(fits[part[1]]) do names[#names + 1] = layer.item:getDisplayName() .. " (" .. layer.where .. ")" end
        if #names > 0 then out[#out + 1] = part[1] .. ": " .. table.concat(names, " | ") end
    end
    return table.concat(out, "; ")
end

-- Tests: what the window lists, part by part ("torso: Jacket | T-shirt").
function LLMNPC_Equip.describe()
    local body = link() and link().npc and link().npc() or nil
    local parts = collect(body)
    local out = {}
    for _, part in ipairs(PARTS) do
        local names = {}
        for _, layer in ipairs(parts[part[1]]) do names[#names + 1] = layer.item:getDisplayName() .. " (" .. layer.where .. ")" end
        if #names > 0 then out[#out + 1] = part[1] .. ": " .. table.concat(names, " | ") end
    end
    return table.concat(out, "; ")
end
