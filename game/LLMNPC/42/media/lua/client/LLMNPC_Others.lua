-- Other mods' companions that walk in a zombie's body (2026-11-29: she fought the one from Stay With Me). They
-- are people, not the dead: her checks for zombies near, and the clearing of her yard, leave them be. The Java side
-- has the same list (llmnpc.OtherNpcs). Hostile ones stay zombies to her (LLMNPC_Hostiles marks them).
LLMNPC_Others = LLMNPC_Others or {}

LLMNPC_Others.BODY_VARS = { "NotAloneBody", "SurvivorNPC", "SWMSeatPuppet", "ALifeActor", "Bandit" }
LLMNPC_Others.BODY_DATA = { "notAloneBody", "swmSeatPuppet", "ProjectALifeOwned", "ProjectALifeActor" }
-- Marks that count whatever their value (2027-01-01): Before The Fall keeps its person's id under this one.
LLMNPC_Others.BODY_DATA_SET = { "BTF_NpcId" }
-- Set by LLMNPC_Hostiles on a body whose own mod says it is hostile to the player: a zombie to her again.
LLMNPC_Others.FOE = "LLMNPCFoe"

-- Another mod's person by its marks alone, hostile or not.
function LLMNPC_Others.marked(z)
    if z == nil then return false end
    local yes = false
    pcall(function()
        for _, v in ipairs(LLMNPC_Others.BODY_VARS) do
            if z:getVariableBoolean(v) then yes = true return end
        end
        if z:hasModData() then
            local md = z:getModData()
            for _, k in ipairs(LLMNPC_Others.BODY_DATA) do
                if md[k] == true then yes = true return end
            end
            for _, k in ipairs(LLMNPC_Others.BODY_DATA_SET) do
                if md[k] ~= nil then yes = true return end
            end
        end
    end)
    return yes
end

function LLMNPC_Others.is(z)
    if z == nil then return false end
    local yes = false
    pcall(function()
        -- A corpse someone drags: a zombie body the game makes only to be held (2026-12-31).
        if z:isReanimatedForGrappleOnly() then yes = true return end
        if LLMNPC_Others.marked(z) then
            yes = not (z:hasModData() and z:getModData()[LLMNPC_Others.FOE] == true)
        end
    end)
    return yes
end
