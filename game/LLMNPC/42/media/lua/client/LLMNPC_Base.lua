-- The mod's shared base: small things every part of the core needs. Loads before the other files (by name).

LLMNPC_Base = LLMNPC_Base or {}
local Base = LLMNPC_Base

-- The real player, never a companion. The engine's getPlayer() is whoever it updated last: while her own actions
-- run, and once he is dead (2026-11-30, a real death at her house), that is her. Every part of the core asks here.
-- nil only in the moment between his death and his next character.
function Base.player()
    local p = getSpecificPlayer(0)
    if p and not p:isNpc() then return p end
    return nil
end
