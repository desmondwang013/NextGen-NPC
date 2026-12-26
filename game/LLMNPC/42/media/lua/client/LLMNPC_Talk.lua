-- Who the chat box talks to (2026-12-22: "make sure the current chat box can be switched to another player...
-- so that chats get sent to different characters (or public)"). The address book behind the chat: each character in
-- the game registers here, the chat box sends through Talk.send, and whatever control switches who is addressed (an
-- arrow on the portrait, a key, a menu: not drawn yet) calls Talk.next or Talk.set and redraws from Talk.current.
-- With one character, as today, every line goes to her and nothing looks different.
--
-- A character's entry (Talk.register(id, entry)):
--   name()            her name now (a card may rename her)
--   send(text)        the player says this to her alone (his line over his head, then her brain)
--   hear(text, how)   she hears a line not said to her alone; how = "public" (said to everyone in earshot)
--   here()            optional: true while she is in the game and can be talked to

LLMNPC_Talk = LLMNPC_Talk or { byId = {}, to = nil }
local Talk = LLMNPC_Talk

Talk.PUBLIC = "public"

function Talk.register(id, entry)
    Talk.byId[id] = entry
    if not Talk.to or (Talk.to ~= Talk.PUBLIC and not Talk.byId[Talk.to]) then Talk.to = id end
end

function Talk.unregister(id)
    Talk.byId[id] = nil
    if Talk.to == id then Talk.to = nil end
end

-- The characters that can be addressed now, by id order: { { id =, name = }, ... }.
function Talk.characters()
    local list = {}
    for id, entry in pairs(Talk.byId) do
        if not entry.here or entry.here() then list[#list + 1] = { id = id, name = entry.name and entry.name() or id } end
    end
    table.sort(list, function(a, b) return a.id < b.id end)
    return list
end

-- Everything the switch steps through: each character, then "everyone" once there are two or more to hear it.
function Talk.targets()
    local list = Talk.characters()
    if #list > 1 then list[#list + 1] = { id = Talk.PUBLIC, name = "Everyone", public = true } end
    return list
end

-- Who the chat box addresses now: one of Talk.targets(), or nil when there is nobody.
function Talk.current()
    local list = Talk.targets()
    for _, target in ipairs(list) do
        if target.id == Talk.to then return target end
    end
    Talk.to = list[1] and list[1].id or nil
    return list[1]
end

-- Addresses this character (or Talk.PUBLIC). False when it is not one of the targets. onSwitch, when set by the chat
-- box, is told so it can show the new portrait and history.
function Talk.set(id)
    for _, target in ipairs(Talk.targets()) do
        if target.id == id then
            local changed = Talk.to ~= id
            Talk.to = id
            if changed and Talk.onSwitch then pcall(Talk.onSwitch, target) end
            return true
        end
    end
    return false
end

-- The next target (step 1) or the one before (step -1), round and round: what an arrow on the portrait calls.
function Talk.next(step)
    local list = Talk.targets()
    if #list == 0 then return nil end
    local at = 1
    for i, target in ipairs(list) do
        if target.id == Talk.to then at = i end
    end
    local target = list[(at - 1 + (step or 1)) % #list + 1]
    Talk.set(target.id)
    return target
end

-- The player says this in the chat box: to whoever is addressed, or (to = an id or Talk.PUBLIC) to someone named.
-- Public: his line shows over his head once and every character hears it as said to all.
function Talk.send(text, to)
    if not text or text == "" then return false end
    if to then
        if to ~= Talk.PUBLIC and not Talk.byId[to] then return false end
    else
        local target = Talk.current()
        to = target and target.id
    end
    if not to then return false end
    if to ~= Talk.PUBLIC then
        Talk.byId[to].send(text)
        return true
    end
    local me = LLMNPC_Base and LLMNPC_Base.player()
    if me then me:addLineChatElement(text) end
    for _, who in ipairs(Talk.characters()) do
        local entry = Talk.byId[who.id]
        local ok, why = pcall(entry.hear or entry.send, text, "public")
        if not ok then print("[LLMNPC] talk to " .. who.id .. " failed: " .. tostring(why)) end
    end
    return true
end
