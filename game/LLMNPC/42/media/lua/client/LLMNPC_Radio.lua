-- Radio channels of NextGen NPC characters (2026-11-12): each character has a channel, and a
-- player's two-way radio tuned to it talks to that character. Characters register here; her chat bar's
-- walkie-talkie tunes among them. Amy registers from the bridge (LLMNPC_Bridge.lua, herChannel).

LLMNPC_Radio = LLMNPC_Radio or { list = {} }

-- id: a stable key; name: shown on the radio; channel: in the radios' kHz (101600 is 101.6 MHz).
function LLMNPC_Radio.register(id, name, channel)
    LLMNPC_Radio.list[id] = { id = id, name = name, channel = channel }
end

function LLMNPC_Radio.unregister(id)
    LLMNPC_Radio.list[id] = nil
end

-- The character on exactly this channel, or nil.
function LLMNPC_Radio.at(channel)
    for _, entry in pairs(LLMNPC_Radio.list) do
        if entry.channel == channel then return entry end
    end
    return nil
end

-- The character whose channel is nearest to this one, and how far off it is (kHz); nil when none.
function LLMNPC_Radio.nearest(channel)
    local best, gap = nil, nil
    for _, entry in pairs(LLMNPC_Radio.list) do
        local d = math.abs(entry.channel - channel)
        if not gap or d < gap then best, gap = entry, d end
    end
    return best, gap
end
