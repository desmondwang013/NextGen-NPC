-- Home as a property, not a box (2026-12-10). Her brain keeps HOME (Anchors.java) and writes it out for this side
-- as llmnpc/home.txt: the house first, then its pieces, one box a line. The pieces are:
--   yard   the ground round the house out to its fences (found here, when he says "this is home"; gates count as open)
--   drawn  ground he marked himself with the drawing tool below (a pen or field far out, or a base the game does not
--          count as a building)
--   zone   the animal zones he marked (the game's own) that touch home
-- Home is shown on his map, and her animal care at home covers all of it (LLMNPC_Work).
--
-- State for her brain (LLMNPC_Bridge): player_yard, home_edit, home_zones.

LLMNPC_Home = LLMNPC_Home or {}
local H = LLMNPC_Home

H.FILE = "llmnpc/home.txt"
H.YARD_REACH = 40      -- how far past the house a yard may run; further than that it is open ground, not a yard
H.OPEN_REACH = 15      -- a yard open to the street on one side: its fenced ground, but no further than this
H.MAX_DRAW = 60        -- the biggest box he can draw at once
H.MAX_CELLS = 20000
H.parts = {}
H.edit = ""

local readAt = 0

-- HOME as her brain last wrote it, for this save; {} when there is none.
function H.list()
    local now = getTimestampMs()
    if now - readAt < 2000 then return H.parts end
    readAt = now
    local parts = {}
    local reader = getFileReader(H.FILE, false)
    if reader then
        local first = reader:readLine()
        if first == tostring(getWorld():getWorld()) then
            local line = reader:readLine()
            while line do
                local f = {}
                for w in string.gmatch(line, "%S+") do f[#f + 1] = w end
                if #f >= 6 then
                    parts[#parts + 1] = { x1 = tonumber(f[1]), y1 = tonumber(f[2]), x2 = tonumber(f[3]), y2 = tonumber(f[4]),
                        z = tonumber(f[5]), from = f[6] }
                end
                line = reader:readLine()
            end
        end
        reader:close()
    end
    H.parts = parts
    return parts
end

local function inPart(p, x, y, z)
    return x >= p.x1 and x < p.x2 and y >= p.y1 and y < p.y2 and (p.from == "house" or math.floor(z) == p.z)
end

function H.contains(x, y, z, parts)
    for _, p in ipairs(parts or H.list()) do
        if inPart(p, x, y, z) then return true end
    end
    return false
end

-- The house of home (a part he called home inside a building), or nil.
function H.building()
    for _, p in ipairs(H.list()) do
        if p.from == "house" then
            for x = p.x1, p.x2 - 1 do
                for y = p.y1, p.y2 - 1 do
                    local sq = getCell():getGridSquare(x, y, p.z)
                    local b = sq and sq:getBuilding()
                    if b then return b end
                end
            end
        end
    end
    return nil
end

-- Home, when this character stands in it (her jobs there then look over all of it); nil otherwise.
function H.at(character)
    local parts = H.list()
    if #parts == 0 or not character then return nil end
    if H.contains(character:getX(), character:getY(), character:getZ(), parts) then return parts end
    return nil
end

-- ---------------------------------------------------------------- the yard, by its fences

local function key(x, y) return x * 100000 + y end

-- Boxes ("x1:y1:x2:y2:0;...") covering these squares: runs along each row, stacked where they line up.
local function boxes(cells)
    local rows, ys = {}, {}
    for k, _ in pairs(cells) do
        local x, y = math.floor(k / 100000), k % 100000
        if not rows[y] then rows[y] = {}; ys[#ys + 1] = y end
        table.insert(rows[y], x)
    end
    table.sort(ys)
    local open, out = {}, {}
    local function close(span)
        out[#out + 1] = string.format("%d:%d:%d:%d:0", span.x1, span.y1, span.x2 + 1, span.y2 + 1)
    end
    for _, y in ipairs(ys) do
        local xs = rows[y]
        table.sort(xs)
        local runs, i = {}, 1
        while i <= #xs do
            local j = i
            while j < #xs and xs[j + 1] == xs[j] + 1 do j = j + 1 end
            runs[#runs + 1] = { xs[i], xs[j] }
            i = j + 1
        end
        local nextOpen = {}
        for _, r in ipairs(runs) do
            local id = r[1] .. ":" .. r[2]
            local span = open[id]
            if span and span.y2 == y - 1 then
                span.y2 = y
            else
                if span then close(span) end
                span = { x1 = r[1], x2 = r[2], y1 = y, y2 = y }
            end
            nextOpen[id] = span
            open[id] = nil
        end
        for _, span in pairs(open) do close(span) end
        open = nextOpen
    end
    for _, span in pairs(open) do close(span) end
    table.sort(out)       -- the same yard reads the same each time
    return table.concat(out, ";")
end

-- The outdoor ground reachable from these squares without crossing a wall or fence (a door or gate is open), within
-- the limit box; nil when it runs out to the limit or into unloaded ground: then it is not a closed yard. Open: the
-- limit is just where it stops (a front yard open to the street, its back yard fenced).
local function flood(seeds, lx1, ly1, lx2, ly2, house, open)
    local cell = getCell()
    local seen, queue, head, count = {}, {}, 1, 0
    for _, sq in ipairs(seeds) do
        local k = key(sq:getX(), sq:getY())
        if not seen[k] then seen[k] = true; queue[#queue + 1] = sq; count = count + 1 end
    end
    local dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }
    while head <= #queue do
        local sq = queue[head]
        head = head + 1
        for _, d in ipairs(dirs) do
            local nx, ny = sq:getX() + d[1], sq:getY() + d[2]
            local k = key(nx, ny)
            if not seen[k] and not (house and nx >= house[1] and nx < house[3] and ny >= house[2] and ny < house[4]) then
                local n = cell:getGridSquare(nx, ny, 0)
                local through = n and (not sq:isBlockedTo(n) or sq:getDoorTo(n) ~= nil)
                local beyond = nx < lx1 or ny < ly1 or nx >= lx2 or ny >= ly2
                if through and not n:getBuilding() and beyond then
                    if not open then return nil end
                elseif through and not n:getBuilding() then
                    seen[k] = true
                    count = count + 1
                    if count > H.MAX_CELLS then return nil end
                    queue[#queue + 1] = n
                elseif through == nil and not open then
                    return nil            -- unloaded ground next to it: cannot tell where it ends
                end
            end
        end
    end
    return seen
end

local function yardNow(player)
    local square = player:getCurrentSquare()
    if not square then return "" end
    local def = square:getBuildingDef()
    local cell = getCell()
    if def then
        local hx1, hy1, hx2, hy2 = def:getX(), def:getY(), def:getX2(), def:getY2()
        local seeds = {}
        for x = hx1 - 1, hx2 do
            for _, y in ipairs({ hy1 - 1, hy2 }) do
                local sq = cell:getGridSquare(x, y, 0)
                if sq and not sq:getBuilding() then seeds[#seeds + 1] = sq end
            end
        end
        for y = hy1, hy2 - 1 do
            for _, x in ipairs({ hx1 - 1, hx2 }) do
                local sq = cell:getGridSquare(x, y, 0)
                if sq and not sq:getBuilding() then seeds[#seeds + 1] = sq end
            end
        end
        local cells = flood(seeds, hx1 - H.YARD_REACH, hy1 - H.YARD_REACH, hx2 + H.YARD_REACH, hy2 + H.YARD_REACH,
            { hx1, hy1, hx2, hy2 })
        if cells then return boxes(cells) end
        -- not fenced all round: the ground round the house, out to its fences where it has them
        cells = flood(seeds, hx1 - H.OPEN_REACH, hy1 - H.OPEN_REACH, hx2 + H.OPEN_REACH, hy2 + H.OPEN_REACH,
            { hx1, hy1, hx2, hy2 }, true)
        return cells and boxes(cells) or ""
    end
    -- Outdoors: inside a fenced compound (a base he built, which the game may not count as a building), its ground.
    if square:getZ() ~= 0 then return "" end
    local x, y = square:getX(), square:getY()
    local cells = flood({ square }, x - H.YARD_REACH, y - H.YARD_REACH, x + H.YARD_REACH, y + H.YARD_REACH, nil)
    return cells and boxes(cells) or ""
end

local yard = { key = nil, value = "", at = 0 }

-- The yard round where he stands, for when he says "this is home" (recounted at most every 30 s, or when he moves on).
function H.yardState(player)
    if not player then return "" end
    local square = player:getCurrentSquare()
    local def = square and square:getBuildingDef()
    local k = def and (def:getX() .. ":" .. def:getY()) or (square and (math.floor(square:getX() / 8) .. "/" .. math.floor(square:getY() / 8)) or "")
    local now = getTimestampMs()
    if k ~= yard.key or now - yard.at > 30000 then
        local ok, value = pcall(yardNow, player)
        yard.key, yard.at, yard.value = k, now, ok and value or ""
        if not ok then print("[LLMNPC] home: yard search failed: " .. tostring(value)) end
    end
    return yard.value
end

-- ---------------------------------------------------------------- his animal zones that touch home

local zonesAt, zonesValue = 0, ""

function H.zonesState()
    local now = getTimestampMs()
    if now - zonesAt < 5000 then return zonesValue end
    zonesAt = now
    local parts = H.list()
    local out = {}
    if #parts > 0 and DesignationZoneAnimal then
        local ok = pcall(function()
            local zones = DesignationZoneAnimal.getAllZones()
            for i = 0, zones:size() - 1 do
                local z = zones:get(i)
                local x1, y1, x2, y2, zz = z:getX(), z:getY(), z:getX() + z:getW(), z:getY() + z:getH(), z:getZ()
                local touches = false
                for _, p in ipairs(parts) do
                    if p.from ~= "zone" and x1 <= p.x2 + 2 and x2 >= p.x1 - 2 and y1 <= p.y2 + 2 and y2 >= p.y1 - 2 then touches = true end
                end
                if touches then out[#out + 1] = string.format("%d:%d:%d:%d:%d", x1, y1, x2, y2, zz) end
            end
        end)
        if not ok then out = {} end
    end
    table.sort(out)
    zonesValue = table.concat(out, ";")
    return zonesValue
end

-- ---------------------------------------------------------------- his edits, one at a time to her brain

local queue = {}
local sentAt = 0

local function send(op, what)
    local md = ModData.getOrCreate("LLMNPC")
    md.homeEditN = (md.homeEditN or 0) + 1
    queue[#queue + 1] = md.homeEditN .. "|" .. op .. "|" .. what
end

function H.tick()
    if #queue == 0 then return end
    local now = getTimestampMs()
    if now - sentAt < 1500 then return end
    sentAt = now
    H.edit = table.remove(queue, 1)
    readAt = 0
end

-- ---------------------------------------------------------------- the drawing tool

H.Tool = ISPanel:derive("LLMNPC_HomeTool")
local Tool = H.Tool
local FONT = getTextManager():getFontHeight(UIFont.Small)

function Tool:new(player, mode)
    local w, h = 420, FONT * 3 + 44
    local o = ISPanel.new(self, getCore():getScreenWidth() / 2 - w / 2, 60, w, h)
    o.player = player
    o.playerNum = player:getPlayerNum()
    o.mode = mode
    o.backgroundColor = { r = 0, g = 0, b = 0, a = 0.8 }
    o.borderColor = { r = 0.4, g = 0.8, b = 0.4, a = 1 }
    o.moveWithMouse = true
    return o
end

function Tool:initialise()
    ISPanel.initialise(self)
    local done = ISButton:new(self.width - 90, self.height - FONT - 12, 80, FONT + 6, LLMNPC_T("Done"), self, Tool.close)
    done:initialise()
    self:addChild(done)
end

function Tool:close()
    self.startX = nil
    ISWorldObjectContextMenu.disableWorldMenu = false
    self:setVisible(false)
    self:removeFromUIManager()
    H.tool = nil
end

function Tool:pick(screenX, screenY)
    local z = self.player:getZ()
    local x = math.floor(screenToIsoX(self.playerNum, screenX, screenY, z))
    local y = math.floor(screenToIsoY(self.playerNum, screenX, screenY, z))
    return x, y, math.floor(z)
end

function Tool:onMouseDownOutside(x, y)
    local wx, wy, wz = self:pick(getMouseX(), getMouseY())
    if self.mode == "remove" then
        send("remove", string.format("%d:%d:%d", wx, wy, wz))
        return
    end
    self.startX, self.startY, self.endX, self.endY, self.z = wx, wy, wx, wy, wz
    ISWorldObjectContextMenu.disableWorldMenu = true
end

-- Right-click while dragging drops the box (2026-12-10); the world menu stays off until the button is up.
function Tool:cancelDraw()
    if not self.startX then return end
    self.startX = nil
    self.cancelled = true
end

function Tool:onRightMouseDownOutside()
    self:cancelDraw()
end

function Tool:onMouseMoveOutside()
    if not self.startX then return end
    self.endX, self.endY = self:pick(getMouseX(), getMouseY())
end

function Tool:box()
    local x1, x2 = math.min(self.startX, self.endX), math.max(self.startX, self.endX)
    local y1, y2 = math.min(self.startY, self.endY), math.max(self.startY, self.endY)
    return x1, y1, x2 + 1, y2 + 1
end

function Tool:onMouseUpOutside()
    if self.cancelled then
        self.cancelled = nil
        ISWorldObjectContextMenu.disableWorldMenu = false
        return
    end
    if not self.startX then return end
    local x1, y1, x2, y2 = self:box()
    if x2 - x1 <= H.MAX_DRAW and y2 - y1 <= H.MAX_DRAW then
        send("add", string.format("%d:%d:%d:%d:%d", x1, y1, x2, y2, self.z))
        -- shown at once, before her brain writes it back
        table.insert(H.parts, { x1 = x1, y1 = y1, x2 = x2, y2 = y2, z = self.z, from = "drawn" })
        readAt = getTimestampMs() + 2000
    end
    self.startX = nil
    ISWorldObjectContextMenu.disableWorldMenu = false
end

function Tool:prerender()
    ISPanel.prerender(self)
    if self.startX and isMouseButtonDown(1) then self:cancelDraw() end
    if self.cancelled and not isMouseButtonDown(0) and not isMouseButtonDown(1) then
        self.cancelled = nil
        ISWorldObjectContextMenu.disableWorldMenu = false
    end
    local title = self.mode == "remove" and LLMNPC_T("Unmark home") or LLMNPC_T("Mark home")
    local how = self.mode == "remove" and LLMNPC_T("Click a part of home (green) to unmark it.")
        or (self.startX and LLMNPC_T("Let go to add it; right-click to cancel.")
            or LLMNPC_T("Drag on the ground to add it to home (up to %1 tiles a side).", H.MAX_DRAW))
    self:drawText(title, 10, 6, 1, 1, 1, 1, UIFont.Medium)
    self:drawText(how, 10, 10 + FONT + 6, 0.9, 0.9, 0.9, 1, UIFont.Small)
    local z = math.floor(self.player:getZ())
    for _, p in ipairs(H.list()) do
        if p.from == "house" or p.z == z then
            addAreaHighlightForPlayer(self.playerNum, p.x1, p.y1, p.x2, p.y2, z, 0.3, 0.9, 0.3, 0.35)
        end
    end
    if self.startX then
        local x1, y1, x2, y2 = self:box()
        local ok = x2 - x1 <= H.MAX_DRAW and y2 - y1 <= H.MAX_DRAW
        addAreaHighlightForPlayer(self.playerNum, x1, y1, x2, y2, self.z, ok and 0.3 or 1, ok and 0.6 or 0.1, ok and 1 or 0.1, 0.5)
        self:drawText((x2 - x1) .. " x " .. (y2 - y1), 10, 10 + FONT * 2 + 8, ok and 0.8 or 1, ok and 0.9 or 0.3, ok and 1 or 0.3, 1, UIFont.Small)
    else
        local wx, wy, wz = self:pick(getMouseX(), getMouseY())
        addAreaHighlightForPlayer(self.playerNum, wx, wy, wx + 1, wy + 1, wz, 1, 1, 1, 0.8)
    end
end

function H.openTool(player, mode)
    if H.tool then H.tool:close() end
    local t = Tool:new(player, mode)
    t:initialise()
    t:addToUIManager()
    H.tool = t
end

-- ---------------------------------------------------------------- his map

-- Whether the home area shows on his maps (2026-12-14: the green layer looked intrusive): a button on the
-- world map turns it on and off, kept with the save.
function H.shownOnMap()
    local data = ModData.getOrCreate("LLMNPC_UI")
    return data.homeOnMap ~= false
end

local function toggleHomeOnMap(button)
    local data = ModData.getOrCreate("LLMNPC_UI")
    data.homeOnMap = not H.shownOnMap()
    button:setTitle(LLMNPC_T(H.shownOnMap() and "Home area: shown" or "Home area: hidden"))
end

local function homeButton(map)
    if map.llmnpcHomeButton or not map.buttonPanel or #H.list() == 0 then return end
    local font = getTextManager():getFontHeight(UIFont.Small)
    local w = getTextManager():MeasureStringX(UIFont.Small, LLMNPC_T("Home area: hidden")) + 20
    local h = math.max(font + 8, map.buttonPanel:getHeight())
    local b = ISButton:new(map.buttonPanel:getX() - w - 10, map.buttonPanel:getY(), w, h,
        LLMNPC_T(H.shownOnMap() and "Home area: shown" or "Home area: hidden"), map, function(_, btn) toggleHomeOnMap(btn) end)
    b:initialise()
    b.anchorLeft, b.anchorRight, b.anchorTop, b.anchorBottom = false, true, false, true
    map:addChild(b)
    b.onclick = function(_, btn) toggleHomeOnMap(btn) end
    b.target = b
    map.llmnpcHomeButton = b
end

-- Her on his maps (2026-12-14: he lost track of her several times): a small dot with her name, on the world
-- map and on the minimap, once she is with him.
local function drawHer(map, small)
    if not (LLMNPC_Story and LLMNPC_Story.recruited and LLMNPC_Story.recruited()) then return end
    local n = LLMNPC_Link.npc()
    if not n or n:isDead() then return end
    local api = map.mapAPI
    local x, y = api:worldToUIX(n:getX(), n:getY()), api:worldToUIY(n:getX(), n:getY())
    if x < -10 or y < -10 or x > map:getWidth() + 10 or y > map:getHeight() + 10 then return end
    -- Not on top of his own dot (reported 2026-12-27: "the character marker dot disappears"): the game's dot for him
    -- is two pixels wide, and her square and name covered it whenever she stood beside him, which is most of the time.
    -- Drawn only once the two are apart on the map.
    local him = getSpecificPlayer(0)
    if him and not him:isDead() then
        local hx, hy = api:worldToUIX(him:getX(), him:getY()), api:worldToUIY(him:getX(), him:getY())
        local near = small and 10 or 28
        if math.abs(hx - x) < near and math.abs(hy - y) < near then return end
    end
    local r = small and 3 or 5
    map:drawRect(x - r - 1, y - r - 1, 2 * r + 2, 2 * r + 2, 1, 0.1, 0.1, 0.1)
    map:drawRect(x - r, y - r, 2 * r, 2 * r, 1, 0.95, 0.45, 0.6)
    if not small then map:drawTextCentre(LLMNPC_Link.name(), x, y - r - 16, 0.95, 0.45, 0.6, 1, UIFont.Small) end
end

-- Her marks on his map (2026-12-16: she knows where a place is and offers to mark it). Put in with the
-- game's own map symbols, so he can move or rub them out like his own; in her colour, with her name after the
-- label, so they stand apart from his. The game's map exists only once he has opened it: until then they wait in the
-- save.
local MARK_RGB = { 0.85, 0.2, 0.45 }
local function pendingMarks()
    local record = LLMNPC_Link.saved()
    record.mapMarks = record.mapMarks or {}
    return record.mapMarks
end

local function putMarks(map)
    local pending = pendingMarks()
    if #pending == 0 or not map or not map.mapAPI then return end
    local api = map.mapAPI:getSymbolsAPI()
    for _, m in ipairs(pending) do
        local star = api:addTexture("Star", m.x, m.y)
        star:setRGBA(MARK_RGB[1], MARK_RGB[2], MARK_RGB[3], 1.0)
        star:setAnchor(0.5, 0.5)
        star:setScale(ISMap.SCALE)
        local note = api:addUntranslatedText(m.label, api:getDefaultTextLayerID(), m.x + 6, m.y)
        note:setRGBA(MARK_RGB[1], MARK_RGB[2], MARK_RGB[3], 1.0)
        note:setAnchor(0.0, 0.5)
        note:setScale(ISMap.SCALE)
    end
    LLMNPC_Link.saved().mapMarks = {}
    if map.mapObj then pcall(function() map.mapObj:syncItemFields() end) end
end

function H.mark(x, y, label)
    local name = LLMNPC_Link.name()
    local text = (label ~= "" and (label:sub(1, 1):upper() .. label:sub(2)) or LLMNPC_T("Place")) .. " - " .. name
    local pending = pendingMarks()
    pending[#pending + 1] = { x = x, y = y, label = text }
    -- Shown on his map even where he has not been yet.
    pcall(function() WorldMapVisited.getInstance():setKnownInSquares(x - 40, y - 40, x + 40, y + 40) end)
    if ISWorldMap_instance then pcall(putMarks, ISWorldMap_instance) end
    LLMNPC_Link.log("map: marked " .. text .. " at " .. x .. "," .. y)
end

local function drawOnMap(map)
    pcall(homeButton, map)
    if map == ISWorldMap_instance then pcall(putMarks, map) end
    pcall(drawHer, map, false)
    local parts = H.list()
    if #parts == 0 or not H.shownOnMap() then return end
    local api = map.mapAPI
    local hx, hy = nil, nil
    for _, p in ipairs(parts) do
        local ax, ay = api:worldToUIX(p.x1, p.y1), api:worldToUIY(p.x1, p.y1)
        local bx, by = api:worldToUIX(p.x2, p.y1), api:worldToUIY(p.x2, p.y1)
        local cx, cy = api:worldToUIX(p.x2, p.y2), api:worldToUIY(p.x2, p.y2)
        local dx, dy = api:worldToUIX(p.x1, p.y2), api:worldToUIY(p.x1, p.y2)
        local house = p.from == "house"
        map:drawPolygon(nil, ax, ay, bx, by, cx, cy, dx, dy, 0.2, house and 0.75 or 0.85, 0.3, house and 0.45 or 0.25)
        if house or not hx then hx, hy = (ax + cx) / 2, (ay + cy) / 2 end
    end
    if hx then map:drawTextCentre(LLMNPC_T("Home"), hx, hy - 8, 0.1, 0.4, 0.1, 1, UIFont.Small) end
end

if ISWorldMap and not ISWorldMap.llmnpcHome then
    ISWorldMap.llmnpcHome = true
    local render = ISWorldMap.render
    function ISWorldMap:render()
        render(self)
        local ok, err = pcall(drawOnMap, self)
        if not ok and not H.mapWarned then
            H.mapWarned = true
            print("[LLMNPC] home: map drawing failed: " .. tostring(err))
        end
    end
end

if ISMiniMapInner and not ISMiniMapInner.llmnpcHer then
    ISMiniMapInner.llmnpcHer = true
    local render = ISMiniMapInner.render
    function ISMiniMapInner:render()
        if render then render(self) end
        pcall(drawHer, self, true)
    end
end

-- ---------------------------------------------------------------- her menu (the button in her bar, right-click Amy >)

require "LLMNPC_Chat"
LLMNPC_ChatMenu.add("home", function(context, player)
    if not (LLMNPC_Story and LLMNPC_Story.recruited and LLMNPC_Story.recruited()) then return end
    context:addOption(LLMNPC_T("Mark home area"), player, function(p) H.openTool(p, "add") end)
    if #H.list() > 0 then
        context:addOption(LLMNPC_T("Unmark home area"), player, function(p) H.openTool(p, "remove") end)
    end
end, 30)

if not H.hooked then
    H.hooked = true
    Events.OnTick.Add(function() H.tick() end)
end

-- For her body (Java): whether a square is in his home area (she never breaks a window of home while following him).
function LLMNPC_HomeAt(x, y, z)
    return H.contains(x, y, z) == true
end
