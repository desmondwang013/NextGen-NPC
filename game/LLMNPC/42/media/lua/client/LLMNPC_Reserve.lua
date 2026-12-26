-- Her own small reserve (2026-12-21): a couple of dressings, a drink, something ready to eat, kept on her for
-- herself. She tops it up by herself, and only when all of this holds:
--   * nothing is asked of her and she is not catching up with him (standing or sitting by, no job, no fight);
--   * a container right beside her holds something she is short of (no walk to it);
--   * it is not a container of home (home's stock stays put);
--   * it is not the container he is looking into in his own loot window.
-- She takes just enough to be back at her level, and says one short line about it.
-- The levels are a character pack's to change (pack.reserve = { dressing = 2, drink = 1, food = 1 }).
LLMNPC_Reserve = LLMNPC_Reserve or {}
local R = LLMNPC_Reserve

R.LEVELS = { dressing = 2, drink = 1, food = 1 }
R.CHECK_TICKS = 120         -- about every two seconds
R.EASE_CHECKS = 3           -- at ease this many checks in a row before she helps herself (no grab in passing)
R.AGAIN_MS = 20000          -- after a take, a pause before the next look

local ticks, eased, pauseUntil = 0, 0, 0

local function levels()
    local pack = LLMNPC_Packs and LLMNPC_Packs.current and LLMNPC_Packs.current()
    local want = pack and pack.reserve or R.LEVELS
    local parts = {}
    for _, kind in ipairs({ "dressing", "drink", "food" }) do
        if (want[kind] or 0) > 0 then parts[#parts + 1] = kind .. "=" .. want[kind] end
    end
    return table.concat(parts, ",")
end

-- The container he has open in his loot window now, or nil.
local function watched()
    local page = getPlayerLoot(0)
    if not page or not page:isVisible() or page.isCollapsed then return nil end
    return page.inventoryPane and page.inventoryPane.inventory or page.inventory
end

-- The containers of things standing right beside her that she can reach without a step: her own tile and the eight
-- around it, none past a wall, none of home, not the one he is looking into.
function R.beside(npc)
    local out = {}
    local own = npc:getCurrentSquare()
    if not own then return out end
    local his = watched()
    for dx = -1, 1 do
        for dy = -1, 1 do
            local sq = getCell():getGridSquare(own:getX() + dx, own:getY() + dy, own:getZ())
            if sq and (sq == own or not own:isBlockedTo(sq))
                    and not (LLMNPC_Home and LLMNPC_Home.contains(sq:getX(), sq:getY(), sq:getZ())) then
                local objects = sq:getObjects()
                for i = 0, objects:size() - 1 do
                    local object = objects:get(i)
                    for c = 0, object:getContainerCount() - 1 do
                        local box = object:getContainerByIndex(c)
                        if box and box ~= his and not box:isEmpty() then out[#out + 1] = { box = box, object = object } end
                    end
                end
            end
        end
    end
    return out
end

function R.tick()
    ticks = ticks + 1
    if ticks % R.CHECK_TICKS ~= 0 then return end
    local npc = LLMNPC_Link and LLMNPC_Link.npc and LLMNPC_Link.npc()
    if not npc or npc:isDead() or not LLMNPC_Story.recruited() or isGamePaused() then eased = 0 return end
    if not npc:atEase() or (LLMNPC_Work and LLMNPC_Work.busy()) or getTimestampMs() < pauseUntil then eased = 0 return end
    eased = eased + 1
    if eased < R.EASE_CHECKS then return end
    local want = levels()
    if want == "" or npc:reserveShort(want) == "" then return end
    for _, near in ipairs(R.beside(npc)) do
        local took = npc:reserveTopUp(near.box, want)
        if took ~= "" then
            pauseUntil = getTimestampMs() + R.AGAIN_MS
            eased = 0
            pcall(function() near.box:setDrawDirty(true) end)
            pcall(function() if getPlayerLoot(0) then getPlayerLoot(0):refreshBackpacks() end end)
            if LLMNPC_Packs and LLMNPC_Packs.tell then
                LLMNPC_Packs.tell("With nothing else to do, you took " .. took:gsub("/", ", ") .. " from a container beside you for your"
                    .. " own small reserve (you keep a couple of dressings, a drink and something to eat on you). Say so in one"
                    .. " short line, in passing; no question, nothing more.", true)
            end
            return
        end
    end
end

Events.OnTick.Add(function() pcall(R.tick) end)
