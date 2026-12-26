-- Character packs (2026-12-09: "I want this to be a framework... later characters much easier"). Everything one
-- character has that another would not (starting skills and gear, personal events, quests) lives in her pack; the
-- mod's core asks the pack through hooks and never names a character. A pack is chosen by the character card
-- option (empty: the character mod that is on). Register one with LLMNPC_Packs.register(id, pack); a character mod
-- is its pack file, its card (media/llmnpc/cards/<id>.json) and its art: see the NextGen NPC - Amy mod.
--   name = "Amy"                          her forename, until her card is read
--   look = { version, female, outfit, off, wear, body, byMod, mods }   her body and starting clothes (LLMNPC_Bridge)
--
-- A pack may have:
--   skills = { Strength = 6, ... }        starting skill levels for a new companion
--   weapon = "Base.BaseballBat"           what she starts holding
--   onSpawn(npc)                          after a new companion is made
--   onEverySecond(npc, player)            once a real second, while she is with him
--   onJob(npc, job, phase)                a job starts or ends ("start", "done", "failed"): job is the Work kind
--   onGift(npc, player, item) -> true     he gave her something; true: the pack handled it
--   keepsakes(npc, first) -> { item, ... } the few things she carries that are hers to refuse (supplies are shared);
--                                           first: once per save, for what she set out with
--   likes(npc, item) -> true              a thing she is glad to be handed, gift or not
--   sharesBed(npc, player) -> true        she sleeps in his bed with him at home (LLMNPC_Bed); else never his bed
--   beforeSleep(npc, player, bed, proceed) -> true   hold his lying down for a moment of hers; call proceed() after
--   beforeSelfBandage(npc, player, action) -> true   he is about to bandage himself; she takes the moment (LLMNPC_Moments)
--   herMenu(npc, player, context)         his right-click menu on her (awake, not down): the pack's own options
--   art = "amy"                           her chat faces: media/ui/LLMNPC/<art>/<mood>_<layer>.png (scripts/bake_portrait.py)
--   busts = { neutral = path, ... }       her big portraits for the event window (LLMNPC_Choice), by face
--   bustStandIns = { scared = "neutral" } a face with no portrait of its own shows this one's
--   story = { ASK_NAME = "...", ... }     her own lines for the start (LLMNPC_Story.applyPack)

LLMNPC_Packs = LLMNPC_Packs or { byId = {} }
local Packs = LLMNPC_Packs

function Packs.register(id, pack)
    Packs.byId[string.lower(id)] = pack
end

-- Asked many times a frame (faces, hooks, once per item she carries), and reading the options is slow: with 75
-- things on her, packing her bag froze the game for a second every four (2026-12-23). The answer is kept two seconds.
local idAt, idNow = nil, nil

function Packs.id()
    local now = getTimestampMs()
    if idAt and now - idAt < 2000 then return idNow end
    idAt, idNow = now, Packs.readId()
    return idNow
end

function Packs.readId()
    local card = ""
    if LLMNPC_Options and LLMNPC_Options.get then
        local ok, s = pcall(LLMNPC_Options.get)
        if ok and s and s.card then card = s.card end
    end
    card = string.lower(card):gsub("%.json$", "")
    if card ~= "" then return card end
    -- No card named: the character mod that is on (the first by name when there are several). None: nil, and the
    -- framework makes nobody (2026-12-22: the framework and each character are separate mods).
    local first = nil
    for id in pairs(Packs.byId) do
        if not first or id < first then first = id end
    end
    return first
end

-- The pack of the companion in this game, or an empty one.
function Packs.current()
    local id = Packs.id()
    return id and Packs.byId[id] or {}
end

-- The folder of her chat faces under media/ui/LLMNPC.
function Packs.art()
    return Packs.current().art or Packs.id() or "none"
end

-- Her big portrait for a face: its own, the stand-in's, else her neutral one (nil: the pack has none).
function Packs.bust(face)
    local busts = Packs.current().busts or {}
    face = face or "neutral"
    local stand = (Packs.current().bustStandIns or {})[face]
    return busts[face] or (stand and busts[stand]) or busts.neutral
end

-- Calls a hook of the current pack; never lets a pack error reach the core. Returns the hook's first result.
function Packs.call(hook, ...)
    local fn = Packs.current()[hook]
    if type(fn) ~= "function" then return nil end
    local ok, result = pcall(fn, ...)
    if not ok then print("[LLMNPC] pack " .. tostring(Packs.id()) .. " " .. hook .. " failed: " .. tostring(result)) return nil end
    return result
end

-- Tells her brain something about her, in plain words ("he just gave you a cigarette and you smoked it"). answer:
-- she reacts now, as to his words (a gift, a find); otherwise a remark that waits its turn.
Packs.n = Packs.n or 0
Packs.last = Packs.last or ""
-- A scene of the pack's is under way: her brain's orders that would move her or set her to a job wait (the bridge
-- lets only her words and looks through). The pack sets it at the scene's start and clears it at its end.
Packs.holding = false
function Packs.hold(on)
    Packs.holding = on == true
end

function Packs.tell(text, answer)
    Packs.n = Packs.n + 1
    local hex = (tostring(text):gsub(".", function(c) return string.format("%02x", string.byte(c)) end))
    Packs.last = Packs.n .. ":" .. (answer and "a" or "r") .. ":" .. hex
end

-- Lasting facts her brain sees every turn, from the pack's facts(npc, player) hook: a list of short lines.
function Packs.factsHex()
    local ok, lines = pcall(Packs.call, "facts", nil, LLMNPC_Base.player())
    if not ok or type(lines) ~= "table" or #lines == 0 then return "" end
    local text = "- " .. table.concat(lines, "\n- ")
    return (text:gsub(".", function(c) return string.format("%02x", string.byte(c)) end))
end

-- A scene in the choice window (LLMNPC_Choice): for each beat, her brain is told it (as his words, so she answers
-- now), "..." shows until her line comes, her line shows, and a click goes to the next beat. After the last:
-- the window closes and onDone(). Her lines are short (320 characters at most), so a long moment is several beats.
-- A scene with the weeping face lets her chat portrait weep too while it lasts (and a minute after).
function Packs.scene(face, beats, onDone)
    if not LLMNPC_Choice or not LLMNPC_Choice.await then return false end
    if face == "weeping" then Packs.weepUntil = getTimestampMs() + (#beats * 30 + 60) * 1000 end
    Packs.hold(true)
    local function beat(i)
        if i > #beats then
            if face == "weeping" then Packs.weepUntil = getTimestampMs() + 60000 end
            Packs.hold(false)
            LLMNPC_Choice.close()
            if onDone then pcall(onDone) end
            return
        end
        Packs.tell(beats[i], true)
        LLMNPC_Choice.await(face, function() beat(i + 1) end, 30000)
    end
    beat(1)
    return true
end
