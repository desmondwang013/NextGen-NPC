-- Her viewer (2026-12-22: "a helper that can see her even she's away... render a smaller window (draggable)
-- with moderately lesser resolution"). A window with a live picture of her, wherever she is: the game draws one
-- more view of the world, for her slot, at half the screen's size each way (NpcView in the jar), and this window
-- draws it as its inside. Needs her own loaded area (the "keeps living when you are far away" option) and one person at the
-- computer. Core: any companion of the framework; no character is named here.

require "ISUI/ISCollapsableWindow"

LLMNPC_View = LLMNPC_View or {}

local WIDTH = 640           -- the picture's width in the window when first opened
local MIN_WIDTH = 320

local Window = ISCollapsableWindow:derive("LLMNPC_ViewWindow")

local function body()
    return LLMNPC_Link and LLMNPC_Link.npc and LLMNPC_Link.npc() or nil
end

-- The picture has the screen's shape: the height follows the width.
local function pictureHeight(width)
    local core = getCore()
    return math.floor(width * core:getScreenHeight() / core:getScreenWidth())
end

function Window:new(x, y, width)
    local o = ISCollapsableWindow.new(self, x, y, width + 2, 100)
    o.resizable = true
    o.minimumWidth = MIN_WIDTH
    o.backgroundColor = { r = 0, g = 0, b = 0, a = 1 }
    o.borderColor = { r = 0.4, g = 0.4, b = 0.4, a = 1 }
    o.pictureWidth = width
    return o
end

function Window:createChildren()
    ISCollapsableWindow.createChildren(self)
    self:setHeight(self:titleBarHeight() + pictureHeight(self.pictureWidth) + self:resizeWidgetHeight())
end

function Window:prerender()
    -- Its height follows its width, so the picture keeps the screen's shape whatever he drags.
    local top, bottom = self:titleBarHeight(), self:resizeWidgetHeight()
    local wanted = top + pictureHeight(self.width - 2) + bottom
    if math.abs(self.height - wanted) > 1 then self:setHeight(wanted) end
    ISCollapsableWindow.prerender(self)
    local npc = body()
    if npc and not self.isCollapsed then
        npc:viewRect(self:getAbsoluteX() + 1, self:getAbsoluteY() + top, self.width - 2, self.height - top - bottom)
    elseif npc then
        npc:viewRect(0, 0, 0, 0)        -- folded: no picture is drawn
    end
end

function Window:render()
    ISCollapsableWindow.render(self)
    local npc = body()
    local note = nil
    if not npc or npc:isDead() then
        note = LLMNPC_T("No one to show.")
    elseif self.failed then
        note = LLMNPC_T(self.failed)
    elseif npc:getCurrentSquare() == nil then
        note = LLMNPC_T("The ground under her is not loaded.")
    end
    if npc and not note and not self.isCollapsed then
        local top = self:titleBarHeight()
        npc:viewDraw(self:getAbsoluteX() + 1, self:getAbsoluteY() + top, self.width - 2, self.height - top - self:resizeWidgetHeight())
    elseif note and not self.isCollapsed then
        local top = self:titleBarHeight()
        self:drawRect(1, top, self.width - 2, self.height - top - self:resizeWidgetHeight(), 0.85, 0, 0, 0)
        self:drawTextCentre(note, self.width / 2, self.height / 2, 0.8, 0.8, 0.8, 1, UIFont.Small)
    end
end

function Window:close()
    LLMNPC_View.close()
end

-- The mouse wheel over the picture brings her closer or further (0.3 close .. 1.5 far; kept while the game runs).
function Window:onMouseWheel(del)
    local npc = body()
    if not npc or self.isCollapsed then return false end
    local zoom = (LLMNPC_View.zoom or 1.0) + (del > 0 and 0.1 or -0.1)
    zoom = math.max(0.3, math.min(1.5, zoom))
    LLMNPC_View.zoom = zoom
    npc:viewSet("zoom", zoom)
    return true
end

function LLMNPC_View.isOpen()
    return LLMNPC_View.window ~= nil
end

-- Opens the viewer: "ok", or why it cannot be shown.
function LLMNPC_View.open()
    local npc = body()
    if not npc then return "no companion in the world" end
    local result = npc:view(true)
    if LLMNPC_View.window then
        LLMNPC_View.window.failed = result ~= "ok" and result or nil
        return result
    end
    local name = LLMNPC_Packs and LLMNPC_Packs.name and LLMNPC_Packs.name() or npc:getDescriptor():getForename()
    -- First opened at the top of the screen, right of the middle: clear of the game's own panels on both sides.
    local width = LLMNPC_View.width or WIDTH
    local window = Window:new(LLMNPC_View.x or math.max(0, getCore():getScreenWidth() - width - 320), LLMNPC_View.y or 90, width)
    window.title = LLMNPC_T("%1 - live", name)
    window.failed = result ~= "ok" and result or nil
    window:initialise()
    window:addToUIManager()
    LLMNPC_View.window = window
    if LLMNPC_View.zoom then npc:viewSet("zoom", LLMNPC_View.zoom) end
    return result
end

function LLMNPC_View.close()
    local window = LLMNPC_View.window
    if window then
        LLMNPC_View.x, LLMNPC_View.y, LLMNPC_View.width = window:getX(), window:getY(), window.width - 2
        window:setVisible(false)
        window:removeFromUIManager()
        LLMNPC_View.window = nil
    end
    local npc = body()
    if npc then npc:view(false) end
    return "ok"
end

function LLMNPC_View.toggle()
    if LLMNPC_View.isOpen() then return LLMNPC_View.close() end
    return LLMNPC_View.open()
end

-- A new body (a reload, a new save): the old window's picture is gone with the old world.
Events.OnGameStart.Add(function() LLMNPC_View.window = nil end)
