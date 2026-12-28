-- The mod's own texts in the game's language (2026-12-25: Chinese menus). The English text is the key:
-- LLMNPC_T("Follow me") gives the text in the player's language, or the English when there is no translation, so a
-- text nobody translated is never missing. %1, %2 ... stand for what is filled in: LLMNPC_T("Call %1", name).
-- Only what the player reads goes through here; what her brain reads stays English.
--
-- The translations are the game's own files: Translate/<language>/UI.json, the key "UI_LLMNPC_" and the English text,
-- with {1}, {2} for %1, %2. A character mod adds its own lines in its own file. Not in a Lua file: the game's Lua
-- reader keeps only one byte of each character, so Chinese written in one comes out as garbage (2026-12-25).

LLMNPC_Text = LLMNPC_Text or {}
local PREFIX = "UI_LLMNPC_"
local known = {}        -- what was looked up: the text, or false when there is no translation
-- What she speaks before the player has said anything (LLMNPC_Options.text), by the game's language code.
local SPOKEN = { CN = "Simplified Chinese", ES = "Spanish", AR = "Spanish", ES_CL = "Spanish", ES_MX = "Spanish" }

-- The game's language code: "EN", "CN" ...
function LLMNPC_Text.language()
    if LLMNPC_Text.code then return LLMNPC_Text.code end
    local ok, code = pcall(function() return tostring(Translator.getLanguage():name()) end)
    if ok and code and code ~= "" then LLMNPC_Text.code = code end
    return LLMNPC_Text.code or "EN"
end

local function lookUp(text)
    local own = known[text]
    if own == nil then
        own = getTextOrNull(PREFIX .. text) or false
        if own then own = own:gsub("{(%d)}", "%%%1") end
        known[text] = own
    end
    return own
end

-- Whether the texts are shown in a language other than English.
function LLMNPC_Text.translated() return lookUp("You") ~= false end

function LLMNPC_Text.spoken() return SPOKEN[LLMNPC_Text.language()] end

-- Characters the game's own fonts for this language lack (NpcFonts borrows them), or nil.
function LLMNPC_Text.sample() return lookUp("SAMPLE") or nil end

function LLMNPC_T(text, ...)
    if type(text) ~= "string" or text == "" then return text end
    local shown = lookUp(text) or text
    local values = { ... }
    if #values == 0 then return shown end
    return (shown:gsub("%%(%d)", function(n) return tostring(values[tonumber(n)]) end))
end
