-- The mod's settings, in Options > Mods (Phase 4, 2026-11-08). Players never touch a terminal or a
-- file: an API key here is all it takes. The page stays short; a new feature adds a setting
-- only when it must. The advanced part is hidden behind a button (B42's ModOptions cannot hide
-- entries, so the button redraws the Mods page with or without them). Saved by the game in
-- Zomboid/Lua/ModOptions.ini, the player's own file: the key never goes into logs or saves.

LLMNPC_Options = LLMNPC_Options or {}   -- the bridge (loaded first) hangs its hooks here
LLMNPC_Options.showAdvanced = false

local TALK = { "quiet", "normal", "chatty" }
local FIGHT = { "passive", "default", "aggressive" }
local REASONING = { "default", "none", "minimal", "low" }

local options = PZAPI.ModOptions:create("LLMNPC", "NextGen NPC")

options:addTitle("NextGen NPC")
options:addDescription(LLMNPC_T("Your companion is run by a language model. Paste an API key for the endpoint "
    .. "(OpenRouter unless you change it under advanced settings), then load or start a game."))
options:addTextEntry("apiKey", LLMNPC_T("API key"), "",
    LLMNPC_T("Your key for the endpoint. It stays in your own settings file (Zomboid/Lua/ModOptions.ini). Not needed for a local server."))
-- A new id: the old one defaulted to K, which the game uses for its FPS display (2026-11-09).
-- And another (2026-12-26): G instead of the comma. In single-player the game itself has no use for G.
options:addKeyBind("openKey", LLMNPC_T("Her chat bar"), Keyboard.KEY_G,
    LLMNPC_T("Opens and shuts her chat bar. The game's own chat (T) stays the players' chat."))
options:addTickBox("barMouse", LLMNPC_T("Mouse 5 opens it too"), true,
    LLMNPC_T("Side mouse button 5 opens and shuts her chat bar as well (not when Mouse 5 is the talk button)."))
options:addTickBox("pointMouse", LLMNPC_T("Middle mouse button points too"), true,
    LLMNPC_T("Pressing the mouse wheel points at what the mouse is on, as the key below does (Mouse 4 talks, Mouse 5 opens her bar)."))
options:addKeyBind("pointKey", LLMNPC_T("Point at something"), Keyboard.KEY_PERIOD,
    LLMNPC_T("Press it with your mouse on a thing or a spot: it is marked, and the next thing you say to her is about it"
    .. " (\"search this\", \"wait there\"). Press it again there to take the mark off. A right-click, her name,"
    .. " \"Talk about this\" does the same."))
options:addTickBox("ownArea", LLMNPC_T("She keeps living when you are far away (turn off if experiencing a huge performance drop)"), true,
    LLMNPC_T("The ground around her stays loaded when you leave, so she goes on with her day and her work. Off: she waits, frozen, until you are back."))
options:addTickBox("notify", LLMNPC_T("New-line notice while shut"), false,
    LLMNPC_T("A small notice counting her new lines while her chat bar is shut. Her lines show over her head either way."))
-- The key and the mouse button both work (2026-12-26); before, it was one or the other.
options:addKeyBind("voiceKey", LLMNPC_T("Talk instead of typing"), Keyboard.KEY_CAPITAL,
    LLMNPC_T("Hold it, speak, let go: what you said is written down and sent to her. The mic button in her bar does the same."))
local talkButton = options:addComboBox("talkButton", LLMNPC_T("Mouse button that talks too"),
    LLMNPC_T("Held down, it does the same as the key above."))
talkButton:addItem(LLMNPC_T("Hold Mouse 4"), true)
talkButton:addItem(LLMNPC_T("Hold Mouse 5"), false)
talkButton:addItem(LLMNPC_T("None, only the key"), false)
talkButton:addItem(LLMNPC_T("Off (mic button only)"), false)
local talk = options:addComboBox("talk", LLMNPC_T("How much she talks"),
    LLMNPC_T("How often she speaks up on her own. Answers and warnings always come."))
talk:addItem(LLMNPC_T("Quiet"), false)
talk:addItem(LLMNPC_T("Normal"), true)
talk:addItem(LLMNPC_T("Chatty"), false)
-- A new id (2026-12-16: passive is the default now): a saved "Default" under the old id would keep her hunting.
local fight = options:addComboBox("fightMode", LLMNPC_T("How she fights"),
    LLMNPC_T("Passive: following you, only zombies on her or on you; holding a place, she defends it. "
    .. "Active: also ones coming for her, and downed ones nearby, wherever she is. "
    .. "Aggressive: any zombie she sees within 15 tiles, and she patrols where you tell her to stay. "
    .. "Orders you give her still come first."))
fight:addItem(LLMNPC_T("Passive"), true)
fight:addItem(LLMNPC_T("Active"), false)
fight:addItem(LLMNPC_T("Aggressive"), false)
-- Changed in game, it takes effect within seconds (the bridge watches it); the rest on the next load.
options:addTextEntry("card", LLMNPC_T("Character card"), "",
    LLMNPC_T("Leave empty for the character mod you have on. Or the name of a card file in Zomboid/Lua/llmnpc/cards/: our layout or a Tavern-style card saved as JSON."))

-- Our list without the advanced part, unless asked for.
local function shownOptions(full)
    if LLMNPC_Options.showAdvanced then return full end
    local shown = {}
    for _, option in ipairs(full) do
        if not option.llmnpcAdvanced then shown[#shown + 1] = option end
    end
    return shown
end

local toggle

-- [B42] Mod Manager (workshop 3567084868) replaces the Mods tab with its own screen, a page per mod,
-- built from the same lists: our page there is filtered too, and rebuilt by the button.
local function hookModManager()
    if not ModOptionsScreen or ModOptionsScreen.llmnpcHooked then return end
    ModOptionsScreen.llmnpcHooked = true
    local createPanel = ModOptionsScreen.createPanel
    function ModOptionsScreen:createPanel(page)
        if page ~= LLMNPC_Options.page then return createPanel(self, page) end
        local full = page.data
        if toggle then toggle.name = LLMNPC_Options.showAdvanced and LLMNPC_T("Hide advanced settings") or LLMNPC_T("Show advanced settings") end
        page.data = shownOptions(full)
        local ok, result = pcall(createPanel, self, page)
        page.data = full
        if not ok then error(result) end
        return result
    end
end

local function redrawModManagerPage()
    local screen = ModOptionsScreen and ModOptionsScreen.instance
    if not screen or not screen.listbox then return false end
    for _, entry in ipairs(screen.listbox.items) do
        local item = entry.item
        if item and item.page == LLMNPC_Options.page then
            if item.panel and screen.currentPanel == item.panel then
                screen:removeChild(item.panel)
                screen.currentPanel = nil
            end
            item.panel = screen:createPanel(item.page)
            screen:onMouseDownListbox(item)
        end
    end
    return true
end

local function redrawModsPage()
    if redrawModManagerPage() then return end
    local screen = MainOptions and MainOptions.instance
    if not screen or not screen.tabs or not screen.gameOptions then return end
    -- What is typed but not applied yet goes into the settings, then the file, so nothing is lost.
    local ids = {}
    for _, set in ipairs(PZAPI.ModOptions.Data) do ids[set.modOptionsID] = true end
    local mine = {}
    for _, gameOption in ipairs(screen.gameOptions.options) do
        local prefix = gameOption.name and string.match(gameOption.name, "^([^%.]+)%.")
        if prefix and ids[prefix] then
            pcall(function() gameOption:apply() end)
            mine[#mine + 1] = gameOption
        end
    end
    PZAPI.ModOptions:save()
    for _, gameOption in ipairs(mine) do screen.gameOptions:remove(gameOption) end
    local name = getText("UI_mainscreen_mods")
    local view = screen.tabs:getView(name)
    if view then screen.tabs:removeView(view) end
    screen:addModOptionsPanel()
    -- The game makes the new tick boxes empty and fills them in only when the options screen opens:
    -- fill them in here, or Accept would save every mod's tick boxes as off (2026-12-27).
    for _, gameOption in ipairs(screen.gameOptions.options) do
        local prefix = gameOption.name and string.match(gameOption.name, "^([^%.]+)%.")
        if prefix and ids[prefix] then pcall(function() gameOption:toUI() end) end
    end
    screen.tabs:activateView(name)
end

LLMNPC_Options.page = options
toggle = options:addButton("advanced", LLMNPC_T("Show advanced settings"),
    LLMNPC_T("Endpoint, model, reasoning, timing, and developer options."), function()
        LLMNPC_Options.showAdvanced = not LLMNPC_Options.showAdvanced
        redrawModsPage()
    end)

-- The advanced part: everything added from here on.
local firstAdvanced = #options.data + 1
options:addTitle(LLMNPC_T("Advanced"))
options:addTextEntry("endpoint", LLMNPC_T("Endpoint"), "https://openrouter.ai/api/v1",
    LLMNPC_T("Any OpenAI-compatible chat endpoint, such as OpenRouter, or a local server (http://localhost:...)."))
options:addTextEntry("model", LLMNPC_T("Model"), "google/gemini-3-flash-preview",
    LLMNPC_T("The model's name at that endpoint. Only Gemini 3 Flash is tuned so far."))
options:addTextEntry("fallback", LLMNPC_T("Backup model"), "deepseek/deepseek-v4.1-flash",
    LLMNPC_T("Asked when the model fails or is too slow, at the same endpoint with the same key. Leave empty for none."))
local reasoning = options:addComboBox("reasoning", LLMNPC_T("Reasoning effort"),
    LLMNPC_T("How long the model thinks before answering. Minimal keeps her replies near one second."))
reasoning:addItem(LLMNPC_T("Model default"), false)
reasoning:addItem(LLMNPC_T("None"), false)
reasoning:addItem(LLMNPC_T("Minimal"), true)
reasoning:addItem(LLMNPC_T("Low"), false)
options:addTickBox("fastest", LLMNPC_T("Fastest provider first"), true,
    LLMNPC_T("OpenRouter only: send each call to the provider answering fastest."))
options:addSlider("heartbeat", LLMNPC_T("Check-in every (seconds)"), 0, 120, 5, 25,
    LLMNPC_T("With nothing said, how often she looks around and may speak up. 0: only when something happens."))
options:addSlider("temperature", LLMNPC_T("Temperature"), 0, 1, 0.05, 0.7,
    LLMNPC_T("Higher: more varied words; lower: steadier. Her plans are checked either way."))
options:addSlider("timeout", LLMNPC_T("Reply time limit (seconds)"), 5, 60, 5, 15,
    LLMNPC_T("How long to wait for the model before asking the backup model."))
options:addTextEntry("speechEndpoint", LLMNPC_T("Speech endpoint"), "",
    LLMNPC_T("Leave empty: the model above writes down what you say, if it can listen (Gemini can; Claude and DeepSeek cannot). Or an OpenAI-style transcription server (Groq, OpenAI, a local Whisper server)."))
options:addTextEntry("speechModel", LLMNPC_T("Speech model"), "",
    LLMNPC_T("The transcription model at that endpoint, such as whisper-large-v3-turbo. Empty: whisper-1."))
options:addTextEntry("speechKey", LLMNPC_T("Speech API key"), "",
    LLMNPC_T("The key for the speech endpoint, if it needs one. Empty: the API key above is used only when the speech endpoint is the same server, otherwise no key is sent."))
options:addTickBox("record", LLMNPC_T("Record sessions (developers)"), false,
    LLMNPC_T("Keep every frame of each session in Zomboid/Lua/llmnpc/traces, to replay it later. About a megabyte a minute."))
options:addTickBox("tests", LLMNPC_T("Test menu and test driver (developers)"), false,
    LLMNPC_T("Right-click anywhere: Job tests. Each puts what a job needs in her things and types a request into her chat box."))
options:addTickBox("external", LLMNPC_T("External brain (developers)"), false,
    LLMNPC_T("Talk through files to the Python brain run by hand, instead of the brain inside the game."))
for i = firstAdvanced, #options.data do options.data[i].llmnpcAdvanced = true end

-- The Mods page is drawn from each mod's list: ours is drawn without the advanced part unless asked.
local drawModsPage = MainOptions.addModOptionsPanel
function MainOptions:addModOptionsPanel()
    local full = options.data
    toggle.name = LLMNPC_T(LLMNPC_Options.showAdvanced and "Hide advanced settings" or "Show advanced settings")
    options.data = shownOptions(full)
    local ok, err = pcall(drawModsPage, self)
    options.data = full
    if not ok then error(err) end
end

local function value(id, default)
    local option = options:getOption(id)
    if option == nil then return default end
    local v = option:getValue()
    if v == nil then return default end
    return v
end

-- A text box as typed: the game saves an empty box as the word "nil", and a pasted key often brings a space or
-- a line end along. Read back as it stood, an empty key box was the key "nil": her brain started and every call
-- was refused, with no word to the player about a missing key (found 2026-12-22, a new player's second launch).
local function text(id, default)
    local v = value(id, default)
    if type(v) ~= "string" then return default end
    v = v:gsub("^%s+", ""):gsub("%s+$", "")
    if v == "" or v == "nil" then return default end
    return v
end

-- The settings as the brain wants them. The game reads the saved values only when its Options
-- screen opens, so they are read here too: a player who never opens Options keeps his key.
function LLMNPC_Options.get()
    pcall(function() PZAPI.ModOptions:load() end)
    return {
        apiKey = text("apiKey", ""),
        profile = "immersion",
        talk = TALK[value("talk", 2)] or "normal",
        fight = FIGHT[value("fightMode", 1)] or "passive",
        card = text("card", ""),
        endpoint = text("endpoint", "https://openrouter.ai/api/v1"),
        model = text("model", "google/gemini-3-flash-preview"),
        fallback = text("fallback", ""),
        reasoning = REASONING[value("reasoning", 3)] or "minimal",
        fastest = value("fastest", true) == true,
        heartbeat = value("heartbeat", 25),
        temperature = value("temperature", 0.7),
        timeout = value("timeout", 15),
        record = value("record", false) == true,
        speech_endpoint = text("speechEndpoint", ""),
        speech_model = text("speechModel", ""),
        speechKey = text("speechKey", ""),
        external = value("external", false) == true,
    }
end

-- The key for her chat window.
function LLMNPC_Options.chatKey()
    return value("openKey", Keyboard.KEY_G)
end

-- The key that marks what the mouse is on for his next line (2026-12-17; before, the resting mouse went
-- with every line as a hint, and players did not know it mattered).
function LLMNPC_Options.pointKey()
    return value("pointKey", Keyboard.KEY_PERIOD)
end

-- The unread notice while her bar is shut (off by default, 2026-11-14).
function LLMNPC_Options.notifyWhenShut()
    return value("notify", false) == true
end

function LLMNPC_Options.pointMouse()
    return value("pointMouse", true) == true
end

function LLMNPC_Options.chatMouse()
    return value("barMouse", true) == true
end

-- How the player talks instead of typing: the key and the mouse button (3 is Mouse 4), nil for one that is not set.
function LLMNPC_Options.talkWith()
    local choice = value("talkButton", 1)
    if choice == 4 then return nil, nil end
    local key = value("voiceKey", Keyboard.KEY_CAPITAL)
    return key and key > 0 and key or nil, choice == 1 and 3 or choice == 2 and 4 or nil
end

-- The settings as the options hold them now, without reading the file again.
function LLMNPC_Options.current()
    return { talk = TALK[value("talk", 2)] or "normal", fight = FIGHT[value("fightMode", 1)] or "passive" }
end

-- A setting changed from her chat window, saved as if changed in the options.
function LLMNPC_Options.set(id, name)
    local lists = { talk = TALK, fight = FIGHT }
    local option = options:getOption(id == "fight" and "fightMode" or id)
    if not option or not lists[id] then return end
    for i, v in ipairs(lists[id]) do
        if v == name then option:setValue(i) end
    end
    pcall(function() PZAPI.ModOptions:save() end)
end

-- "Record sessions" as the options screen holds it now (ticked in game, recording starts at once).
-- "She keeps living when you are far away": her own loaded area (NpcWorld).
function LLMNPC_Options.ownArea()
    return value("ownArea", true) == true
end

function LLMNPC_Options.recordNow()
    return value("record", false) == true
end

-- "Job test menu" as the options screen holds it now (LLMNPC_Tests).
function LLMNPC_Options.testsNow()
    return value("tests", false) == true
end

-- Her fight setting as the options screen holds it now (changed in game, it applies within seconds).
function LLMNPC_Options.fightNow()
    return FIGHT[value("fightMode", 1)] or "passive"
end

-- The settings as text for the brain ("name=value" lines); the key goes separately.
function LLMNPC_Options.text(settings)
    local lines = {}
    for _, name in ipairs({ "profile", "talk", "card", "endpoint", "model", "fallback", "reasoning", "fastest",
        "heartbeat", "temperature", "timeout", "record", "speech_endpoint", "speech_model" }) do
        lines[#lines + 1] = name .. "=" .. tostring(settings[name])
    end
    -- What she speaks before the player has said anything; after that she answers in his language.
    if LLMNPC_Text.spoken() then lines[#lines + 1] = "speak=" .. LLMNPC_Text.spoken() end
    return table.concat(lines, "\n")
end

-- The options screen is built once, when the game starts. A mod enabled only in a save loads after
-- that, so the screen has no Mods tab for it: add the tab when the screen opens, if it is missing.
local showOptions = MainOptions.toUI
function MainOptions:toUI()
    if self.tabs and #PZAPI.ModOptions.Data ~= 0 and not self.tabs:getView(getText("UI_mainscreen_mods")) then
        local ok, err = pcall(function() self:addModOptionsPanel() end)
        if not ok then print("[LLMNPC] could not add the Mods tab: " .. tostring(err)) end
    end
    return showOptions(self)
end

hookModManager()
Events.OnGameBoot.Add(hookModManager)
Events.OnMainMenuEnter.Add(hookModManager)
Events.OnGameStart.Add(hookModManager)
