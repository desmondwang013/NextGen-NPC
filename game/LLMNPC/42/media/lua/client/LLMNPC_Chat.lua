-- Her chat bar (2026-11-08).
-- Its own key (comma, and Mouse 5, unless changed), so the game's chat (T) stays the players'. A small bar: the panel is
-- the vanilla chat's size (500 x 200, ISChat.lua), her portrait in a round frame above her name; the
-- clock swaps the bar for the history (a back arrow brings it back), the gear opens the settings above
-- it. Her words appear as she says them. Movable by dragging; the spot is kept with the save. Over the
-- walkie-talkie the panel sits in a cartoon radio, no portrait. Shut, a small pill counts unread lines.
-- Voice: hold the talk key (Caps Lock or Mouse 4 by default) or click the mic; VoiceInput (Java) records and writes
-- it down, and it goes out as a typed line.
-- The game draws only square boxes: rounded shapes are tinted textures in media/ui/LLMNPC made by
-- scripts/make_ui_textures.py (nine-patch panels the game stretches without bending the corners).
-- The bridge (LLMNPC_Bridge.lua) does the talking: LLMNPC_Link.send, .howHeard, .history ...

require "ISUI/ISPanel"
require "ISUI/ISTextEntryBox"

LLMNPC_Chat = ISPanel:derive("LLMNPC_Chat")

-- Her menu: one list, two ways in (2026-12-12): the three-line button in her bar, and right-clicking her
-- (Amy > ...). Both show the same options. The right-click one also has "Talk about this" and orders for the spot
-- he clicked.
-- Any module or character pack adds to it: LLMNPC_ChatMenu.add(id, function(context, player, near) ... end, rank);
-- the function adds its options to the game's own drop-down, or none. near: he is by her, or right-clicked her
-- (for what is done to her in person: wake, treat, hug). Lower ranks come first. Kept across file reloads.
LLMNPC_ChatMenu = LLMNPC_ChatMenu or { order = {}, fill = {} }
LLMNPC_ChatMenu.rank = LLMNPC_ChatMenu.rank or {}
LLMNPC_ChatMenu.NEAR_TILES = 3
function LLMNPC_ChatMenu.add(id, fill, rank)
    local M = LLMNPC_ChatMenu
    if not M.fill[id] then table.insert(M.order, id) end
    M.fill[id] = fill
    M.rank[id] = rank or 50
    -- Ranked, the earlier added first among equals (an insertion sort: the game's table.sort is no stable sort).
    local sorted = {}
    for _, k in ipairs(M.order) do
        local r, at = M.rank[k] or 50, #sorted + 1
        while at > 1 and (M.rank[sorted[at - 1]] or 50) > r do at = at - 1 end
        table.insert(sorted, at, k)
    end
    M.order = sorted
end
-- Whether he stands by her: same floor, within NEAR_TILES.
function LLMNPC_ChatMenu.near(player)
    local npc = LLMNPC_Link and LLMNPC_Link.npc and LLMNPC_Link.npc()
    if not npc or not player or npc:getZ() ~= player:getZ() then return false end
    local dx, dy = npc:getX() - player:getX(), npc:getY() - player:getY()
    return dx * dx + dy * dy <= LLMNPC_ChatMenu.NEAR_TILES ^ 2
end
-- Her options into a menu (the bar's drop-down, or the right-click "Amy" submenu).
function LLMNPC_ChatMenu.fillInto(context, player, near)
    if near == nil then near = LLMNPC_ChatMenu.near(player) end
    for _, id in ipairs(LLMNPC_ChatMenu.order) do
        local ok, err = pcall(LLMNPC_ChatMenu.fill[id], context, player, near)
        if not ok then print("[LLMNPC] menu " .. id .. ": " .. tostring(err)) end
    end
end
function LLMNPC_ChatMenu.open(x, y)
    local player = LLMNPC_Base.player()
    if not player then return end
    local context = ISContextMenu.get(0, x, y)
    LLMNPC_ChatMenu.fillInto(context, player)
    if context:isEmpty() then context:addOption(LLMNPC_T("Nothing to do here right now")) end
    return context
end
LLMNPC_ChatPill = ISPanel:derive("LLMNPC_ChatPill")

local TM = getTextManager()
local FS = TM:getFontHeight(UIFont.Small)
local FM = TM:getFontHeight(UIFont.Medium)
local FL = TM:getFontHeight(UIFont.Large)

local LINE_H = FS + 4
local INPUT_H = 44
-- The vanilla chat's size, 500 x 200; taller only when big fonts would leave room for under 3 lines. Wider when her
-- status would not fit on one line beside the five buttons (2026-12-24: "nearby, following you" was cut, and he
-- wants it whole on one line): the longest line near her, and a usual one over the walkie-talkie after a short name.
-- Rarer, longer ones go onto a second line (drawBar).
local STATUS_ZOOM = 0.8
local function statusWidth(text) return TM:MeasureStringX(UIFont.Small, text) * STATUS_ZOOM end
local PANEL_W = math.min(680, math.max(500,
    math.ceil(142 + statusWidth(LLMNPC_T("%1, %2", LLMNPC_T("nearby"), LLMNPC_T("bandaging herself"))) + 8 + 214),
    math.ceil(24 + TM:MeasureStringX(UIFont.Medium, "Maria") + statusWidth(LLMNPC_T("%1, %2", LLMNPC_T("%1 tiles away", 2000), LLMNPC_T("following you"))) + 8 + 214)))
local PANEL_H = math.max(200, 54 + 3 * LINE_H + 4 + INPUT_H + 16)
-- Quick orders above the box to type in (2026-12-14: in a fight or on the run there is no time to type, and
-- not everyone has a microphone): one click sends the line to her as if typed. Packs may change the list.
local QUICK_H = FS + 10
local QUICK_ROW = QUICK_H + 6
-- Each is the line sent, or { label, line } when the button shows a shorter word (with a large game font the full
-- lines took 486 of the box's 500 pixels and wrapped to a second row, 2026-12-14).
LLMNPC_ChatQuick = LLMNPC_ChatQuick or { { "Follow", "Follow me" }, { "Wait", "Wait here" }, "Heal me", "Stop fighting" }
local QUICK_PAD, QUICK_GAP = 12, 4
-- The quick orders laid out in rows across the box's width: { {x, row, w, label, line}, ... }, and how many rows.
local function quickLayout(width)
    local out, x, row = {}, 0, 0
    -- None before she has joined (2026-12-16): she takes no orders yet, so they would only promise what she
    -- cannot do.
    if LLMNPC_Story and LLMNPC_Story.recruited and not LLMNPC_Story.recruited() then return out, 0 end
    for _, q in ipairs(LLMNPC_ChatQuick) do
        local label, line = q, q
        if type(q) == "table" then label, line = q[1], q[2] or q[1] end
        label, line = LLMNPC_T(label), LLMNPC_T(line)   -- she answers in the language she is spoken to in
        local w = TM:MeasureStringX(UIFont.Small, label) + QUICK_PAD
        if x > 0 and x + w > width then x, row = 0, row + 1 end
        out[#out + 1] = { x = x, row = row, w = w, label = label, line = line }
        x = x + w + QUICK_GAP
    end
    return out, #out > 0 and row + 1 or 0
end
-- The bar shows what was said in the last SHOW_MS since it was opened, fading over the last FADE_MS,
-- and grows upward to fit it (up to MAX_EXTRA_LINES more than BASE_LINES); with nothing said lately
-- it is back to its small size. Reopened, it starts empty (2026-11-14: lines were cut off when
-- either of us said a lot, yet it should stay small when quiet).
local SHOW_MS, FADE_MS = 10000, 2000
-- The first few times the bar opens (per save), with nothing said yet, it explains pointing: the point key and
-- the right-click are not something a player would guess (2026-11-14; the key since 2026-12-17).
local TIP_OPENS = 3
local TIP = "Tip: to show her what you mean by \"this\" or \"there\", put your mouse on it and press %1, or right-click"
    .. " it and pick %2, \"Talk about this\". The mark goes with the next thing you say."
local BASE_LINES, MAX_EXTRA_LINES = 3, 8
local SPACE = TM:MeasureStringX(UIFont.Small, "x x") - TM:MeasureStringX(UIFont.Small, "xx")
-- Her status smaller than her lines (2026-11-09: it read like one of her lines). The game's
-- italic font is a soft scaled one, so the sharp small font is drawn at 80% instead.
local STATUS_H = FS * STATUS_ZOOM
-- Her portrait takes the name's place in the top row (2026-11-09: the name was said twice, there
-- and on her lines), so it can be bigger: it sits in the top-left corner, rising above the panel.
local PORTRAIT = 120
local RISE = PORTRAIT - 46
local BODY_H = PANEL_H + 34            -- the radio's body round the screen
local WALKIE_W, WALKIE_H = 164 + PANEL_W, BODY_H + 66
local WALKIE_PANEL_X, WALKIE_PANEL_BOTTOM = 141, 17
local HISTORY_W, HISTORY_H = 500, 400
local HISTORY_MIN_W, HISTORY_MAX_W, HISTORY_MIN_H = 380, 1100, 240
local EDGE = 8                          -- how near the history's top or right edge the mouse grabs it
local GAP = 10
local BUTTON = 36
local SMALL = 34

local function rgb(r, g, b) return { r / 255, g / 255, b / 255 } end
local WHITE = { 1, 1, 1 }
local NEAR = {
    panel = rgb(31, 30, 28), panelA = 0.94, card = rgb(31, 30, 28), cardA = 0.96, border = rgb(58, 55, 51),
    text = rgb(236, 231, 223), muted = rgb(180, 173, 163), her = rgb(242, 195, 139), you = rgb(169, 200, 240),
    input = rgb(21, 20, 19), button = rgb(38, 36, 34), buttonOn = rgb(58, 49, 39), icon = rgb(207, 200, 190),
    accent = rgb(242, 195, 139), herBubble = rgb(50, 44, 37), youBubble = rgb(43, 54, 71), sep = rgb(42, 40, 37),
    dark = rgb(34, 25, 15), handle = rgb(90, 85, 78), area = rgb(45, 43, 40),
}
local RADIO = {
    panel = rgb(19, 32, 17), panelA = 1, card = rgb(22, 32, 20), cardA = 0.96, border = rgb(53, 80, 47),
    text = rgb(220, 235, 210), muted = rgb(169, 199, 154), her = rgb(242, 208, 139), you = rgb(169, 200, 240),
    input = rgb(12, 21, 11), button = rgb(26, 42, 23), buttonOn = rgb(36, 54, 31), icon = rgb(201, 214, 192),
    accent = rgb(183, 220, 160), herBubble = rgb(42, 52, 39), youBubble = rgb(43, 54, 71), sep = rgb(31, 45, 28),
    dark = rgb(23, 32, 15), handle = rgb(70, 98, 62), area = rgb(29, 46, 26),
    body = rgb(93, 122, 72), outline = rgb(22, 26, 20), grille = rgb(60, 81, 48), slot = rgb(34, 48, 27),
    knob = rgb(224, 166, 74), antenna = rgb(47, 53, 43), base = rgb(61, 70, 54),
}
local LISTEN = rgb(232, 137, 107)
LLMNPC_Chat.NEAR = NEAR   -- her panel (LLMNPC_Panel.lua) draws in the same colours
local TAG = rgb(207, 224, 247)
local TAG_LINE = rgb(63, 84, 112)
local PORTRAIT_RING = rgb(138, 116, 88)
local PORTRAIT_FILL = rgb(46, 42, 37)

local TALK = { { "quiet", "Quiet" }, { "normal", "Normal" }, { "chatty", "Chatty" } }
local FIGHT = { { "passive", "Passive" }, { "default", "Active" }, { "aggressive", "Aggressive" } }
local WEAPON = { { "melee", "Melee" }, { "gun", "Gun" } }
local WEAPON_NOTES = {
    melee = "Her best melee weapon in hand. She takes her gun out only when you tell her to.",
    gun = "Her gun in hand: she shoots what she fights. Out of rounds, she goes back to melee.",
    none = "She carries no gun.",
}
local TALK_NOTES = {
    quiet = "Speaks mostly when spoken to. Answers and warnings always come.",
    normal = "Speaks up now and then on her own.",
    chatty = "Speaks up more often on her own.",
}
local FIGHT_NOTES = {
    passive = "Following you: only zombies on her or on you. Holding a place: she defends it.",
    default = "Also ones coming for her, and downed ones nearby, wherever she is.",
    aggressive = "Any zombie within 15 tiles; patrols where you tell her to stay.",
}

local function link() return LLMNPC_Link end

-- The registered character nearest the radio's channel, and the signal from it (0 to 1, within 3 MHz).
local function signal(r)
    local entry, gap = nil, nil
    if LLMNPC_Radio then entry, gap = LLMNPC_Radio.nearest(r.channel) end
    if not entry then return nil, math.max(0, 1 - math.abs(r.channel - (r.target or 0)) / 3000) end
    return entry, math.max(0, 1 - gap / 3000)
end
-- "Survivor" until she is with him (2026-12-16: he does not know her name before).
local function herName()
    if LLMNPC_Story and LLMNPC_Story.nameKnown and not LLMNPC_Story.nameKnown() then return LLMNPC_T("Survivor") end
    return link() and link().name() or LLMNPC_T("Survivor")
end

-- Textures -------------------------------------------------------------------------------------

local nines, textures, waits = {}, {}, {}

-- A stretchable panel texture once it has loaded; nil until then (a plain box is drawn instead).
local function nine(name)
    local t = nines[name]
    if t == nil and NinePatchTexture then
        -- The first call starts loading and returns nil; later calls return the texture.
        t = NinePatchTexture.getSharedTexture("media/ui/LLMNPC/" .. name .. ".png")
        if t then nines[name] = t end
    end
    if t and t:isReady() then return t end
    waits[name] = (waits[name] or 0) + 1
    if waits[name] == 600 then print("[LLMNPC] chat texture not loading: " .. name .. " (" .. tostring(t) .. ")") end
    return nil
end

local function texture(name)
    local t = textures[name]
    if not t then
        t = getTexture("media/ui/LLMNPC/" .. name .. ".png")
        textures[name] = t
    end
    return t
end

-- Her portrait ----------------------------------------------------------------------------------
-- The approved v2 (docs/art/portrait-prototype-v2, 2026-11-09), baked by
-- scripts/bake_portrait.py into media/ui/LLMNPC/amy: per mood a resting face, closed eyes and an open
-- mouth, so she can blink and talk at once. Timing as approved: 190 ms blinks every 3.2-5.6 s, the
-- mouth's 24 rad/s swing and 22/s response, 220 ms between expressions. Her streamed words drive the
-- mouth: each new word is said in 0.2 s (0.48 s after . ? ! ...), so a stale line never keeps her
-- talking. Breathing is left out: at 72 pixels it is under a pixel.

local MOODS = { neutral = true, smile = true, sad = true, hurt = true, angry = true, loving = true, scared = true,
    startled = true, amused = true, weeping = true, shy = true, sulking = true, smoking = true }
local face = { mood = "neutral", previous = nil, transition = 1, clock = 0, last = nil, nextBlink = 2.8,
    blinkStart = -10, mouth = 0, words = {}, nextWord = 0, seen = "" }

local function faceTexture(mood, layer)
    return texture((LLMNPC_Packs and LLMNPC_Packs.art() or "none") .. "/" .. mood .. "_" .. layer)
end

-- Her face for the unread pill and anywhere else that only needs it still.
function LLMNPC_Chat.restingFace()
    return faceTexture(face.mood, "base")
end

local function showMood(name)
    if not MOODS[name] or name == face.mood then return end
    face.previous, face.transition, face.mood = face.mood, 0, name
end

-- Fixes her face for checking (nil to let the rules choose again).
function LLMNPC_Chat.setMood(name)
    face.forced = MOODS[name] and name or nil
    if face.forced then showMood(face.forced) end
end

-- Affinity levels 0-10 (2026-11-12): neutral resting face at 0-4; from 5 the smile is her resting
-- face when her mood is good. The loving face only in love mode (from 7, when the player chose it).
local SMILE_AFFINITY = 5

-- The face one of her lines asks for, shown while she says it and a while after. The brain will name
-- it with each line; loving needs the affinity for it.
-- Weeping is rare (2026-12-10): only when she is really down (unhappiness 60+, the game's third unhappy
-- level) and not within WEEP_GAP_MS of the last time, or while her pack has opened a moment for it (the locket
-- scene: LLMNPC_Packs.weepUntil). Otherwise the line gets her sad face.
local WEEP_GAP_MS = 20 * 60 * 1000
local WEEP_UNHAPPY = 60
local function mayWeep()
    local now = getTimestampMs()
    if LLMNPC_Packs and now < (LLMNPC_Packs.weepUntil or 0) then return true end
    local npc = LLMNPC_Packs and LLMNPC_Packs.her
    local ok, low = pcall(function() return npc:getStats():get(CharacterStat.UNHAPPINESS) end)
    return ok and type(low) == "number" and low >= WEEP_UNHAPPY and now - (face.lastWeep or -1e12) > WEEP_GAP_MS
end

-- Shy and sulking (2026-12-10) belong to someone she has warmed to: below level 3 her line gets her neutral face.
local SOFT_FACES_FROM = 3

function LLMNPC_Chat.lineMood(name, seconds)
    if not MOODS[name] then return end
    if (name == "shy" or name == "sulking") and LLMNPC_Affinity and LLMNPC_Affinity.level() < SOFT_FACES_FROM then
        name = "neutral"
    end
    if name == "weeping" then
        if mayWeep() then face.lastWeep = getTimestampMs() else name = "sad" end
    end
    face.line, face.lineUntil = name, getTimestampMs() + (seconds or 8) * 1000
end

-- Her face, the first that applies (2026-11-09): asleep (eyes shut, resting face) > hurt >
-- startled for a moment when she goes from calm into a fight or a retreat > scared while running from
-- zombies > the face her line asks for (amused among them) > sad when hungry, thirsty or in mild pain >
-- her resting face, neutral or, once she likes the player, the smile.
local STARTLE_MS = 1200
local function chooseFace(signals)
    if face.forced then return face.forced end
    local affinity = signals.affinity or 0
    local resting = (affinity >= SMILE_AFFINITY and signals.goodMood) and "smile" or "neutral"
    local now = getTimestampMs()
    local alarmed = signals.fleeing or signals.fighting
    if alarmed and not face.alarmed then face.startledUntil = now + STARTLE_MS end
    face.alarmed = alarmed
    if signals.asleep then return resting end
    if signals.hurt then return "hurt" end
    if now < (face.startledUntil or 0) then return "startled" end
    -- A cigarette at her mouth (2026-12-22): only while she really smokes, and only for a character
    -- whose pack has the face; sleep, a wound, a startle and danger come first.
    if signals.fleeing then return "scared" end
    if signals.smoking and faceTexture("smoking", "base") then return "smoking" end
    if face.line and getTimestampMs() < (face.lineUntil or 0) then
        if face.line ~= "loving" or signals.love then return face.line end
        return "smile"
    end
    if signals.uneasy then return "sad" end
    return resting
end

function LLMNPC_Chat.mood()
    return face.mood
end

-- For checking: how open her mouth is, words still to say, her face.
function LLMNPC_Chat.faceState()
    return string.format("mouth %.2f words %d mood %s", face.mouth, #face.words, face.mood)
end

-- Advances the face to now and returns how closed her eyes are (0 to 1).
local function updateFace()
    local now = getTimestampMs() / 1000
    if face.last and now - face.last > 0.5 then
        -- The bar was hidden: what she said meanwhile is not mouthed afterwards.
        face.words = {}
        face.seen = link() and link().speaking and link().speaking() or ""
    end
    local dt = face.last and math.max(0, math.min(0.05, now - face.last)) or 0
    face.last = now
    face.clock = face.clock + dt
    local t = face.clock
    face.transition = math.min(1, face.transition + dt / 0.22)
    if t >= (face.nextChoice or 0) then
        face.nextChoice = t + 0.5
        local signals = link() and link().faceSignals and link().faceSignals() or {}
        face.asleep = signals.asleep
        showMood(chooseFace(signals))
    end
    if face.asleep then
        face.mouth = 0
        return 1
    end
    if t >= face.nextBlink then
        face.blinkStart = t
        face.nextBlink = t + 3.2 + (ZombRandFloat and ZombRandFloat(0, 2.4) or 1.2)
    end
    local speaking = link() and link().speaking and link().speaking() or nil
    if speaking and speaking ~= face.seen then
        local new = speaking
        if #speaking > #face.seen and string.sub(speaking, 1, #face.seen) == face.seen then
            new = string.sub(speaking, #face.seen + 1)
        end
        for word in string.gmatch(new, "%S+") do face.words[#face.words + 1] = word end
        while #face.words > 40 do table.remove(face.words, 1) end
        face.seen = speaking
    elseif not speaking then
        face.seen = ""
    end
    if t >= face.nextWord and #face.words > 0 then
        local word = table.remove(face.words, 1)
        local pause = string.find(word, "[%.%?!]") or string.find(word, "\226\128\166", 1, true)
        face.nextWord = t + (pause and 0.48 or 0.20)
    end
    local active = t < face.nextWord and t > face.nextWord - 0.19
    local desired = active and (0.5 + 0.5 * math.sin(t * 24)) * 0.9 or 0
    face.mouth = face.mouth + (desired - face.mouth) * math.min(1, dt * 22)
    local b = t - face.blinkStart
    if b < 0 or b > 0.19 then return 0 end
    if b < 0.055 then return b / 0.055 end
    if b < 0.115 then return 1 end
    return 1 - (b - 0.115) / 0.075
end

-- Text -----------------------------------------------------------------------------------------

-- Text written without spaces (Chinese, Japanese) breaks between any two characters, and so does a single word
-- wider than the box: before 2026-12-22 such a line ran out of the window. Strings here are Java strings, so
-- one index is one character.
local function unspaced(word)
    for i = 1, #word do
        if string.byte(word, i) >= 0x2E80 then return true end
    end
    return false
end

local function wrap(text, font, width)
    text = tostring(text or "")
    if NpcFonts then NpcFonts.cover(text) end   -- characters the game's fonts lack are borrowed (NpcFonts.java)
    local lines, current = {}, ""
    for word in string.gmatch(text, "%S+") do
        local try = current == "" and word or (current .. " " .. word)
        if TM:MeasureStringX(font, try) <= width then
            current = try
        elseif unspaced(word) or TM:MeasureStringX(font, word) > width then
            if current ~= "" and not unspaced(word) then lines[#lines + 1] = current; current = "" end
            if current ~= "" then current = current .. " " end
            for i = 1, #word do
                local ch = string.sub(word, i, i)
                if current ~= "" and TM:MeasureStringX(font, current .. ch) > width then
                    lines[#lines + 1] = current
                    current = ""
                end
                current = current .. ch
            end
        else
            lines[#lines + 1] = current
            current = word
        end
    end
    if current ~= "" or #lines == 0 then lines[#lines + 1] = current end
    return lines
end

local function fit(text, font, width)
    text = tostring(text or "")
    if TM:MeasureStringX(font, text) <= width then return text end
    while #text > 1 and TM:MeasureStringX(font, text .. "...") > width do text = string.sub(text, 1, -2) end
    return text .. "..."
end

LLMNPC_Chat.wrapText = wrap   -- also for the choice window (LLMNPC_Choice)
function LLMNPC_Chat.fitText(text, width) return fit(text, UIFont.Small, width) end

local function keyName(key)
    if key == Keyboard.KEY_CAPITAL then return "Caps Lock" end   -- the game calls it CAPITAL
    local ok, name = pcall(function() return Keyboard.getKeyName(key) end)
    return ok and name or tostring(key)
end

local function tipText(name)
    local key = LLMNPC_Options and LLMNPC_Options.pointKey and LLMNPC_Options.pointKey() or Keyboard.KEY_PERIOD
    return LLMNPC_T(TIP, keyName(key), name)
end

-- Drawing on the element -------------------------------------------------------------------------

function LLMNPC_Chat:box(name, x, y, w, h, c, a)
    local t = nine(name)
    if t then
        t:render(self:getAbsoluteX() + x, self:getAbsoluteY() + y, w, h, c[1], c[2], c[3], a or 1)
    else
        self:drawRect(x, y, w, h, a or 1, c[1], c[2], c[3])
    end
end

function LLMNPC_Chat:disc(x, y, size, c, a, name)
    local t = texture(name or "circle")
    if t then
        self:drawTextureScaled(t, x, y, size, size, a or 1, c[1], c[2], c[3])
    else
        self:drawRect(x, y, size, size, a or 1, c[1], c[2], c[3])
    end
end

function LLMNPC_Chat:icon(name, cx, cy, size, c, a)
    local t = texture("icon_" .. name)
    if t then self:drawTextureScaled(t, cx - size / 2, cy - size / 2, size, size, a or 1, c[1], c[2], c[3]) end
end

function LLMNPC_Chat:text(text, x, y, c, font, a)
    self:drawText(text, x, y, c[1], c[2], c[3], a or 1, font or UIFont.Small)
end

-- Her face in a circle at x, y; false when the textures are missing (her initial is drawn instead).
function LLMNPC_Chat:drawFace(x, y, size)
    local base = faceTexture(face.mood, "base")
    if not base then return false end
    local blink = updateFace()
    self:drawTextureScaled(base, x, y, size, size, 1, 1, 1, 1)
    if blink > 0.001 then
        local eyes = faceTexture(face.mood, "blink")
        if eyes then self:drawTextureScaled(eyes, x, y, size, size, blink, 1, 1, 1) end
    end
    -- Smoking: a six-second loop of smoke over her face (72 frames at 12 a second), her mouth opening by itself
    -- for the exhale near its third second; her own words win over the exhale. The loop starts when the face does.
    local mouthAlpha, smoke = face.mouth, nil
    if face.mood == "smoking" then
        face.smokeStart = face.smokeStart or face.clock
        local phase = (face.clock - face.smokeStart) % 6
        smoke = faceTexture("smoking", string.format("fx_%02d", math.floor(phase * 12) % 72))
        if mouthAlpha <= 0.001 then mouthAlpha = 0.91 * math.exp(-(((phase - 2.98) / 0.36) ^ 2)) end
    else
        face.smokeStart = nil
    end
    if mouthAlpha > 0.001 then
        local mouth = faceTexture(face.mood, "talk")
        if mouth then self:drawTextureScaled(mouth, x, y, size, size, mouthAlpha, 1, 1, 1) end
    end
    if smoke then self:drawTextureScaled(smoke, x, y, size, size, 1, 1, 1, 1) end
    if face.previous and face.transition < 1 then
        local before = faceTexture(face.previous, "base")
        if before then self:drawTextureScaled(before, x, y, size, size, 1 - face.transition, 1, 1, 1) end
    end
    return true
end

function LLMNPC_Chat:mouseIn(x, y, w, h)
    local mx, my = self:getMouseX(), self:getMouseY()
    return self:isMouseOver() and mx >= x and mx < x + w and my >= y and my < y + h
end

function LLMNPC_Chat:hit(x, y, w, h, action)
    self.hits[#self.hits + 1] = { x = x, y = y, w = w, h = h, action = action }
end

function LLMNPC_Chat:iconButton(x, y, size, name, on, c, action)
    local over = self:mouseIn(x, y, size, size)
    self:disc(x, y, size, on and c.buttonOn or c.button)
    self:disc(x, y, size, on and c.accent or c.border, 1, "circle_line")
    self:icon(name, x + size / 2, y + size / 2, size * 0.5, on and c.accent or (over and c.text or c.icon))
    self:hit(x, y, size, size, action)
end

-- The element ----------------------------------------------------------------------------------

function LLMNPC_Chat:new()
    local o = ISPanel.new(self, 0, 0, PANEL_W, RISE + PANEL_H)
    o.background = false
    o.view = "chat"
    o.mode = "near"
    o.scroll = 0
    o.ticks = 0
    o.hits = {}
    o.doing = ""
    o.distance = 0
    o.extraLines = 0
    o.openedAt = getTimestampMs()
    o.spotX, o.spotBottom = LLMNPC_Chat.savedPlace()
    local size = link() and link().historySize and link().historySize()
    o.historyW = size and size.w or HISTORY_W
    o.historyH = size and size.h or HISTORY_H
    return o
end

function LLMNPC_Chat:createChildren()
    local entryH = FM + 6
    local width = PANEL_W - 32 - 14 - 4 - SMALL * 2 - 12
    self.entry = ISTextEntryBox:new("", 0, 0, width, entryH)
    self.entry:initialise()
    self.entry:instantiate()
    self.entry.font = UIFont.Medium
    self.entry.backgroundColor = { r = 0, g = 0, b = 0, a = 0 }
    self.entry.borderColor = { r = 0, g = 0, b = 0, a = 0 }
    self.entry.onCommandEntered = function() LLMNPC_Chat.instance:send() end
    -- Esc hands the keys back to the game (walking, hotkeys), as the game's own chat does.
    self.entry.onOtherKey = function(_, key) if key == Keyboard.KEY_ESCAPE then LLMNPC_Chat.instance.entry:unfocus() end end
    self:addChild(self.entry)
    self:layout()
end

function LLMNPC_Chat:colors()
    return self.mode == "radio" and RADIO or NEAR
end

-- The notes under the settings, wrapped to the card: big fonts take two lines.
function LLMNPC_Chat:settingsNotes()
    local current = LLMNPC_Options and LLMNPC_Options.current and LLMNPC_Options.current() or { talk = "normal", fight = "default" }
    local w = PANEL_W - 36
    local weapon = link() and link().weapon and link().weapon() or "melee"
    local note = weapon == "melee" and link() and link().hasGun and not link().hasGun() and "none" or weapon
    return current, wrap(LLMNPC_T(TALK_NOTES[current.talk] or ""), UIFont.Small, w), wrap(LLMNPC_T(FIGHT_NOTES[current.fight] or ""), UIFont.Small, w),
        wrap(LLMNPC_T("Hold %1 to talk instead of typing. Keys, model and her card are in Options, Mods.", LLMNPC_Chat.talkKeyName()), UIFont.Small, w),
        weapon, wrap(LLMNPC_T(WEAPON_NOTES[note]), UIFont.Small, w)
end

function LLMNPC_Chat:settingsHeight()
    local _, talk, fight, footer, _, weapon = self:settingsNotes()
    return 16 + (FS + 8 + 52 + 8) * 3 + (#talk + #fight + #weapon) * LINE_H + 14 * 3 + #footer * LINE_H + 12
end

-- Size and place for the view and mode; the bottom-left corner stays where the player put it.
function LLMNPC_Chat:layout()
    local radio = self.mode == "radio"
    local w, h, px, py
    if self.view == "history" then
        w, h, px, py = self.historyW, self.historyH, 0, 0
    else
        local _, rows = quickLayout(PANEL_W - 28)
        local ph = radio and PANEL_H or (PANEL_H + (self.extraLines or 0) * LINE_H + rows * QUICK_ROW)
        self.panelH = ph
        local bar = radio and WALKIE_H or (RISE + ph)
        local extra = self.view == "settings" and (self:settingsHeight() + GAP) or 0
        w = radio and WALKIE_W or PANEL_W
        h = bar + extra
        px = radio and WALKIE_PANEL_X or 0
        py = h - ph - (radio and WALKIE_PANEL_BOTTOM or 0)
    end
    local ph = self.panelH or PANEL_H
    self.panelX, self.panelY = px, py
    self:setWidth(w)
    self:setHeight(h)
    self:place()
    -- No box to type in while the walkie-talkie is off, flat or not on her channel.
    local show = self.view ~= "history" and (self.mode ~= "radio" or self.radioState == "ok")
    self.entry:setVisible(show)
    local ix, iy = px + 16, py + ph - 16 - INPUT_H
    self.inputX, self.inputY = ix, iy
    self.entry:setX(ix + 14)
    self.entry:setY(iy + math.floor((INPUT_H - self.entry:getHeight()) / 2))
end

function LLMNPC_Chat:place()
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    local x = math.max(0, math.min(sw - self.width, self.spotX))
    local bottom = math.max(self.height, math.min(sh, self.spotBottom))
    self:setX(x)
    self:setY(bottom - self.height)
end

function LLMNPC_Chat.savedPlace()
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    local spot = link() and link().place and link().place()
    if spot and spot.x and spot.b then return spot.x * sw, spot.b * sh end
    return 15, sh - 160
end

function LLMNPC_Chat:keepPlace()
    local sw, sh = getCore():getScreenWidth(), getCore():getScreenHeight()
    if link() and link().setPlace then link().setPlace(self.spotX / sw, self.spotBottom / sh) end
end

function LLMNPC_Chat:setView(view)
    self.view = view
    self.scroll = 0
    self:layout()
    if view == "chat" then self.entry:focus() end
end

-- Mouse ----------------------------------------------------------------------------------------

function LLMNPC_Chat:hitAt(x, y)
    for i = #self.hits, 1, -1 do
        local h = self.hits[i]
        if x >= h.x and x < h.x + h.w and y >= h.y and y < h.y + h.h then return h end
    end
    return nil
end

-- Which of the history's stretchable edges is at x, y: "top", "right", "corner" or nil.
function LLMNPC_Chat:edgeAt(x, y)
    if self.view ~= "history" then return nil end
    local top, right = y < EDGE, x > self.width - EDGE
    if top and right then return "corner" end
    return top and "top" or (right and "right" or nil)
end

function LLMNPC_Chat:onMouseDown(x, y)
    local k = self.knob
    if k and self:canTune()
        and x >= k.x and x < k.x + k.s and y >= k.y and y < k.y + k.s then
        self.turning = { y = getMouseY(), channel = self.radio.channel }
        return true
    end
    local edge = self:edgeAt(x, y)
    if edge then
        self.resizing = edge
        self.grabX, self.grabY = getMouseX(), getMouseY()
        self.startW, self.startH = self.historyW, self.historyH
        return true
    end
    local h = self:hitAt(x, y)
    if h then
        self.pressed = h
        return true
    end
    -- Anywhere else, the bar is picked up and moved.
    self.dragging = true
    self.grabX, self.grabY = getMouseX() - self:getAbsoluteX(), getMouseY() - self:getAbsoluteY()
    return true
end

function LLMNPC_Chat:onMouseMove(dx, dy)
    if self.turning then
        local steps = math.floor((self.turning.y - getMouseY()) / 8)
        self:tuneTo(self.turning.channel + steps * 200)
        return
    end
    if self.resizing then
        -- The bottom-left corner stays put: the top edge moves up and down, the right edge sideways.
        local sw = getCore():getScreenWidth()
        if self.resizing ~= "top" then
            self.historyW = math.floor(math.max(HISTORY_MIN_W, math.min(HISTORY_MAX_W, sw - self:getX(), self.startW + getMouseX() - self.grabX)))
        end
        if self.resizing ~= "right" then
            self.historyH = math.floor(math.max(HISTORY_MIN_H, math.min(self.spotBottom, self.startH - (getMouseY() - self.grabY))))
        end
        self.historyKey = nil
        self:layout()
        return
    end
    if not self.dragging then return end
    self:setX(getMouseX() - self.grabX)
    self:setY(getMouseY() - self.grabY)
    self.spotX, self.spotBottom = self:getX(), self:getY() + self.height
end

function LLMNPC_Chat:onMouseMoveOutside(dx, dy)
    self:onMouseMove(dx, dy)
end

function LLMNPC_Chat:onMouseUp(x, y)
    if self.turning then
        self.turning = nil
        return true
    end
    if self.resizing then
        self.resizing = nil
        if link() and link().setHistorySize then link().setHistorySize(self.historyW, self.historyH) end
        return true
    end
    if self.dragging then
        self.dragging = false
        self:place()
        self.spotX, self.spotBottom = self:getX(), self:getY() + self.height
        self:keepPlace()
        return true
    end
    -- The hit areas are drawn anew each frame: the same button is the same place.
    local h = self:hitAt(x, y)
    local p = self.pressed
    if h and p and h.x == p.x and h.y == p.y then h.action() end
    self.pressed = nil
    return true
end

function LLMNPC_Chat:onMouseUpOutside(x, y)
    if self.dragging or self.resizing or self.turning then self:onMouseUp(x, y) end
    self.pressed = nil
end

-- Radio sounds (2026-11-09): static while searching, louder the further off her channel and fading
-- as the signal grows, and a click for each step of the knob. The game's own sounds; finding her channel
-- clicks in with the radio's own sound.
local function emitter()
    local player = LLMNPC_Base.player()
    return player and player:getEmitter() or nil
end

-- The player's emitter plays nothing in ghost mode (debug, tests): the game's UI channel then plays it,
-- at one volume.
local function play(name)
    local e = emitter()
    local id = e and e:playSound(name) or 0
    if id ~= 0 then return id, false end
    return getSoundManager():playUISound(name), true
end

local function stop(id, ui)
    if not id or id == 0 then return end
    if ui then getSoundManager():stopUISound(id) else local e = emitter(); if e then e:stopSound(id) end end
end

local function playing(id, ui)
    if not id or id == 0 then return false end
    if ui then return getSoundManager():isPlayingUISound(id) end
    local e = emitter()
    return e ~= nil and e:isPlaying(id)
end

function LLMNPC_Chat:radioSounds()
    local r = self.radio
    if self.mode == "radio" and self.radioState == "tune" and r and self:isVisible() then
        if not playing(self.staticSound, self.staticUI) then self.staticSound, self.staticUI = play("RadioStatic") end
        if not self.staticUI then
            local _, strength = signal(r)
            emitter():setVolume(self.staticSound, 0.9 - 0.75 * strength)
        end
    elseif self.staticSound then
        stop(self.staticSound, self.staticUI)
        self.staticSound = nil
    end
end

-- Turns the walkie-talkie to a channel; found is her channel (the game's click, and the chat opens).
function LLMNPC_Chat:tuneTo(channel)
    local r = self.radio
    if not r or not link() or not link().tune then return end
    channel = math.max(r.low, math.min(r.high, channel))
    channel = channel - (channel - r.low) % 200
    local found = LLMNPC_Radio and LLMNPC_Radio.at(channel) ~= nil or channel == r.target
    if channel ~= r.channel and not found then pcall(play, "RadioButton") end
    link().tune(channel, found)
    r.channel = channel
    if found then
        self.forceTuner = false   -- on a character's channel: back to talking
        self.ticks = 0
    end
end

-- The knob and the wheel work whenever the radio is on (2026-11-12: tune again at any time).
function LLMNPC_Chat:canTune()
    local s = self.radioState
    return self.mode == "radio" and self.radio ~= nil and (s == "tune" or s == "ok" or s == "far")
end

function LLMNPC_Chat:onMouseWheel(del)
    -- While talking, only the wheel over the radio's body tunes, so a stray scroll keeps the line.
    if self:canTune() and (self.radioState ~= "ok" or self:getMouseX() < self.panelX) then
        -- One notch arrives over several frames (3 notches moved 14 steps): one step per 60 ms.
        local now = getTimestampMs()
        if now - (self.lastWheel or 0) >= 60 then
            self.lastWheel = now
            self:tuneTo(self.radio.channel - (del > 0 and 1 or -1) * 200)
        end
        return true
    end
    if self.view == "history" then
        self.scroll = self.scroll - del * 40
        return true
    end
    return false
end

-- Talking ---------------------------------------------------------------------------------------

function LLMNPC_Chat:send()
    local text = self.entry:getText()
    self.entry:setText("")
    if text ~= "" and link() then LLMNPC_Talk.send(text) end       -- to whoever the box addresses (LLMNPC_Talk)
    -- Sent, the keys go back to the game, so he can move at once (2026-12-14: keys pressed after a line still
    -- went into the box). A click in the box, or the chat key, and he types again.
    self.entry:unfocus()
    self.refocus = false
end

-- A quick order: sent as if typed; whatever he had typed stays in the box.
function LLMNPC_Chat:sendQuick(line)
    if link() then LLMNPC_Talk.send(line) end
    self.entry:unfocus()
end

-- Switches who the box talks to: the next character, or everyone (LLMNPC_Talk). Nothing draws this yet: it is where
-- an arrow on her portrait will land (2026-12-22). The portrait, name and history shown are still those of the
-- one character (link()); showing another's is the work left for when a second character exists.
function LLMNPC_Chat:switchTarget(step)
    return LLMNPC_Talk.next(step or 1)
end

function LLMNPC_Chat:update()
    ISPanel.update(self)
    if self.refocus then
        self.refocus = false
        if self.entry:isVisible() then self.entry:focus() end
    end
    self.ticks = self.ticks + 1
    if self.ticks % 20 == 1 and link() then
        local how = link().howHeard() or "none"
        self.radio = link().radio and link().radio() or nil
        local state = nil
        -- Out of earshot, or opened from the walkie-talkie itself (2026-11-09: whoever picks the
        -- radio means to use it, even beside her), the bar is the walkie-talkie.
        if (how ~= "near" or self.viaRadio) and self.radio then
            local r = self.radio
            local tuned = r.on and r.battery and r.power > 0 and r.channel == r.target
            if how == "radio" or (how == "near" and tuned) then state = "ok"
            elseif not r.battery or r.power <= 0 then state = "dead"
            elseif not r.on then state = "off"
            elseif r.channel ~= r.target then state = "tune"
            else state = "far" end
            -- The frequency was clicked: the tuner stays up until a character's channel is chosen.
            if self.forceTuner and state ~= "dead" and state ~= "off" then state = "tune" end
            how = "radio"
        end
        if how ~= self.mode or state ~= self.radioState then
            self.mode, self.radioState = how, state
            self:layout()
        end
        self.doing = link().doing() or ""
        self.distance = link().distance and link().distance() or 0
    end
    -- Grow or shrink to what was said in the last few seconds (checked a few times a second).
    if self.ticks % 10 == 1 and self.view == "chat" and self.mode ~= "radio" then
        local n = #self:recentLines(self:colors(), PANEL_W - 40, BASE_LINES + MAX_EXTRA_LINES)
        if n > 0 then self.showTip = false end   -- once anything is said, the tip has done its job
        if n == 0 and self.showTip then n = #wrap(tipText(herName()), UIFont.Small, PANEL_W - 40) end
        local extra = math.max(0, math.min(MAX_EXTRA_LINES, n - BASE_LINES))
        local _, quickRows = quickLayout(PANEL_W - 28)   -- the quick orders appear when she joins
        if extra ~= self.extraLines or quickRows ~= self.quickRows then
            self.extraLines, self.quickRows = extra, quickRows
            self:layout()
        end
    end
    pcall(function() self:radioSounds() end)
end

-- Lines for the small bar: everything either of you said in the last SHOW_MS since it opened, her
-- current line growing as she says it, older lines fading out; the rest is in the history.
function LLMNPC_Chat:recentLines(c, width, maxLines)
    local history = link() and link().history() or {}
    local now = getTimestampMs()
    local since = math.max(now - SHOW_MS, self.openedAt or 0)
    local entries = {}
    for i = #history, 1, -1 do
        local e = history[i]
        if not e.at or e.at < since then break end
        table.insert(entries, 1, { who = e.who, text = e.text, at = e.at })
    end
    local speaking = link() and link().speaking and link().speaking()
    if speaking and speaking ~= "" then
        entries[#entries + 1] = { who = "her", text = speaking, typing = true, at = now }
    end
    local out = {}
    for i = #entries, 1, -1 do
        local e = entries[i]
        local age = now - e.at
        local alpha = age > SHOW_MS - FADE_MS and math.max(0, (SHOW_MS - age) / FADE_MS) or 1
        local who = e.who == "you" and LLMNPC_T("You") or herName()
        local lines = wrap(who .. " " .. e.text .. (e.typing and " ..." or ""), UIFont.Small, width)
        for j = #lines, 1, -1 do
            table.insert(out, 1, { text = lines[j], who = j == 1 and who or nil,
                color = e.who == "you" and c.you or c.her, alpha = alpha })
            if #out >= maxLines then return out end
        end
    end
    return out
end

-- The small bar -----------------------------------------------------------------------------------

local function statusText(self)
    local doing = self.doing ~= "" and self.doing or nil
    if self.mode == "radio" then
        local words = { off = "walkie-talkie off", dead = "battery dead", tune = "searching for her channel",
            far = "no signal" }
        if self.radioState and words[self.radioState] then return LLMNPC_T(words[self.radioState]) end
        local far = self.distance > 0 and LLMNPC_T("%1 tiles away", math.floor(self.distance)) or LLMNPC_T("over the walkie-talkie")
        if self.distance > 0 and self.distance < 20 then far = LLMNPC_T("right next to you") end
        return doing and LLMNPC_T("%1, %2", far, doing) or far
    elseif self.mode == "none" then
        return LLMNPC_T("too far away to hear you")
    end
    return doing and LLMNPC_T("%1, %2", LLMNPC_T("nearby"), doing) or LLMNPC_T("nearby")
end

function LLMNPC_Chat:drawWalkie(c)
    local h = self.height
    local top = h - WALKIE_H
    local bodyY = h - BODY_H
    self:box("round6", 50, top, 22, 84, c.outline)
    self:box("round6", 53, top + 3, 16, 78, c.antenna)
    self:box("round6", 38, top + 56, 46, 16, c.outline)
    self:box("round6", 41, top + 59, 40, 10, c.base)
    self:box("round6", 0, bodyY + 56, 14, 52, c.outline)
    self:box("round6", 3, bodyY + 59, 8, 46, c.base)
    self:box("round32", 6, bodyY, WALKIE_W - 10, BODY_H, c.body)
    self:box("round32_line3", 6, bodyY, WALKIE_W - 10, BODY_H, c.outline)
    self:box("round6", 26, bodyY + 9, 200, 12, WHITE, 0.18)
    local cx = 6 + 17 + 52
    local gy = self.panelY + (PANEL_H - 168) / 2
    self:box("round18", cx - 42, gy, 84, 112, c.outline)
    self:box("round18", cx - 39, gy + 3, 78, 106, c.grille)
    for k = 0, 4 do self:drawRect(cx - 27, gy + 22 + k * 16, 54, 7, 1, c.slot[1], c.slot[2], c.slot[3]) end
    local ky = gy + 112 + 14
    self.knob = { x = cx - 21, y = ky, s = 42 }
    local turnable = self:canTune()
    if turnable and self:mouseIn(cx - 25, ky - 4, 50, 50) then self:disc(cx - 25, ky - 4, 50, c.knob, 0.35) end
    self:disc(cx - 21, ky, 42, c.outline)
    self:disc(cx - 18, ky + 3, 36, c.knob)
    local r = self.radio
    local angle = r and (r.channel / 200) * 0.35 or 0
    self:disc(cx + math.sin(angle) * 11 - 3, ky + 21 - math.cos(angle) * 11 - 3, 6, c.outline)
    if r then
        -- Its frequency, on a little screen above the speaker: click it to tune again.
        local label = string.format("%.1f", (r.channel or 0) / 1000)
        local lw = TM:MeasureStringX(UIFont.Small, label) * 0.75 + 12
        local lx, ly = cx - lw / 2, self.panelY - 14
        local over = self:mouseIn(lx, ly, lw, FS * 0.75 + 6)
        self:box("round6", lx, ly, lw, FS * 0.75 + 6, over and c.panel or c.input)
        self:drawTextZoomed(label, lx + 6, ly + 3, 0.75, c.accent[1], c.accent[2], c.accent[3], 1, UIFont.Small)
        self:hit(lx, ly, lw, FS * 0.75 + 6, function()
            self.forceTuner = true
            self.ticks = 0
        end)
        local bx, by = cx - 20, gy - 20
        self:drawRect(bx, by, 40, 14, 1, c.outline[1], c.outline[2], c.outline[3])
        self:drawRect(bx + 40, by + 4, 3, 6, 1, c.outline[1], c.outline[2], c.outline[3])
        local level = math.max(0, math.min(1, r.battery and r.power or 0))
        local fill = level > 0.5 and { 0.55, 0.85, 0.45 } or (level > 0.2 and { 0.95, 0.75, 0.3 } or { 0.95, 0.4, 0.3 })
        if level > 0 then self:drawRect(bx + 2, by + 2, 36 * level, 10, 1, fill[1], fill[2], fill[3]) end
    end
end

function LLMNPC_Chat:drawPortrait(c)
    local x, y = self.panelX + 10, self.panelY + 46 - PORTRAIT
    self:disc(x - 3, y - 3, PORTRAIT + 6, c.panel, c.panelA)
    self:disc(x, y, PORTRAIT, PORTRAIT_RING)
    self:disc(x + 2, y + 2, PORTRAIT - 4, PORTRAIT_FILL)
    if self:drawFace(x + 2, y + 2, PORTRAIT - 4) then return end
    local name = herName()
    self:drawTextCentre(string.sub(name, 1, 1), x + PORTRAIT / 2, y + (PORTRAIT - FL) / 2, c.her[1], c.her[2], c.her[3], 1, UIFont.Large)
end

function LLMNPC_Chat:drawBar(c)
    local radio = self.mode == "radio"
    local px, py = self.panelX, self.panelY
    if radio then self:drawWalkie(c) end
    local ph = self.panelH or PANEL_H
    self:box("round18", px, py, PANEL_W, ph, c.panel, c.panelA)
    if radio then
        self:box("round18_line3", px, py, PANEL_W, ph, c.outline)
    else
        self:box("round18_line", px, py, PANEL_W, ph, c.border)
        self:drawPortrait(c)
    end
    self:drawRect(px + PANEL_W / 2 - 20, py + 5, 40, 4, 1, c.handle[1], c.handle[2], c.handle[3])
    -- Her lines and the box to type in sit in their own lighter area, apart from the top row.
    self:box("round12", px + 8, py + 50, PANEL_W - 16, ph - 58, c.area)

    -- Top row: her portrait (her name over the radio, where there is none), where she is, history,
    -- settings, close.
    local closeX = px + PANEL_W - 10 - BUTTON
    local gearX = closeX - 4 - BUTTON
    local clockX = gearX - 4 - BUTTON
    local personX = clockX - 4 - BUTTON
    local menuX = personX - 4 - BUTTON
    local name = herName()
    local statusX = px + 10 + PORTRAIT + 12
    if radio then
        self:text(name, px + 14, py + 6 + (40 - FM) / 2, c.her, UIFont.Medium)
        statusX = px + 14 + TM:MeasureStringX(UIFont.Medium, name) + 10
    end
    -- Where she is and what she is doing, whole (2026-12-24: "nearby, following you" was cut to "nearby, follo..."):
    -- on two lines when one is too short, and only then shortened.
    local room = (menuX - 8 - statusX) / STATUS_ZOOM
    local rows = wrap(statusText(self), UIFont.Small, room)
    if #rows > 2 then rows = { rows[1], fit(table.concat(rows, " ", 2), UIFont.Small, room) } end
    local sc = self.mode == "none" and LISTEN or c.muted
    local sy = py + 6 + (40 - #rows * STATUS_H) / 2 + (#rows == 1 and 2 or 0)
    for i, row in ipairs(rows) do
        self:drawTextZoomed(row, statusX, sy + (i - 1) * STATUS_H, STATUS_ZOOM, sc[1], sc[2], sc[3], 1, UIFont.Small)
    end
    self:iconButton(menuX, py + 8, BUTTON, "menu", false, c, function()
        LLMNPC_ChatMenu.open(self:getAbsoluteX() + menuX, self:getAbsoluteY() + py + 8 + BUTTON + 2)
    end)
    self:iconButton(personX, py + 8, BUTTON, "person", LLMNPC_Panel ~= nil and LLMNPC_Panel.instance ~= nil, c, function()
        if LLMNPC_Panel then LLMNPC_Panel.toggle() end
    end)
    self:iconButton(clockX, py + 8, BUTTON, "clock", false, c, function() self:setView("history") end)
    self:iconButton(gearX, py + 8, BUTTON, "gear", self.view == "settings", c, function()
        self:setView(self.view == "settings" and "chat" or "settings")
    end)
    self:iconButton(closeX, py + 8, BUTTON, "close", false, c, function() self:close() end)

    if radio and self.radioState ~= "ok" then
        self:drawTuner(c)
        return
    end

    -- Her latest lines, her current one growing as she says it.
    local ix, iy = self.inputX, self.inputY
    local chips, rows = quickLayout(PANEL_W - 28)
    local top, bottom = py + 54, iy - 4 - rows * QUICK_ROW
    local maxLines = math.max(1, math.floor((bottom - top) / LINE_H))
    local lines = self:recentLines(c, PANEL_W - 40, maxLines)
    if #lines == 0 and self.showTip then
        local tip = wrap(tipText(name), UIFont.Small, PANEL_W - 40)
        local ty = bottom - math.min(#tip, maxLines) * LINE_H
        for i = 1, math.min(#tip, maxLines) do
            self:text(tip[i], px + 20, ty, c.muted)
            ty = ty + LINE_H
        end
    end
    local y = bottom - #lines * LINE_H
    for _, line in ipairs(lines) do
        local a = line.alpha or 1
        if line.who then
            self:text(line.who, px + 20, y, line.color, nil, a)
            local rest = string.sub(line.text, #line.who + 2)
            self:text(rest, px + 20 + TM:MeasureStringX(UIFont.Small, line.who) + SPACE, y, c.text, nil, a)
        else
            self:text(line.text, px + 20, y, c.text, nil, a)
        end
        y = y + LINE_H
    end

    -- Quick orders: one click sends the line, as if typed.
    for _, chip in ipairs(chips) do
        local qx, qy, qw, line = ix + 4 + chip.x, iy - (rows - chip.row) * QUICK_ROW + 1, chip.w, chip.line
        local over = self:mouseIn(qx, qy, qw, QUICK_H)
        self:box("pill", qx, qy, qw, QUICK_H, over and c.buttonOn or c.button)
        self:box("pill_line", qx, qy, qw, QUICK_H, over and c.accent or c.border)
        self:text(chip.label, qx + QUICK_PAD / 2, qy + (QUICK_H - FS) / 2, over and c.text or c.muted)
        self:hit(qx, qy, qw, QUICK_H, function() self:sendQuick(line) end)
    end

    -- The box to type in, with the mic and send.
    local iw = PANEL_W - 32
    self:box("pill", ix, iy, iw, INPUT_H, c.input)
    self:box("pill_line", ix, iy, iw, INPUT_H, c.border)
    local sendX = ix + iw - 5 - SMALL
    local micX = sendX - 4 - SMALL
    local state = VoiceInput and VoiceInput.status() or "idle"
    local listening = state == "listening"
    if self.entry:getText() == "" and not self.entry:isFocused() or listening or state == "working" then
        local hint, hc = (radio and LLMNPC_T("Say over the radio") or LLMNPC_T("Say something to %1", name)), c.muted
        local note = LLMNPC_Chat.voiceNote()
        if listening then
            hint, hc = LLMNPC_T("Listening... let go to send"), LISTEN
        elseif state == "working" then
            hint, hc = LLMNPC_T("Writing down what you said..."), c.muted
        elseif note then
            hint, hc = note, LISTEN
        end
        if self.entry:getText() == "" then self:text(fit(hint, UIFont.Small, micX - ix - 20), ix + 14, iy + (INPUT_H - FS) / 2, hc) end
    end
    if listening then
        local level = VoiceInput.level() or 0
        local halo = SMALL + 4 + level * 14
        self:disc(micX + SMALL / 2 - halo / 2, iy + 5 + SMALL / 2 - halo / 2, halo, LISTEN, 0.35)
        self:disc(micX, iy + 5, SMALL, LISTEN)
        self:icon("mic", micX + SMALL / 2, iy + 5 + SMALL / 2, 18, c.dark)
    else
        local over = self:mouseIn(micX, iy + 5, SMALL, SMALL)
        if over then self:disc(micX, iy + 5, SMALL, c.button) end
        self:icon("mic", micX + SMALL / 2, iy + 5 + SMALL / 2, 18, over and c.text or c.icon)
    end
    self:hit(micX, iy + 5, SMALL, SMALL, function() LLMNPC_Chat.toggleListening() end)
    self:disc(sendX, iy + 5, SMALL, c.accent)
    self:icon("send", sendX + SMALL / 2, iy + 5 + SMALL / 2, 16, c.dark)
    self:hit(sendX, iy + 5, SMALL, SMALL, function() self:send() end)

    -- Pointing, as a tag above the panel: only that the mode is on. What is meant is the ring and the highlight in
    -- the world, not a name here (2026-12-22: "highlight is enough. Just keep 'Pointing mode on' somewhere").
    local pointing = link() and link().pointing and link().pointing()
    local aiming = link() and link().aiming and link().aiming()
    if aiming or (pointing and pointing ~= "") then
        local label = LLMNPC_T("Pointing mode on")
        local w = TM:MeasureStringX(UIFont.Small, label) + 42
        local tx, ty = px + PANEL_W - w, py - 34
        self:box("round12", tx, ty, w, 28, c.panel, 0.94)
        self:box("round12_line", tx, ty, w, 28, TAG_LINE)
        self:text(label, tx + 12, ty + (28 - FS) / 2, TAG)
        self:icon("close", tx + w - 16, ty + 14, 12, TAG)
        self:hit(tx + w - 28, ty, 28, 28, function() link().clearPointing() end)
    end
end

-- The walkie-talkie's screen until she can be heard: off, flat, out of range, or the tuning game:
-- turn the knob (drag it, or scroll) until the signal is hers. The signal grows within 3 MHz of her
-- channel; her channel is between 100 and 110 MHz.
function LLMNPC_Chat:drawTuner(c)
    local px, py = self.panelX, self.panelY
    local x0, y0 = px + 20, py + 60
    local r = self.radio or {}
    local state = self.radioState
    local function lines(list, color)
        local y = y0
        for _, line in ipairs(list) do
            self:text(fit(line, UIFont.Small, PANEL_W - 40), x0, y, color or c.text)
            y = y + LINE_H
        end
        return y
    end
    if state == "off" then
        local y = lines({ LLMNPC_T("Your walkie-talkie is off.") })
        local label = LLMNPC_T("Turn it on")
        local bw = TM:MeasureStringX(UIFont.Small, label) + 44
        self:box("pill", x0, y + 10, bw, 44, c.accent)
        self:drawTextCentre(label, x0 + bw / 2, y + 10 + (44 - FS) / 2, c.dark[1], c.dark[2], c.dark[3], 1, UIFont.Small)
        self:hit(x0, y + 10, bw, 44, function()
            link().turnOnRadio()
            self.ticks = 0
        end)
        return
    end
    if state == "dead" then
        lines({ r.battery and LLMNPC_T("The battery is dead.") or LLMNPC_T("There is no battery in it."),
            LLMNPC_T("Right-click the walkie-talkie to put a fresh one in.") })
        return
    end
    if state == "far" then
        lines({ LLMNPC_T("No signal: she is out of range,"), LLMNPC_T("or her walkie-talkie is off.") }, c.muted)
        return
    end
    local channel = r.channel or 0
    local entry, strength = signal(r)
    if entry and entry.channel == channel then
        self:text(string.format("%.1f MHz", channel / 1000), x0, y0 - 4, c.text, UIFont.Large)
        self:text(LLMNPC_T("%1's channel", entry.name), x0, y0 + FL + 2, c.accent)
        local label = LLMNPC_T("Talk")
        local bw = TM:MeasureStringX(UIFont.Small, label) + 44
        local by = py + PANEL_H - 16 - 44
        self:box("pill", x0, by, bw, 44, c.accent)
        self:drawTextCentre(label, x0 + bw / 2, by + (44 - FS) / 2, c.dark[1], c.dark[2], c.dark[3], 1, UIFont.Small)
        self:hit(x0, by, bw, 44, function()
            self.forceTuner = false
            self.ticks = 0
        end)
        return
    end
    self:text(string.format("%.1f MHz", channel / 1000), x0, y0 - 4, c.text, UIFont.Large)
    local barsX = px + PANEL_W - 20 - 5 * 14
    for i = 1, 5 do
        local h = 10 + i * 7
        local lit = strength * 5 >= i - 0.5
        local bc = lit and c.accent or c.border
        self:drawRect(barsX + (i - 1) * 14, y0 + FL - 8 - h, 9, h, 1, bc[1], bc[2], bc[3])
    end
    local heard = strength > 0.75 and LLMNPC_T("A voice, breaking up...") or (strength > 0.4 and LLMNPC_T("Something faint under the static") or LLMNPC_T("Only static"))
    self:text(heard, x0, y0 + FL + 2, strength > 0.4 and c.accent or c.muted)
    local by = py + PANEL_H - 16 - BUTTON
    self:text(fit(LLMNPC_T("Scroll or turn the knob"), UIFont.Small, PANEL_W - 140), x0, by + (BUTTON - FS) / 2, c.muted)
    local upX = px + PANEL_W - 20 - BUTTON
    self:iconButton(upX - 6 - BUTTON, by, BUTTON, "back", false, c, function() self:tuneTo(channel - 200) end)
    self:iconButton(upX, by, BUTTON, "send", false, c, function() self:tuneTo(channel + 200) end)
end

-- The settings card, above the bar.
function LLMNPC_Chat:drawSettings(c)
    local x, y, w = self.panelX, 0, PANEL_W
    local h = self:settingsHeight()
    self:box("round18", x, y, w, h, c.card, c.cardA)
    self:box("round18_line", x, y, w, h, c.border)
    local current, talkNote, fightNote, footer, weapon, weaponNote = self:settingsNotes()
    local rowY = y + 16
    local function row(label, choices, chosen, note, pick)
        self:text(label, x + 18, rowY, c.text)
        local ty = rowY + FS + 8
        self:box("pill", x + 18, ty, w - 36, 52, c.input)
        local segW = (w - 36 - 8) / #choices
        for i, choice in ipairs(choices) do
            local sx = x + 18 + 4 + (i - 1) * segW
            local on = choice[1] == chosen
            if on then
                self:box("pill", sx, ty + 4, segW, 44, c.accent)
            elseif self:mouseIn(sx, ty + 4, segW, 44) then
                self:box("pill", sx, ty + 4, segW, 44, c.button)
            end
            local tc = on and c.dark or c.icon
            self:drawTextCentre(LLMNPC_T(choice[2]), sx + segW / 2, ty + 4 + (44 - FS) / 2, tc[1], tc[2], tc[3], 1, UIFont.Small)
            self:hit(sx, ty + 4, segW, 44, function()
                pick(choice[1])
                self:layout()   -- the note under it may take more or fewer lines
            end)
        end
        local ly = ty + 52 + 8
        for _, line in ipairs(note) do
            self:text(line, x + 18, ly, c.muted)
            ly = ly + LINE_H
        end
        rowY = ly + 14
    end
    row(LLMNPC_T("How much she talks"), TALK, current.talk, talkNote, function(name) if link() then link().setTalk(name) end end)
    row(LLMNPC_T("How she fights"), FIGHT, current.fight, fightNote, function(name) if link() then link().setFight(name) end end)
    row(LLMNPC_T("What she fights with"), WEAPON, weapon, weaponNote, function(name) if link() and link().setWeapon then link().setWeapon(name) end end)
    for _, line in ipairs(footer) do
        self:text(line, x + 18, rowY, c.muted, UIFont.Small, 0.85)
        rowY = rowY + LINE_H
    end
end

-- The history, in place of the bar ---------------------------------------------------------------

function LLMNPC_Chat:historyItems(c)
    local history = link() and link().history() or {}
    local speaking = link() and link().speaking and link().speaking()
    -- The newest line too: once the history is full its count stays the same, and the list stopped updating
    -- at 200 messages (a player's report, 2026-12-31).
    local newest = history[#history]
    local key = #history .. ":" .. tostring(speaking and #speaking or 0) .. ":" .. self.width
        .. ":" .. tostring(newest and newest.at)
    if self.historyKey == key then return self.historyCache end
    local items, lastDay = {}, nil
    local entries = {}
    for _, e in ipairs(history) do entries[#entries + 1] = e end
    if speaking and speaking ~= "" then entries[#entries + 1] = { who = "her", text = speaking .. " ...", typing = true } end
    for _, e in ipairs(entries) do
        if e.day and e.day ~= lastDay then
            items[#items + 1] = { sep = LLMNPC_T("Day %1", e.day), h = FS + 6 + 10 }
            lastDay = e.day
        end
        local lines = wrap(e.text, UIFont.Small, math.floor((self.width - 36) * 0.72) - 28)
        local widest = 0
        for _, l in ipairs(lines) do widest = math.max(widest, TM:MeasureStringX(UIFont.Small, l)) end
        local meta = {}
        if e.time then meta[#meta + 1] = e.time end
        if e.radio then meta[#meta + 1] = LLMNPC_T("radio") end
        if e.pointing and e.pointing ~= "" then meta[#meta + 1] = LLMNPC_T("pointing at %1", e.pointing) end
        local metaText = table.concat(meta, " - ")
        local bh = #lines * LINE_H + 14
        items[#items + 1] = { you = e.who == "you", lines = lines, bw = widest + 28, bh = bh, meta = metaText,
            h = bh + (metaText ~= "" and (FS + 3) or 0) + 10 }
    end
    self.historyKey, self.historyCache = key, items
    return items
end

function LLMNPC_Chat:drawHistory(c)
    local w, h = self.width, self.height
    self:box("round18", 0, 0, w, h, c.card, c.cardA)
    self:box("round18_line", 0, 0, w, h, c.border)
    -- The edge the mouse can stretch, lit while it is there or being dragged.
    local edge = self.resizing or (self:isMouseOver() and self:edgeAt(self:getMouseX(), self:getMouseY()))
    if edge == "top" or edge == "corner" then self:box("round6", 16, 0, w - 32, 4, c.accent, 0.9) end
    if edge == "right" or edge == "corner" then self:box("round6", w - 4, 16, 4, h - 32, c.accent, 0.9) end
    self:iconButton(8, 7, BUTTON, "back", false, c, function() self:setView("chat") end)
    self:text(LLMNPC_T("Earlier with %1", herName()), 54, 7 + (BUTTON - FM) / 2, c.text, UIFont.Medium)
    local top, bottom = 52, h - 12
    local visible = bottom - top
    local items = self:historyItems(c)
    local total = 0
    for _, item in ipairs(items) do total = total + item.h end
    local most = math.max(0, total - visible)
    self.scroll = math.max(0, math.min(most, self.scroll))
    local y = top + (visible - total) + self.scroll
    if total <= visible then y = top + (visible - total) end
    self:setStencilRect(0, top, w, visible)
    if #items == 0 then
        self:text(LLMNPC_T("Nothing said yet."), 18, top + 8, c.muted)
    end
    for _, item in ipairs(items) do
        if y + item.h >= top and y <= bottom then
            if item.sep then
                local sw = TM:MeasureStringX(UIFont.Small, item.sep) + 24
                self:box("round8", (w - sw) / 2, y, sw, FS + 6, c.sep)
                self:drawTextCentre(item.sep, w / 2, y + 3, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
            else
                local bx = item.you and (w - 18 - item.bw) or 18
                self:box("round12", bx, y, item.bw, item.bh, item.you and c.youBubble or c.herBubble)
                local ly = y + 7
                for _, line in ipairs(item.lines) do
                    self:text(line, bx + 14, ly, c.text)
                    ly = ly + LINE_H
                end
                if item.meta ~= "" then
                    local mw = TM:MeasureStringX(UIFont.Small, item.meta)
                    local mx = item.you and (w - 18 - mw) or 18
                    self:text(item.meta, mx, y + item.bh + 2, c.muted, UIFont.Small, 0.85)
                end
            end
        end
        y = y + item.h
    end
    self:clearStencilRect()
end

function LLMNPC_Chat:prerender()
    self.hits = {}
    local c = self:colors()
    if self.view == "history" then
        self:drawHistory(c)
        return
    end
    if self.view == "settings" then self:drawSettings(c) end
    self:drawBar(c)
end

function LLMNPC_Chat:render()
end

function LLMNPC_Chat:close()
    -- A microphone opened by a click stays open until the next click: closing the chat ends it, nothing is sent.
    if VoiceInput and VoiceInput.status() == "listening" then VoiceInput.cancel() end
    if link() and link().setRadioOpen then link().setRadioOpen(false) end
    if self.staticSound then
        pcall(stop, self.staticSound, self.staticUI)
        self.staticSound = nil
    end
    self.entry:unfocus()
    self:setVisible(false)
    self:removeFromUIManager()
    LLMNPC_Chat.instance = nil
end

-- Opening and closing ----------------------------------------------------------------------------

-- Opens the bar (or brings it back) with the cursor in the box, unless quiet (voice).
function LLMNPC_Chat.open(pointing, quiet)
    -- Locked until she first calls out to him (the start, 2026-11-28).
    if LLMNPC_Story and LLMNPC_Story.met and not LLMNPC_Story.met() then return nil end
    local window = LLMNPC_Chat.instance
    if not window then
        window = LLMNPC_Chat:new()
        window:initialise()
        window:addToUIManager()
        LLMNPC_Chat.instance = window
    end
    window:setVisible(true)
    window:bringToTop()
    if window.view ~= "chat" then window:setView("chat") end
    pcall(function()
        local record = ModData.getOrCreate("LLMNPC")
        if (record.tipOpens or 0) < TIP_OPENS and not window.tipCounted then
            record.tipOpens = (record.tipOpens or 0) + 1
            window.tipCounted = true
            window.showTip = true
        end
    end)
    if link() and link().clearUnread then link().clearUnread() end
    LLMNPC_ChatPill.hide()
    if not quiet then window.entry:focus() end
    if window.viaRadio then
        window.viaRadio = false
        window.ticks = 0
        if link() and link().setRadioOpen then link().setRadioOpen(false) end
    end
    return window
end

-- From the walkie-talkie in the inventory: the bar as the radio, even beside her.
function LLMNPC_Chat.openRadio()
    local window = LLMNPC_Chat.open(nil)
    if not window then return nil end
    window.viaRadio = true
    window.ticks = 0
    if link() and link().setRadioOpen then link().setRadioOpen(true) end
    return window
end

-- The key: opens the bar, or shuts it. (The game sends no key events while the player is typing.)
function LLMNPC_Chat.toggle()
    local window = LLMNPC_Chat.instance
    -- Open but the keys with the game (after a line was sent): the chat key puts him back in the box.
    if window and window:isVisible() and window.view == "chat" and window.entry:isVisible() and not window.entry:isFocused() then
        window.entry:focus()
    elseif window then
        window:close()
    else
        LLMNPC_Chat.open(nil)
    end
end

-- Voice ------------------------------------------------------------------------------------------

local note, noteUntil = nil, 0
local NOTES = { ["nothing heard"] = "Didn't catch that.", ["no microphone found"] = "No microphone found." }
local NOTE_MS = 4000

function LLMNPC_Chat.voiceNote()
    if note and getTimestampMs() < noteUntil then return note end
    return nil
end

local function setNote(why)
    note = LLMNPC_T(NOTES[why] or why)
    noteUntil = getTimestampMs() + math.max(NOTE_MS, #note * 60)
end

-- How the player opens the bar, in words: "Mouse 5 or G" by default.
function LLMNPC_Chat.openKeyName()
    local key = LLMNPC_Options and LLMNPC_Options.chatKey and LLMNPC_Options.chatKey() or Keyboard.KEY_G
    local name = key and key > 0 and keyName(key) or nil
    -- a bare "," read as a cut-off line (2026-11-29): punctuation keys by name
    local names = { COMMA = "the comma key (,)", PERIOD = "the period key (.)", SLASH = "the slash key (/)",
        SEMICOLON = "the semicolon key (;)", APOSTROPHE = "the apostrophe key (')" }
    if name then name = names[name] and LLMNPC_T(names[name]) or name end
    local mouse = LLMNPC_Chat.mouseOpens()
    if mouse and name then return LLMNPC_T("Mouse 5 or %1", name) end
    return mouse and LLMNPC_T("Mouse 5") or (name or LLMNPC_T("the chat key"))
end

-- The keys that open the bar as they are bound now, as they read on the key cap: { "Mouse 5", "G" } by default.
-- For notices that draw them as keys (2026-11-29).
function LLMNPC_Chat.openKeys()
    local out = {}
    if LLMNPC_Chat.mouseOpens() then out[#out + 1] = LLMNPC_T("Mouse 5") end
    local key = LLMNPC_Options and LLMNPC_Options.chatKey and LLMNPC_Options.chatKey() or Keyboard.KEY_G
    local name = key and key > 0 and keyName(key) or nil
    if name then
        local caps = { COMMA = ",", PERIOD = ".", SLASH = "/", SEMICOLON = ";", APOSTROPHE = "'", MINUS = "-",
            EQUALS = "=", LBRACKET = "[", RBRACKET = "]", BACKSLASH = "\\", GRAVE = "`" }
        out[#out + 1] = caps[name] or name
    end
    return out
end

-- Mouse 5 opens the bar too, unless it is the talk button.
function LLMNPC_Chat.mouseOpens()
    if not (LLMNPC_Options and LLMNPC_Options.chatMouse and LLMNPC_Options.chatMouse()) then return false end
    local _, mouse = LLMNPC_Options.talkWith()
    return mouse ~= 4
end

function LLMNPC_Chat.talkKeyName()
    local key, mouse = nil, nil
    if LLMNPC_Options and LLMNPC_Options.talkWith then key, mouse = LLMNPC_Options.talkWith() end
    local name = key and keyName(key) or nil
    if mouse and name then return LLMNPC_T(mouse == 4 and "Mouse 5 or %1" or "Mouse 4 or %1", name) end
    if mouse then return LLMNPC_T(mouse == 4 and "Mouse 5" or "Mouse 4") end
    return name or LLMNPC_T("the mic button")
end

function LLMNPC_Chat.startListening()
    if not VoiceInput then return end
    if not LLMNPC_Chat.instance and not LLMNPC_Chat.open(nil, true) then return end
    local why = VoiceInput.start()
    if why ~= "" then setNote(why) end
end

function LLMNPC_Chat.toggleListening()
    if not VoiceInput then return end
    if VoiceInput.status() == "listening" then
        VoiceInput.stop()
    else
        LLMNPC_Chat.startListening()
    end
end

local talkWasDown = false
local openWasDown = false

local function talkDown()
    if not LLMNPC_Options or not LLMNPC_Options.talkWith then return false end
    local key, mouse = LLMNPC_Options.talkWith()
    if mouse then
        local ok, down = pcall(isMouseButtonDown, mouse)
        if ok and down == true then return true end
    end
    -- false while he types in any text box (the game's own rule): there Caps Lock is only Caps Lock
    return key ~= nil and isKeyDown(key)
end

local function onTick()
    if not VoiceInput then return end
    if not LLMNPC_Base.player() then   -- dead or leaving: no open microphone, no late message
        if VoiceInput.status() ~= "idle" then VoiceInput.cancel() end
        talkWasDown = false
        return
    end
    local down = talkDown() and not isGamePaused()
    if down and not talkWasDown then
        LLMNPC_Chat.startListening()
    elseif talkWasDown and not down and VoiceInput.status() == "listening" then
        VoiceInput.stop()
    end
    talkWasDown = down
    local open = false
    if LLMNPC_Chat.mouseOpens() and not isGamePaused() then
        local ok, d = pcall(isMouseButtonDown, 4)
        open = ok and d == true
    end
    if open and not openWasDown then LLMNPC_Chat.toggle() end
    openWasDown = open
    local state = VoiceInput.status()
    if state == "heard" then
        local text = VoiceInput.take()
        if text ~= "" and link() then LLMNPC_Talk.send(text) end
    elseif state == "error" then
        setNote(VoiceInput.why())
        VoiceInput.take()
    end
    LLMNPC_ChatPill.refresh()
end

-- Once, even when the file is reloaded while testing.
if LLMNPC_ChatTick then Events.OnTick.Remove(LLMNPC_ChatTick) end
LLMNPC_ChatTick = onTick
-- What is being typed is covered too, and borrowed glyphs are put in place once their pictures have loaded.
local function fontTick()
    if not NpcFonts then return end
    if LLMNPC_Text.sample() then NpcFonts.cover(LLMNPC_Text.sample()) end   -- the mod's own texts
    local w = LLMNPC_Chat.instance
    if w and w.entry and w.entry:isFocused() then NpcFonts.cover(w.entry:getText()) end
    NpcFonts.pump()
end
if LLMNPC_FontTick then Events.OnTick.Remove(LLMNPC_FontTick) end
LLMNPC_FontTick = fontTick
Events.OnTick.Add(fontTick)
-- In the main menu too: the key is set up there, before any world is loaded, and the game's own Chinese font lacks
-- characters its menus use as well.
if LLMNPC_FontMenuTick then Events.OnFETick.Remove(LLMNPC_FontMenuTick) end
LLMNPC_FontMenuTick = fontTick
Events.OnFETick.Add(fontTick)
Events.OnTick.Add(onTick)
-- A recording never outlives its world: what was being said in one save is not sent in the next, and the
-- microphone is not left open in the main menu.
local function dropVoice() if VoiceInput then VoiceInput.cancel() end end
if LLMNPC_DropVoice then
    Events.OnGameStart.Remove(LLMNPC_DropVoice)
    Events.OnMainMenuEnter.Remove(LLMNPC_DropVoice)
    Events.OnPlayerDeath.Remove(LLMNPC_DropVoice)
end
LLMNPC_DropVoice = dropVoice
Events.OnGameStart.Add(dropVoice)
Events.OnMainMenuEnter.Add(dropVoice)
Events.OnPlayerDeath.Add(dropVoice)

-- The pill shown while the bar is shut and she has said something since ---------------------------

local PILL_H = math.max(64, FM + FS + 22)

function LLMNPC_ChatPill:new(x, y)
    local o = ISPanel.new(self, x, y, 260, PILL_H)
    o.background = false
    o.count = 0
    return o
end

function LLMNPC_ChatPill:prerender()
    local c = NEAR
    local name = herName()
    local line = LLMNPC_T(self.count == 1 and "%1 new line - %2 to open" or "%1 new lines - %2 to open", self.count, LLMNPC_Chat.openKeyName())
    local size = PILL_H - 16
    local textX = 8 + size + 14
    local w = textX + math.max(TM:MeasureStringX(UIFont.Medium, name), TM:MeasureStringX(UIFont.Small, line)) + 22
    if w ~= self.width then self:setWidth(w) end
    LLMNPC_Chat.box(self, "pill", 0, 0, w, PILL_H, c.panel, c.panelA)
    LLMNPC_Chat.box(self, "pill_line", 0, 0, w, PILL_H, c.border)
    LLMNPC_Chat.disc(self, 8, 8, size, PORTRAIT_RING)
    LLMNPC_Chat.disc(self, 10, 10, size - 4, PORTRAIT_FILL)
    local still = LLMNPC_Chat.restingFace()
    if still then
        self:drawTextureScaled(still, 10, 10, size - 4, size - 4, 1, 1, 1, 1)
    else
        self:drawTextCentre(string.sub(name, 1, 1), 8 + size / 2, 8 + (size - FM) / 2, c.her[1], c.her[2], c.her[3], 1, UIFont.Medium)
    end
    local count = tostring(self.count)
    local bh = FS + 6
    local bw = math.max(bh, TM:MeasureStringX(UIFont.Small, count) + 14)
    local bx, by = 8 + size - bw * 0.7, 2
    LLMNPC_Chat.box(self, "round8", bx - 2, by - 2, bw + 4, bh + 4, c.panel)
    LLMNPC_Chat.box(self, "round8", bx, by, bw, bh, c.accent)
    self:drawTextCentre(count, bx + bw / 2, by + 3, c.dark[1], c.dark[2], c.dark[3], 1, UIFont.Small)
    local ty = (PILL_H - (FM + FS + 2)) / 2
    self:drawText(name, textX, ty, c.her[1], c.her[2], c.her[3], 1, UIFont.Medium)
    self:drawText(line, textX, ty + FM + 2, c.muted[1], c.muted[2], c.muted[3], 1, UIFont.Small)
end

function LLMNPC_ChatPill:onMouseUp()
    LLMNPC_Chat.open(nil)
    return true
end

function LLMNPC_ChatPill.hide()
    local pill = LLMNPC_ChatPill.instance
    if pill then
        pill:setVisible(false)
        pill:removeFromUIManager()
        LLMNPC_ChatPill.instance = nil
    end
end

function LLMNPC_ChatPill.refresh()
    local count = link() and link().unread and link().unread() or 0
    local wanted = LLMNPC_Options and LLMNPC_Options.notifyWhenShut and LLMNPC_Options.notifyWhenShut()
    if LLMNPC_Chat.instance or count == 0 or not wanted then
        LLMNPC_ChatPill.hide()
        return
    end
    local pill = LLMNPC_ChatPill.instance
    if not pill then
        local x, bottom = LLMNPC_Chat.savedPlace()
        pill = LLMNPC_ChatPill:new(x, bottom - PILL_H)
        pill:initialise()
        pill:addToUIManager()
        LLMNPC_ChatPill.instance = pill
    end
    pill.count = count
end
