-- Other mods' companions that walk in a zombie's body (2026-11-29: she fought the one from Stay With Me). They
-- are people, not the dead: her checks for zombies near, and the clearing of her yard, leave them be. The Java side
-- has the same list (llmnpc.OtherNpcs). Hostile ones (bandits) stay zombies to her.
LLMNPC_Others = LLMNPC_Others or {}

LLMNPC_Others.BODY_VARS = { "NotAloneBody", "SurvivorNPC", "SWMSeatPuppet" }
LLMNPC_Others.BODY_DATA = { "notAloneBody", "swmSeatPuppet" }

function LLMNPC_Others.is(z)
    if z == nil then return false end
    local yes = false
    pcall(function()
        -- A corpse someone drags: a zombie body the game makes only to be held (2026-12-31).
        if z:isReanimatedForGrappleOnly() then yes = true return end
        for _, v in ipairs(LLMNPC_Others.BODY_VARS) do
            if z:getVariableBoolean(v) then yes = true return end
        end
        if z:hasModData() then
            local md = z:getModData()
            for _, k in ipairs(LLMNPC_Others.BODY_DATA) do
                if md[k] == true then yes = true return end
            end
        end
    end)
    return yes
end
