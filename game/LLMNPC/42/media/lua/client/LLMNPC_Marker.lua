-- A marker over her while she calls for help from the house (2026-11-29: he could not tell which room she
-- was in). The game draws no outline for someone behind walls, so this is drawn on the screen: her face in a
-- pulsing ring over her spot, kept at the screen's edge when she is off it. Clicks go through it.
require "ISUI/ISUIElement"

LLMNPC_Marker = ISUIElement:derive("LLMNPC_Marker")

local SIZE = 64         -- the face disc, px
local LIFT = 96         -- above her feet, px at zoom 1
local EDGE = 12         -- from the screen's edge when she is off it

function LLMNPC_Marker:new()
    local o = ISUIElement.new(self, 0, 0, SIZE + 32, SIZE + 40)
    o.who = nil
    return o
end

function LLMNPC_Marker:onMouseDown() return false end
function LLMNPC_Marker:onMouseUp() return false end
function LLMNPC_Marker:onRightMouseDown() return false end
function LLMNPC_Marker:onRightMouseUp() return false end
function LLMNPC_Marker:onMouseWheel() return false end

-- Where she is on the screen, or nil.
local function spot(who)
    local x, y = nil, nil
    pcall(function()
        x = isoToScreenX(0, who:getX(), who:getY(), who:getZ())
        y = isoToScreenY(0, who:getX(), who:getY(), who:getZ()) - LIFT / getCore():getZoom(0)
    end)
    return x, y
end

function LLMNPC_Marker:prerender()
    local who = self.who
    if not who then return end
    local x, y = spot(who)
    if not x then return end
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    local w, h = self.width, self.height
    local off = x < 0 or x > sw or y < 0 or y > sh
    x = math.max(EDGE + w / 2, math.min(sw - EDGE - w / 2, x))
    y = math.max(EDGE + h / 2, math.min(sh - EDGE - h / 2, y))
    self:setX(math.floor(x - w / 2))
    self:setY(math.floor(y - h / 2))
    self.off = off
end

function LLMNPC_Marker:render()
    if not self.who then return end
    local C = LLMNPC_Chat
    local near = C and C.NEAR
    local accent = near and near.accent or { 0.95, 0.76, 0.55 }
    local cx = math.floor(self.width / 2)
    local fy = 12
    -- the ring pulses: a soft halo that grows and fades each second
    local t = (getTimestampMs() % 1000) / 1000
    local grow = math.floor(10 * t)
    for k = 0, 2 do
        local g = grow + k
        self:drawRectBorder(cx - SIZE / 2 - 3 - g, fy - 3 - g, SIZE + 6 + g * 2, SIZE + 6 + g * 2,
            0.9 * (1 - t), accent[1], accent[2], accent[3])
    end
    local tex = C and C.restingFace and C.restingFace()
    if C and C.disc then C.disc(self, cx - SIZE / 2, fy, SIZE, accent) end
    if tex then self:drawTextureScaled(tex, cx - SIZE / 2 + 2, fy + 2, SIZE - 4, SIZE - 4, 1, 1, 1, 1) end
    -- a small pointer under the face, down to her (left out at the screen's edge)
    if not self.off then
        local py = fy + SIZE + 4
        for i = 0, 9 do
            self:drawRect(cx - 9 + i, py + i, 19 - i * 2, 1, 1, accent[1], accent[2], accent[3])
        end
    end
end

-- on: show it over who; off: take it away.
function LLMNPC_Marker.set(who, on)
    local m = LLMNPC_Marker.instance
    if on and who then
        if not m then
            m = LLMNPC_Marker:new()
            m:initialise()
            m:addToUIManager()
            m:setAlwaysOnTop(true)
            LLMNPC_Marker.instance = m
        end
        m.who = who
    elseif m then
        LLMNPC_Marker.instance = nil
        m:removeFromUIManager()
    end
end
