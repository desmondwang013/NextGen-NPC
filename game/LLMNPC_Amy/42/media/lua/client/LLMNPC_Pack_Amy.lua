-- Amy's character pack (2026-12-09). Everything here is hers alone; the core reaches it only through the hooks
-- in LLMNPC_Packs. Her background is in her card (media/llmnpc/cards/amy.json); this is what she does in the world:
--   * starts with her skills (pre-vet, college softball), her bat and her own lighter
--   * her father: at level 6 he turns up among the dead; she knows him; his pendant is on his body, and only the
--     player can give it to her. That opens her bond past level 6.
--   * cigarettes: now and then she wants one and may ask; smoking lifts her mood a little
--   * animals: she hums while she tends them, and it makes her a little happier
--   * his dog (the Companion Dogs mod): she knows its name and loves it
--   * her bed: at the top of level 4 she asks to sleep in his bed (her level 4 event); until then, never his bed
--   * what he is to her: at the top of level 9, a quiet moment at home (her level 9 event)

require "LLMNPC_Packs"

local Amy = {}

Amy.name = "Amy"

-- Her look (moved here from the core, 2026-12-22). Her body was picked by the author in the game's own character creation
-- screen (2026-11-19; clothing left out): the second skin colour, light brown hair in the vanilla "Long" style,
-- voice Casey-Jo at the middle pitch, surname Lockhart. byMod changes the skin or hair style when a mod is on (picked
-- the same way, in that screen with the mod on): for each, the first row whose mod is on wins. off: what she wore on
-- her top half comes off when wear is put on (into her bag; thrown away on a brand-new Amy). mods: pieces of
-- appearance mods she wears when one of the mods is on; choice is the texture variant, a number or "skin".
-- A higher version puts the look on again in an older save.
Amy.look = {
    version = 1,
    female = true,
    off = { "tshirt", "shirt", "sweater", "jacket", "tanktop", "hat", "necklace", "ear" },
    wear = {
        { "Base.Tshirt_DefaultTEXTURE_TINT", { 0.21, 0.19, 0.22 } },
        { "Base.Shirt_OliveDrab" },
        { "Base.Necklace_Choker" },
        { "Base.Earring_LoopSmall_Silver_Both" },
    },
    body = { skin = 1, hairStyle = "Long2", hair = { 0.596, 0.439, 0.298 }, voice = "Casey-Jo", pitch = 0,
        surname = "Lockhart" },
    byMod = {
        -- VSGirlBody (any of its bodies): the third skin colour, "Long Center Parting".
        { mods = { "42_VSGirlBodySFW", "42_VSGirlBodyNSFW", "42_VSGirlBodyL", "42_VSGirlBodyL_M", "42_VSGirlBodyPNSFW",
            "42_VSGirlBodyAll_female" }, skin = 2, hairStyle = "CentrePartingLong" },
        -- Tomb's Goth Hair: "Vamp".
        { mods = { "TombGothHair" }, hairStyle = "F_Vamp" },
    },
    mods = {
        -- Tomb's faces (in Spongie's Character Customisation): Sammy.
        { mods = { "TombBodyCustom" }, item = "Base.Face_Sammy", choice = "skin" },
        -- Spongie's faces on the vanilla body (its Vanilla Faces pack, or Spongie's Retexture's faces): Casey-Jo.
        { mods = { "SPNCCFaces", "SPNRetextureCustom" }, item = "Base.Face_CaseyJo", choice = "skin" },
    },
}

-- Her own lines for the start (LLMNPC_Story, Story.applyPack): her name, and earrings for her price (2026-11-29).
Amy.story = {
    ASK_NAME = "Hey, you fought bravely. Appreciate it. I'm Amy. What's your name?",
    ASK_NAME_BACK = "Hey... you're alive? You went down out there, I thought that was it. ...Thanks for coming back for me. I'm Amy. What's your name?",
    ASK_NAME_ALONE = "Hey. You're the first living person I've seen in a while. The dead finally cleared off and I got myself out. I'm Amy. What's your name?",
    WANT = {
        types = {},
        prefixes = { "Base.Earring_" },
        wear = true,
        what = "a pair of earrings",
        ask = "Come with you? After that? ...Fine. Bring me a pair of earrings. I lost one of mine climbing out a window and I hate how lopsided it looks. Any pair. Then we'll talk.",
        again = "Earrings. Any pair. You remember, right?",
        got = "...Huh. You actually found some. Hold on. ...There. Okay. Okay, fine, I'm coming. Don't make it weird.",
    },
}
AmyPack = Amy

-- Her faces: chat faces in media/ui/LLMNPC/amy, big portraits for the event window (2026-12-10/11).
Amy.art = "amy"
Amy.busts = {
    neutral = "media/ui/LLMNPC/amy_bust_neutral.png",
    smile = "media/ui/LLMNPC/amy_bust_smile.png",
    sad = "media/ui/LLMNPC/amy_bust_sad.png",
    loving = "media/ui/LLMNPC/amy_bust_loving.png",
    angry = "media/ui/LLMNPC/amy_bust_angry.png",
    shy = "media/ui/LLMNPC/amy_bust_shy.png",
    sulking = "media/ui/LLMNPC/amy_bust_sulking.png",
    weeping = "media/ui/LLMNPC/amy_bust_weeping.png",
    scared = "media/ui/LLMNPC/amy_bust_scared.png",
    startled = "media/ui/LLMNPC/amy_bust_startled.png",
    smoking = "media/ui/LLMNPC/amy_bust_smoking.png",
    hurt = "media/ui/LLMNPC/amy_bust_hurt.png",
    amused = "media/ui/LLMNPC/amy_bust_amused.png",
}

Amy.skills = { Strength = 6, Fitness = 6, Aiming = 2, Blunt = 4, Nimble = 3, Sprinting = 1, Husbandry = 3, Doctor = 2 }
Amy.weapon = "Base.BaseballBat"

Amy.PENDANT = "LLMNPC.JonathanPendant"
Amy.FATHER_FROM_LEVEL = 6       -- he turns up once she is this close to the player
Amy.FATHER_OUTFIT = "Trucker"
Amy.FATHER_TILES = { 24, 32 }   -- how far from her he is set down
Amy.SEE_TILES = 25
Amy.PLAYER_SEES_TILES = 20      -- the glance and her words wait until he can see Jonathan too (no glance into the dark)
Amy.CRAVE_HOURS = { 16, 30 }    -- in-game hours between wanting a smoke
Amy.QUIET_TILES = 20
Amy.HUM_SECONDS = { 25, 50 }
Amy.HUMS = { "Hm-hm-hmm...", "Da-da-dum, da-dum...", "La-la... la-dee-da...", "Hmm-hmm, hm-hmm-hmm...",
    "Mm-hm-hmm, mm-hmm..." }
Amy.SMOKES = { ["Base.CigaretteSingle"] = true, ["Base.CigaretteRolled"] = true, ["Base.Cigar"] = true }
Amy.LIGHTS = { "Base.LighterDisposable", "Base.Lighter", "Base.Matches", "Base.Matchbox", "Base.Lighter_Battery",
    "Base.LighterBBQ", "Base.CandleLit" }

local function log(text) print("[LLMNPC] amy: " .. text) end

local function store()
    local record = ModData.getOrCreate("LLMNPC")
    record.amy = record.amy or {}
    return record.amy
end

local function hours() return getGameTime():getWorldAgeHours() end

local function tell(text, answer) LLMNPC_Packs.tell(text, answer) end

local function dist(a, b) return math.sqrt((a:getX() - b:getX()) ^ 2 + (a:getY() - b:getY()) ^ 2) end

local function zombiesNear(x, y, tiles, except)
    local list = getCell():getZombieList()
    local n = 0
    for i = 0, list:size() - 1 do
        local z = list:get(i)
        if z ~= except and not z:isDead() and math.abs(z:getX() - x) < tiles and math.abs(z:getY() - y) < tiles then
            n = n + 1
        end
    end
    return n
end

local function quiet(npc, player)
    return player ~= nil and zombiesNear(npc:getX(), npc:getY(), Amy.QUIET_TILES) == 0 and dist(npc, player) < 12
        and not npc:isAsleep()
end

local function between(range) return range[1] + ZombRand(range[2] - range[1] + 1) end

-- Small lift to her mood (smoking, the animals). Stats differ by build: never let it break anything.
local function cheer(npc, amount)
    pcall(function()
        local stats = npc:getStats()
        stats:set(CharacterStat.UNHAPPINESS, math.max(0, stats:get(CharacterStat.UNHAPPINESS) - amount))
        stats:set(CharacterStat.BOREDOM, math.max(0, stats:get(CharacterStat.BOREDOM) - amount))
    end)
end

------------------------------------------------------------------------------------------------------------------
-- Spawn

function Amy.onSpawn(npc)
    npc:getInventory():AddItem("Base.LighterDisposable")
end

------------------------------------------------------------------------------------------------------------------
-- Her father, Jonathan

local father = nil   -- the zombie, while he is in the world
local lostSince = nil

-- He sees the zombie himself: near enough, in his line of sight, and drawn on screen (the game fades out what he
-- cannot see, at night past his light too).
local function playerSees(player, z)
    if dist(player, z) > Amy.PLAYER_SEES_TILES then return false end
    local ok, sees = pcall(function()
        return player:CanSee(z) and z:getTargetAlpha(player:getPlayerNum()) > 0.5
    end)
    return ok and sees
end

local function isFather(z) return z and z:getModData().llmnpcFather == true end

local function findFather()
    if father and father:isExistInTheWorld() and not father:isDead() then return father end
    father = nil
    local list = getCell():getZombieList()
    for i = 0, list:size() - 1 do
        local z = list:get(i)
        if isFather(z) and not z:isDead() then father = z return z end
    end
    return nil
end

-- A free square outdoors, FATHER_TILES from her, on loaded ground.
local function fatherSpot(npc)
    for _ = 1, 40 do
        local angle = ZombRandFloat(0, 6.283)
        local d = between(Amy.FATHER_TILES)
        local x, y = math.floor(npc:getX() + math.cos(angle) * d), math.floor(npc:getY() + math.sin(angle) * d)
        local sq = getCell():getGridSquare(x, y, 0)
        if sq and sq:isOutside() and sq:isFree(false) and not sq:isWaterSquare() then return x, y end
    end
    return nil
end

function Amy.spawnFather(npc)
    local x, y = fatherSpot(npc)
    if not x then return false end
    local made = addZombiesInOutfit(x, y, 0, 1, Amy.FATHER_OUTFIT, 0)
    if not made or made:size() == 0 then return false end
    father = made:get(0)
    father:getModData().llmnpcFather = true
    local s = store()
    s.father = "out"
    s.fatherAt = { x = x, y = y }
    lostSince = nil
    log("father set down at " .. x .. "," .. y)
    return true
end

local function fatherDue(npc, player, s)
    if s.father or not LLMNPC_Affinity or LLMNPC_Affinity.level() < Amy.FATHER_FROM_LEVEL then return false end
    local hour = getGameTime():getHour()
    return hour >= 7 and hour <= 19 and npc:getZ() < 1 and player:getZ() < 1 and npc:getCurrentSquare()
        and npc:getCurrentSquare():isOutside() and quiet(npc, player)
end

local function watchFather(npc, player, s)
    if fatherDue(npc, player, s) and (s.fatherTry or 0) + 0.5 < hours() then
        s.fatherTry = hours()
        Amy.spawnFather(npc)
        return
    end
    if s.father ~= "out" and s.father ~= "seen" then return end
    local z = findFather()
    if not z then
        -- The game folded him away (far off, or a load): set him down again later, near her.
        lostSince = lostSince or getTimestampMs()
        if getTimestampMs() - lostSince > 60000 then
            log("father lost; he will turn up again")
            s.father = nil
            lostSince = nil
        end
        return
    end
    lostSince = nil
    s.fatherAt = { x = math.floor(z:getX()), y = math.floor(z:getY()) }
    if s.father == "out" and dist(npc, z) <= Amy.SEE_TILES and npc:CanSee(z) and playerSees(player, z) then
        s.father = "seen"
        if NpcCamera then pcall(NpcCamera.glance, z:getX(), z:getY(), z:getZ(), 1.5) end
        tell("Out there among the dead you just saw your father, Jonathan, in the clothes he drove off in on July 6."
            .. " He is one of them now. It hits you hard. Tell the player, in your own words, plain and raw: that is"
            .. " your dad. You do not think you can be the one to put him down.", true)
    end
end

-- His body: the pendant he always wore is on him. She will not take it herself.
local function onZombieDead(z)
    if not isFather(z) then return end
    local s = store()
    local item = z:getInventory():AddItem(Amy.PENDANT)
    if item then item:getModData().LLMNPC_noTake = true end
    s.father = "down"
    father = nil
    log("father put down")
    local npc = LLMNPC_Packs.her
    if npc == nil or dist(npc, z) < 40 then
        tell("Your father, Jonathan, is down for good now; he is at peace. The locket he always wore is still on"
            .. " him. You cannot bring yourself to search his body. React in your own words, briefly.", true)
    end
end
if LLMNPC_AmyOnDead then Events.OnZombieDead.Remove(LLMNPC_AmyOnDead) end   -- a reload must not add it twice
LLMNPC_AmyOnDead = onZombieDead
Events.OnZombieDead.Add(onZombieDead)

function Amy.gotPendant(npc, item)
    local s = store()
    if s.father == "given" then return end
    s.father = "given"
    s.pendantDay = math.floor(hours() / 24)
    item:getModData().LLMNPC_noTake = nil
    pcall(function() npc:setWornItem(item:getBodyLocation(), item) end)
    if LLMNPC_Affinity then
        LLMNPC_Affinity.unlockGate(6, "her father's pendant")
        local short = 7 * LLMNPC_Affinity.PER_LEVEL - LLMNPC_Affinity.points()
        if short > 0 then LLMNPC_Affinity.add(short, "her father's pendant", nil) end
    end
    cheer(npc, 20)
    log("pendant given")
    s.pendantScene = "due"
    if not quiet(npc, LLMNPC_Base.player()) then
        tell("The player just gave you your father's locket, the one Jonathan always wore, taken from his body. It is"
            .. " not safe here: you put it on and say only a few words. You will talk about it once you are safe.", true)
    end
end

-- Her moment with the pendant (2026-12-09: a ritual, in her window, once they are safe): what it does to her,
-- thanks for letting him rest, and what the player is to her now.
Amy.PENDANT_BEATS = {
    "It is quiet now, just the two of you, and safe. You hold your father's locket, the one Jonathan always wore,"
        .. " that the player took from his body for you. You are crying. Say what it does to you: he is really gone"
        .. " now, for good, and it is complicated, grief and something like relief at once. Only that, for now: the thanks"
        .. " come next. Plain words, one to three sentences.",
    "Go on, still crying a little: thank him for putting your dad to rest, for not leaving him out there like that."
        .. " Plain words, one to three sentences.",
    "Last: tell him what he is to you now. Everyone you had is gone; he is the one person left who matters to you."
        .. " Close and honest, not a speech. One to three sentences.",
}

local function watchPendantScene(npc, player, s)
    if s.pendantScene ~= "due" or not quiet(npc, player) then return end
    if LLMNPC_Choice and LLMNPC_Choice.isOpen() then return end
    s.pendantScene = "playing"
    local ok = LLMNPC_Packs.scene("weeping", Amy.PENDANT_BEATS, function() store().pendantScene = "done" end)
    if not ok then s.pendantScene = "done" end
end

------------------------------------------------------------------------------------------------------------------
-- Cigarettes

-- A pack or a carton (2026-12-29: only loose cigarettes counted as a smoke). She takes one
-- out as he would (the game's "Take a Cigarette": a pack is 20 uses; a carton opens into 10 packs).
Amy.PACK = "Base.CigarettePack"
Amy.CARTON = "Base.CigaretteCarton"

local function firstOf(npc, fullType)
    local items = npc:getInventory():getItems()
    for i = 0, items:size() - 1 do
        local it = items:get(i)
        if it:getFullType() == fullType then return it end
    end
    return nil
end

local function oneOutOf(npc, item)
    local inv = npc:getInventory()
    if item:getFullType() == Amy.CARTON then
        local where = item:getContainer() or inv
        where:Remove(item)
        inv:AddItems(Amy.PACK, 10)
        log("opened a carton: 10 packs")
        item = firstOf(npc, Amy.PACK)
        if not item then return nil end
    end
    if item:getFullType() ~= Amy.PACK then return nil end
    local single = inv:AddItem("Base.CigaretteSingle")
    if not single then return nil end
    pcall(function() item:Use() end)   -- one of its 20; an empty pack is gone (KeepOnDeplete false)
    log("took a cigarette out of a pack")
    return single
end

local function findSmoke(npc)
    local items = npc:getInventory():getItems()
    for i = 0, items:size() - 1 do
        local it = items:get(i)
        if Amy.SMOKES[it:getFullType()] then return it end
    end
    local pack = firstOf(npc, Amy.PACK) or firstOf(npc, Amy.CARTON)
    if pack then return oneOutOf(npc, pack) end
    return nil
end

local function hasLight(npc)
    for _, t in ipairs(Amy.LIGHTS) do
        if npc:getInventory():containsTypeRecurse(t) then return true end
    end
    return false
end

function Amy.smoke(npc, item, given)
    if not hasLight(npc) then
        if not store().wantLight then
            store().wantLight = true
            tell("You have a cigarette but nothing to light it with. Ask him for a light, briefly.", given)
        end
        return false
    end
    if not npc:smoke(item) then return false end
    local lit = store().wantLight
    store().wantLight = nil
    if lit then
        tell("He got you a light, and you lit up the cigarette you were holding on to. React in a few words, your way.", true)
        cheer(npc, 10)
        store().nextCrave = hours() + between(Amy.CRAVE_HOURS)
        return true
    end
    cheer(npc, 10)
    store().nextCrave = hours() + between(Amy.CRAVE_HOURS)
    tell(given and "He just gave you a cigarette, and you lit it up straight away. It is the first good thing in a"
        .. " while. React in a few words, your way." or "You lit up one of your cigarettes. Say something only if it"
        .. " fits.", given)
    return true
end

local function watchCraving(npc, player, s)
    -- She asked for a light: the moment she has one, she lights up.
    if s.wantLight and hasLight(npc) then
        local own = findSmoke(npc)
        if own then Amy.smoke(npc, own, false) else s.wantLight = nil end
        return
    end
    s.nextCrave = s.nextCrave or (hours() + between(Amy.CRAVE_HOURS))
    if hours() < s.nextCrave or not quiet(npc, player) then return end
    local own = findSmoke(npc)
    if own then
        Amy.smoke(npc, own, false)
        return
    end
    s.nextCrave = hours() + between(Amy.CRAVE_HOURS)
    tell("You could really use a cigarette right now; you smoked a lot before all this. If it fits, ask him once,"
        .. " casually, whether he has any. Do not push.", false)
end

------------------------------------------------------------------------------------------------------------------
-- Animals

local tending = false
local nextHum = 0

function Amy.onJob(npc, kind, phase, detail)
    if kind ~= "animals" and kind ~= "herd" then return end
    if phase == "start" then
        tending = true
        nextHum = getTimestampMs() + 4000
        return
    end
    tending = false
    if phase == "done" then
        cheer(npc, 8)
        local did = (detail and detail ~= "") and (" What you did: " .. detail .. ".") or ""
        tell("You just finished with the animals, and you liked it: it is the closest thing to the life you wanted." .. did
            .. " Say something only if it fits, keep it light, and only about what you really did.", false)
    end
end

local function hum(npc)
    if not tending or getTimestampMs() < nextHum then return end
    nextHum = getTimestampMs() + between(Amy.HUM_SECONDS) * 1000
    npc:addLineChatElement(LLMNPC_T(Amy.HUMS[ZombRand(#Amy.HUMS) + 1]))
end

------------------------------------------------------------------------------------------------------------------
-- His dog (Companion Dogs)

local function hisDog(player)
    if not (CompanionDogs and CompanionDogs.findNearbyCompanion) then return nil end
    local ok, dog = pcall(CompanionDogs.findNearbyCompanion, player, 20)
    return ok and dog or nil
end

local function dogName(dog)
    local name = nil
    pcall(function() name = CompanionDogs.data(dog).name end)
    if (not name or name == "") then pcall(function() name = dog:getCustomName() end) end
    return (name and name ~= "") and name or nil
end

local function watchDog(npc, player, s)
    local dog = hisDog(player)
    if not dog then return end
    local name = dogName(dog)
    if name then s.dogName = name end
    if not s.dogMet and dist(npc, dog) < 8 then
        s.dogMet = true
        s.nextPet = getTimestampMs() + 600000
        tell("You just met his dog" .. (name and (", " .. name) or "") .. ". You love dogs more than anything, and"
            .. " seeing one alive and happy makes your day. Show it, in your own words.", true)
        return
    end
    -- Hurt (2026-12-11): once it is calm she sees it and says so. On her chores at home the next round treats it
    -- (core: LLMNPC_DogVet in the animal job); otherwise a bleeding wound she dresses right away (she saw to it at once
    -- in the first test, 2026-12-11), and anything else she offers to see to and does when he says yes.
    local DV = LLMNPC_DogVet
    local hurt = s.dogMet and DV and DV.needsCare and DV.needsCare(dog, npc) or nil
    local now = {}
    for _, k in ipairs(hurt and DV.problems(dog, npc) or {}) do now[k] = true end
    local seen = s.dogHurtSeen or {}
    local news = false
    for k in pairs(now) do if not seen[k] then news = true end end
    local kept = {}   -- what has cleared up is forgotten, so it is news again if it comes back
    for k in pairs(seen) do if now[k] then kept[k] = true end end
    s.dogHurtSeen = hurt and kept or nil
    -- Only something new is news: a dressed wound or one she already spoke of is not (it was said again as it changed).
    if hurt and news and dist(npc, dog) < 15 and quiet(npc, player) then
        s.dogHurtSeen = now
        local cut = DV.needsDressing(dog)
        local has = cut and DV.bandage(npc) and "You carry a bandage for it." or (not cut and DV.medicine(npc, dog)
            and "You carry medicine that helps.") or "You carry nothing that treats it."
        local doing = LLMNPC_Routine and LLMNPC_Routine.isActive and LLMNPC_Routine.isActive()
            and " You are on your chores at home: your next round sees to the dog with what you have."
            or (cut and DV.bandage(npc) and " It is bleeding: see to it now (tend_animals with task treat), and tell him."
            or " Tell him, and offer to see to the dog yourself (tend_animals with task treat); start only when he says yes.")
        tell("You notice " .. (s.dogName or "his dog") .. " is hurt: " .. hurt .. ". " .. has .. doing
            .. " You love that dog; it shows.", true)
        return
    end
    -- Now and then, when it is quiet and the dog is close, she gives it some attention.
    if s.dogMet and getTimestampMs() > (s.nextPet or 0) and dist(npc, dog) < 3 and quiet(npc, player) then
        s.nextPet = getTimestampMs() + 600000 + ZombRand(600000)
        pcall(function() npc:faceThisObject(dog) end)
        cheer(npc, 5)
        tell("You crouch and give " .. (s.dogName or "his dog") .. " a good scratch behind the ears. Say something to"
            .. " the dog or to him only if it fits.", false)
    end
end

------------------------------------------------------------------------------------------------------------------
-- Her bed (2026-12-10; her level 4 event). Until it, she never shares his bed (LLMNPC_Bed: another bed, or the
-- floor). At the top of level 4, the first night they are both home and safe and he lies down to sleep, she stops
-- him: she comes to his room, the view glances over to her, and in her window she asks to sleep with him, nervous,
-- denying it means anything. His answer is only half a choice: say no and she squeezes in anyway. It opens her bond
-- past level 4, and from then on she sleeps in his bed (the floor beside it, if it is a single). Not romance by itself.

Amy.BED_LEVEL = 4
Amy.BED_WALK_SECONDS = 15        -- then she is simply there (in his room, beside him)
Amy.BED_REACH = 2.2
Amy.BED_GIVE_UP_SECONDS = 45     -- she never got to him (no room beside him): his night goes on without it
Amy.BED_QUIET_TILES = 12         -- no dead this close (a town house rarely has none within 20)

local bedNow = nil               -- the moment under way: { player, bed, proceed, phase, since, single }

local function besideHim(player)
    local at = player:getCurrentSquare()
    if not at then return nil end
    local best, bestGap = nil, nil
    for dx = -1, 1 do
        for dy = -1, 1 do
            local sq = getCell():getGridSquare(at:getX() + dx, at:getY() + dy, at:getZ())
            if sq and (dx ~= 0 or dy ~= 0) and sq:isFree(false) and sq:getRoom() == at:getRoom()
                and not at:isBlockedTo(sq) then
                local gap = math.abs(dx) + math.abs(dy)
                if not bestGap or gap < bestGap then best, bestGap = sq, gap end
            end
        end
    end
    return best
end

-- Why she can't sleep alone tonight: the cold when it is cold, else the noises outside or her dad.
local function bedReason()
    local ok, t = pcall(function() return getClimateManager():getTemperature() end)
    if ok and t and t < 12 then
        return "it is freezing at night and you just can't get warm on your own", "the cold"
    end
    if ZombRand(2) == 0 then
        return "you keep hearing them outside, scratching and moaning, and lying alone with it you can't sleep", "the noises"
    end
    return "you haven't slept right since your dad went missing; alone in the dark it all comes back", "the nightmares"
end

local function bedBeats(single)
    local reason, short = bedReason()
    local where = single and "on the floor in his room" or "in his bed"
    return {
        "It is late and you are both home, safe. He is about to go to sleep in his room, and you come to him, unable to"
            .. " sleep. Tell him why, plainly and a little awkwardly: " .. reason .. ". Don't ask him anything yet, and only"
            .. " talk for now: stay where you are. One or two short sentences. Your face: shy.",
        "Now ask him if you can sleep " .. where .. " tonight. You are nervous about asking and quick to deny it means"
            .. " anything: you don't like him like that, it is just " .. short .. ". Awkward, a little defensive, short."
            .. " Not a speech. Only talk: wait for his answer. Your face: shy.",
    }, {
        yes = "He said yes. Act like it is no big deal and brush it off quickly; maybe a little relieved. One short line."
            .. " Your face: shy.",
        no = (single and "He said no. You put your blanket down on his floor anyway, grumbling at him. One short line."
            or "He said no. You climb into his bed anyway, grumbling at him, not taking no for an answer. One short line.")
            .. " Pout, don't rage. Your face: sulking.",
    }
end

local function bedDone(npc)
    local s = store()
    s.bedScene = "done"
    s.bedDay = math.floor(hours() / 24)
    if LLMNPC_Affinity then
        LLMNPC_Affinity.unlockGate(Amy.BED_LEVEL, "sharing his bed")
        local short = (Amy.BED_LEVEL + 1) * LLMNPC_Affinity.PER_LEVEL - LLMNPC_Affinity.points()
        if short > 0 then LLMNPC_Affinity.add(short, "sharing his bed", nil) end
    end
    log("bed scene done")
end

local function playBedScene(npc)
    local now = bedNow
    local beats, answers = bedBeats(now.single)
    local function finish()
        if LLMNPC_Choice then LLMNPC_Choice.close() end
        bedNow = nil
        LLMNPC_Packs.hold(false)
        now.proceed()
    end
    local function answered(yes)
        -- Settled now, before her answer: whatever her brain does next, his bed is theirs.
        bedDone(npc)
        npc:setHisBed(now.bed, true)
        if LLMNPC_Bed then
            LLMNPC_Bed.remember(now.bed)
            LLMNPC_Bed.release()
        end
        tell(yes and answers.yes or answers.no, true)
        LLMNPC_Choice.await(yes and "shy" or "sulking", finish, 30000)
    end
    -- Her faces (2026-12-10): shy while she explains and asks, sulking if he says no.
    tell(beats[1], true)
    LLMNPC_Choice.await("shy", function()
        tell(beats[2], true)
        LLMNPC_Choice.awaitThenAsk("shy", {
            { text = LLMNPC_T("Okay."), pick = function() answered(true) end },
            { text = LLMNPC_T("No."), pick = function() answered(false) end },
        }, 30000, LLMNPC_T(now.single and "...Can I sleep in here tonight? On the floor." or "...Can I sleep in here tonight?"))
    end, 30000)
end

-- Each second while the moment is under way: she comes to him, the view glances to her, then her window.
local function watchBed(npc, player)
    local now = bedNow
    if not now then return end
    local t = getTimestampMs()
    local tooFar = dist(player, now.bed:getSquare()) > 4
    local stuck = now.phase == "coming" and t - now.since > Amy.BED_GIVE_UP_SECONDS * 1000
    if now.phase ~= "scene" and (tooFar or stuck or player:isAsleep()
            or zombiesNear(player:getX(), player:getY(), Amy.BED_QUIET_TILES) > 0 or npc:downPhase() ~= "up") then
        log("bed scene called off (" .. (tooFar and "he left the bed" or stuck and "she could not get to him"
            or player:isAsleep() and "he is asleep" or "not safe") .. ")")
        bedNow = nil
        LLMNPC_Packs.hold(false)
        if LLMNPC_Bed then LLMNPC_Bed.release() end
        return
    end
    if now.phase == "coming" then
        local d = dist(npc, player)
        if d <= Amy.BED_REACH then
            npc:halt()
            now.phase, now.since = "glance", t
            if NpcCamera then pcall(NpcCamera.glance, npc:getX(), npc:getY(), npc:getZ(), 1.5) end
            return
        end
        local spot = besideHim(player)
        if t - now.since > Amy.BED_WALK_SECONDS * 1000 and spot then
            local x, y, z = spot:getX() + 0.5, spot:getY() + 0.5, spot:getZ()
            npc:halt()
            npc:setX(x) npc:setLastX(x) npc:setY(y) npc:setLastY(y) npc:setZ(z) npc:setLastZ(z)
            log("bed scene: she is at his side (walk took too long)")
        elseif spot and not now.walking then
            now.walking = true
            npc:walkTo(spot:getX() + 0.5, spot:getY() + 0.5, spot:getZ())
        end
    elseif now.phase == "glance" then
        npc:faceThisObject(player)
        player:faceThisObject(npc)
        if t - now.since > 2500 then
            now.phase = "scene"
            playBedScene(npc)
        end
    end
end

function Amy.sharesBed()
    return LLMNPC_Affinity ~= nil and LLMNPC_Affinity.gateOpen(Amy.BED_LEVEL)
end

function Amy.beforeSleep(npc, player, bed, proceed)
    if bedNow or not LLMNPC_Affinity or not LLMNPC_Affinity.atGate(Amy.BED_LEVEL) then return false end
    if not (bed and NpcBody.isRealBed(bed)) then return false end
    if not (LLMNPC_Bed and LLMNPC_Bed.atHome(npc) and LLMNPC_Bed.atHome(player)) then return false end
    if npc:downPhase() ~= "up" or npc:sleepingNow() or dist(npc, player) > 40 then return false end
    if zombiesNear(player:getX(), player:getY(), Amy.BED_QUIET_TILES) > 0 then return false end
    if LLMNPC_Choice and LLMNPC_Choice.isOpen() then return false end
    local sprite = bed:getSprite()
    local grid = sprite and sprite:getSpriteGrid()
    local single = not (grid and grid:getWidth() >= 2 and grid:getHeight() >= 2)
    bedNow = { player = player, bed = bed, proceed = proceed, phase = "coming", since = getTimestampMs(), single = single }
    LLMNPC_Packs.hold(true)
    log("bed scene: he lies down at the top of level 4; she comes to him (" .. (single and "single" or "double") .. " bed)")
    return true
end

------------------------------------------------------------------------------------------------------------------
-- Her level 9 event (2026-12-11): at the top of level 9, a quiet moment at home where she says what he is to her.
-- Two ways in, whichever comes first: he starts bandaging himself while they are both home and safe, and she takes
-- over (cleans it, bandages it, with his bandage); or, after CARE_QUIET_DAYS at the top, he gives her a gift at home
-- (his choice when: 2026-12-11, not out of nowhere). Then the view moves in on them and her window opens. Never
-- shown romance (her bond is not "love"): she meant to go her own way one day, and doesn't any more; he is the most
-- important person in her life, and she asks him never to leave her. In love mode: she asks if she can kiss him;
-- yes is a fade to black, "not yet" costs nothing. Either way level 9 opens. Her dad and her losses stay out of it:
-- the locket scene has those.

Amy.CARE_LEVEL = 9
Amy.CARE_QUIET_DAYS = 3          -- at the top this long without the bandage moment: his next gift at home opens it
Amy.CARE_NEAR = 20               -- she comes to him from this close
Amy.CARE_TREAT_SECONDS = 40      -- the bandaging, at most

local careNow = nil              -- { route = "bandage"|"gift", gift, phase, since, walking }

local function careBeats(route, love, gift)
    local opening = route == "turn"
        and "Lately he has told you, more than once, how he feels about you, and you have not stopped thinking about it."
            .. " Now it is quiet and you come to him. Start, awkwardly: one or two short sentences, not the thing itself"
            .. " yet. Leave your dad and the people you lost out of it. Only talk: stay where you are. Your face: shy."
        or route == "bandage"
        and "He was about to bandage his own wound at home. You stopped him and took the bandage from him. Tell him to"
            .. " sit still and let you do it, half scolding, half worried. You are going to clean and bandage it now (that"
            .. " happens on its own: no step for it). Leave your dad and the people you lost out of it. Only talk: stay"
            .. " where you are. One or two short sentences."
            .. " Your face: sad."
        or "He just gave you " .. (gift or "something") .. ". It is a small thing, and it gets to you more than it should."
            .. " There is something you have been meaning to tell him and keep not saying, and this is the moment."
            .. " Thank him and start, awkwardly: one or two short sentences, not the thing itself yet. Leave your dad and"
            .. " the people you lost out of it. Only talk: stay where you are. Your face: shy."
    local heart = love
        and "Now say it, quietly and plainly: you never planned on falling for anyone, least of all now, with the world"
            .. " ending, and you have; you love him. Leave your dad and the people you lost out of it. Genuine, not a"
            .. " speech, not a quip. Two or three short sentences. Only talk: stay where you are. Your face: loving."
        or "Now say it, quietly and plainly: when you joined him you figured you would split up sooner or later, the"
            .. " way everyone does now, and you don't want that any more. He is the most important person in your life."
            .. " Ask him to promise he will never leave you alone out here. Leave your dad and the people you lost out of"
            .. " it. Genuine, not a speech, not a quip, and not romantic. Two or three short sentences. Only talk: stay"
            .. " where you are. Your face: sad."
    return opening, heart
end

local function careDone()
    local s = store()
    s.careScene = "done"
    if LLMNPC_Affinity then
        LLMNPC_Affinity.unlockGate(Amy.CARE_LEVEL, "what he is to her")
        local short = (Amy.CARE_LEVEL + 1) * LLMNPC_Affinity.PER_LEVEL - LLMNPC_Affinity.points()
        if short > 0 then LLMNPC_Affinity.add(short, "what he is to her", nil) end
    end
    log("level 9 scene done")
end

local function endCare()
    careNow = nil
    LLMNPC_Packs.hold(false)
    if LLMNPC_Moments then LLMNPC_Moments.pullBack() end
    if LLMNPC_Choice then LLMNPC_Choice.close() end
end

local function playCareHeart(npc)
    local love = LLMNPC_Affinity and LLMNPC_Affinity.bond and LLMNPC_Affinity.bond() == "love"
    local _, heart = careBeats(careNow.route, love, careNow.gift)
    careDone()
    tell(heart, true)
    if not love then
        LLMNPC_Choice.await("sad", endCare, 30000)
        return
    end
    LLMNPC_Choice.await("loving", function()
        tell("Now ask him, shy and quiet, if you can kiss him. Only ask: wait for his answer. One short line."
            .. " Your face: shy.", true)
        store().kissOk = true    -- asked once: he may kiss her any time after, whatever he answers
        LLMNPC_Choice.awaitThenAsk("shy", {
            { text = LLMNPC_T("Yes."), pick = function()
                local player = LLMNPC_Base.player()
                local function after()
                    tell("You kissed him. Say one soft, short line after, still close to him. Your face: loving.", true)
                    LLMNPC_Choice.await("loving", endCare, 30000)
                end
                if LLMNPC_Moments and player then LLMNPC_Moments.kiss(npc, player, after) else after() end
            end },
            { text = LLMNPC_T("Not yet."), pick = function()
                tell("He said not yet, gently. You are fine with it, really, a little embarrassed. One short line."
                    .. " Your face: shy.", true)
                LLMNPC_Choice.await("shy", endCare, 30000)
            end },
        }, 30000, LLMNPC_T("...Can I kiss you?"))
    end, 30000)
end

local function playCare(npc, player)
    local opening = careBeats(careNow.route, false, careNow.gift)
    tell(opening, true)
    LLMNPC_Choice.await(careNow.route == "bandage" and "sad" or "shy", function()
        if careNow.route ~= "bandage" then
            playCareHeart(npc)
            return
        end
        -- She does it now (her own treat: every open wound, worst first), the window back once she is done.
        LLMNPC_Choice.close()
        careNow.phase, careNow.since = "treating", getTimestampMs()
        npc:treat(player)
    end, 30000)
end

local function careSafe(npc, player)
    return zombiesNear(player:getX(), player:getY(), Amy.BED_QUIET_TILES) == 0 and npc:downPhase() == "up"
        and not npc:sleepingNow() and not player:isAsleep()
end

local function careMayStart(npc, player)
    if careNow or bedNow or store().careScene == "done" then return false end
    if not (LLMNPC_Affinity and LLMNPC_Affinity.atGate(Amy.CARE_LEVEL)) then return false end
    if not (LLMNPC_Bed and LLMNPC_Bed.atHome(npc) and LLMNPC_Bed.atHome(player)) then return false end
    if dist(npc, player) > Amy.CARE_NEAR or not careSafe(npc, player) then return false end
    return not (LLMNPC_Choice and LLMNPC_Choice.isOpen())
end

-- After her level 9 moment as friends, his feelings can still turn it (2026-12-11): the first time they are
-- home and safe once her bond is love, she comes to him and the love half of the moment plays (kiss question included).
local function turnMayStart(npc, player)
    local s = store()
    if careNow or bedNow or s.careScene ~= "done" or s.kissOk then return false end
    if not (LLMNPC_Affinity and LLMNPC_Affinity.bond and LLMNPC_Affinity.bond() == "love") then return false end
    if not (LLMNPC_Bed and LLMNPC_Bed.atHome(npc) and LLMNPC_Bed.atHome(player)) then return false end
    if dist(npc, player) > Amy.CARE_NEAR or not careSafe(npc, player) then return false end
    return not (LLMNPC_Choice and LLMNPC_Choice.isOpen())
end

local function startCare(route, gift)
    careNow = { route = route, gift = gift, phase = "coming", since = getTimestampMs() }
    LLMNPC_Packs.hold(true)
    log("level 9 scene (" .. route .. "): she comes to him")
end

-- His gift at home opens it, once she has been at the top CARE_QUIET_DAYS (Amy.onGift).
function Amy.careGift(npc, player, item)
    local s = store()
    if not s.careSince or hours() - s.careSince < Amy.CARE_QUIET_DAYS * 24 or not careMayStart(npc, player) then
        return false
    end
    startCare("gift", item:getDisplayName())
    return true
end

-- Each second: how long she has been at the top, and the moment under way.
local function watchCare(npc, player)
    local s = store()
    if s.careScene ~= "done" and LLMNPC_Affinity and LLMNPC_Affinity.atGate(Amy.CARE_LEVEL) then
        s.careSince = s.careSince or hours()
    end
    if not careNow and turnMayStart(npc, player) then startCare("turn") end
    local now = careNow
    if not now then return end
    local t = getTimestampMs()
    if now.phase ~= "scene" and now.phase ~= "treating" and not careSafe(npc, player) then
        log("level 9 scene called off (not safe)")
        endCare()
        return
    end
    if now.phase == "coming" then
        if dist(npc, player) <= Amy.BED_REACH then
            npc:halt()
            now.phase, now.since = "closer", t
            if LLMNPC_Moments then LLMNPC_Moments.pushIn(2) end
            if NpcCamera then pcall(NpcCamera.glance, (npc:getX() + player:getX()) / 2, (npc:getY() + player:getY()) / 2,
                npc:getZ(), 2.0) end
            return
        end
        local spot = besideHim(player)
        if t - now.since > Amy.BED_WALK_SECONDS * 1000 and spot then
            local x, y, z = spot:getX() + 0.5, spot:getY() + 0.5, spot:getZ()
            npc:halt()
            npc:setX(x) npc:setLastX(x) npc:setY(y) npc:setLastY(y) npc:setZ(z) npc:setLastZ(z)
        elseif spot and not now.walking then
            now.walking = true
            npc:walkTo(spot:getX() + 0.5, spot:getY() + 0.5, spot:getZ())
        elseif not spot and t - now.since > Amy.BED_GIVE_UP_SECONDS * 1000 then
            log("level 9 scene called off (no room beside him)")
            endCare()
        end
    elseif now.phase == "closer" then
        npc:faceThisObject(player)
        player:faceThisObject(npc)
        if t - now.since > 2000 then
            now.phase = "scene"
            playCare(npc, player)
        end
    elseif now.phase == "treating" then
        if npc:result() ~= "treating" or t - now.since > Amy.CARE_TREAT_SECONDS * 1000 then
            now.phase = "scene"
            npc:faceThisObject(player)
            playCareHeart(npc)
        end
    end
end

function Amy.beforeSelfBandage(npc, player, action)
    if not careMayStart(npc, player) then return false end
    -- His bandage is hers to use (she treats with what she carries).
    local item = action.item
    if item and item:getContainer() then
        item:getContainer():Remove(item)
        npc:getInventory():AddItem(item)
    end
    startCare("bandage")
    return true
end

------------------------------------------------------------------------------------------------------------------
-- Kissing her (2026-12-11): once she has asked him in her level 9 moment, yes or not yet, he may kiss her any
-- time from his right-click menu on her. The same kiss as the first time, and a small lift to both moods;
-- after KISS_CHEER_MOST kisses inside KISS_WINDOW_HOURS the lift stops until the window has passed (no farming).

Amy.HUG_LEVEL = 5                 -- hugs from here (2026-12-12: earlier than the kiss)
Amy.KISS_CHEER = 10              -- out of 100 (a cigarette: 20)
Amy.KISS_CHEER_MOST = 3
Amy.KISS_WINDOW_HOURS = 6        -- in-game hours

local kissing = false

-- A kiss or a hug (2026-12-12: a hug for those who keep her a friend; the same lift, the same limit). The game
-- has no animation for either: both are our own clips (LLMNPC_Moments.together, 2026-12-24; a kiss was a fade before). done: "kissed" or "hugged".
local function closeMoment(npc, player, done)
    if kissing then return end
    kissing = true
    local s = store()
    local now = hours()
    local recent = {}
    for _, at in ipairs(s.kisses or {}) do
        if now - at < Amy.KISS_WINDOW_HOURS then recent[#recent + 1] = at end
    end
    local cheers = #recent < Amy.KISS_CHEER_MOST
    recent[#recent + 1] = now
    s.kisses = recent
    pcall(function() npc:faceThisObject(player) player:faceThisObject(npc) end)
    local function after()
        kissing = false
        if cheers then
            cheer(npc, Amy.KISS_CHEER)
            cheer(player, Amy.KISS_CHEER)
        end
        LLMNPC_Packs.tell(#recent == 1 and "He just " .. done .. " you. React the way you would: one short line."
            or "He just " .. done .. " you again (" .. #recent .. " times in the last few hours, hugs and kisses together)."
                .. " React the way you would: one short line.", true)
    end
    if not LLMNPC_Moments then after() return end
    if done == "hugged" then LLMNPC_Moments.embrace(npc, player, after) else LLMNPC_Moments.kiss(npc, player, after) end
end

function Amy.herMenu(npc, player, context)
    local s = store()
    if npc:isAsleep() or dist(npc, player) > 3 or npc:getZ() ~= player:getZ() then return end
    local name = npc.getDescriptor and npc:getDescriptor():getForename() or "her"
    -- A hug from HUG_LEVEL on (after her bed moment), friends or love.
    if LLMNPC_Affinity and LLMNPC_Affinity.level() >= Amy.HUG_LEVEL then
        context:addOption(LLMNPC_T("Hug %1", name), nil, function() closeMoment(npc, player, "hugged") end)
    end
    if s.kissOk and LLMNPC_Affinity and LLMNPC_Affinity.bond and LLMNPC_Affinity.bond() == "love" then
        context:addOption(LLMNPC_T("Kiss %1", name), nil, function() closeMoment(npc, player, "kissed") end)
    end
end

------------------------------------------------------------------------------------------------------------------
-- Hooks

local sceneChecked = false

function Amy.onEverySecond(npc, player)
    if not player then return end
    local s = store()
    if not sceneChecked then
        sceneChecked = true
        if s.pendantScene == "playing" then s.pendantScene = "due" end   -- saved mid-scene: play it again
    end
    hum(npc)
    -- The pendant in her things, however he got it to her.
    if s.father ~= "given" then
        local pendant = npc:getInventory():getFirstTypeRecurse(Amy.PENDANT)
        if pendant then Amy.gotPendant(npc, pendant) end
    end
    watchFather(npc, player, s)
    watchPendantScene(npc, player, s)
    watchCraving(npc, player, s)
    watchDog(npc, player, s)
    watchBed(npc, player)
    watchCare(npc, player)
end

-- Her keepsakes (2026-12-20: supplies are shared, but a few things are hers to refuse): her father's pendant,
-- the earrings she wears, and the bat and the light she set out with (named once per save, first == true; a later bat is only a bat).
function Amy.keepsakes(npc, first)
    local out, haveBat, haveLight = {}, not first, not first
    local all = npc:getInventory():getAllEvalRecurse(function() return true end)
    local bat, light
    for i = 0, all:size() - 1 do
        local item = all:get(i)
        local kind = item:getFullType()
        local marked = item:hasModData() and item:getModData().LLMNPC_keepsake ~= nil
        local isLight = false
        for _, l in ipairs(Amy.LIGHTS) do if l == kind then isLight = true end end
        if kind == Amy.PENDANT then out[#out + 1] = item
        elseif first and string.sub(kind, 1, 13) == "Base.Earring_" and npc:getWornItems():contains(item) then out[#out + 1] = item
        elseif kind == Amy.weapon then
            if marked then haveBat = true elseif not bat or npc:getPrimaryHandItem() == item then bat = item end
        elseif isLight then
            if marked then haveLight = true elseif not light then light = item end
        end
    end
    if bat and not haveBat then out[#out + 1] = bat end
    if light and not haveLight then out[#out + 1] = light end
    return out
end

-- What she is glad to be handed without it being a gift: a smoke.
function Amy.likes(npc, item)
    local t = item:getFullType()
    return Amy.SMOKES[t] == true or t == Amy.PACK or t == Amy.CARTON
end

function Amy.onGift(npc, player, item)
    if item:getFullType() == Amy.PENDANT then
        Amy.gotPendant(npc, item)
        return true
    end
    if Amy.SMOKES[item:getFullType()] then
        if LLMNPC_Affinity then pcall(LLMNPC_Affinity.gift, item) end
        Amy.smoke(npc, item, true)
        return true
    end
    if item:getFullType() == Amy.PACK or item:getFullType() == Amy.CARTON then
        if LLMNPC_Affinity then pcall(LLMNPC_Affinity.gift, item) end
        local single = oneOutOf(npc, item)
        if single then Amy.smoke(npc, single, true) end
        return true
    end
    if Amy.careGift(npc, player, item) then
        if LLMNPC_Affinity then pcall(LLMNPC_Affinity.gift, item) end
        return true
    end
    return false
end

function Amy.facts(_, player)
    local s = store()
    local out = {}
    if s.father == "seen" then
        out[#out + 1] = "Your father, Jonathan, is out there among the dead; you have seen him."
    elseif s.father == "down" then
        out[#out + 1] = "Your father, Jonathan, turned and was put down; his locket is still on his body."
    elseif s.father == "given" then
        out[#out + 1] = "Your father, Jonathan, turned and was put down. The player gave you his locket, and you wear it."
    end
    if s.bedScene == "done" then
        out[#out + 1] = "At home you sleep in his bed with him (or on his floor, if it is a single) since the night you"
            .. " asked him. It doesn't mean anything, you tell yourself."
    end
    if s.careScene == "done" then
        out[#out + 1] = "One day at home you told him what he is to you."
            .. (LLMNPC_Affinity and LLMNPC_Affinity.bond and LLMNPC_Affinity.bond() == "love" and " You love him, and he knows."
                or " He is the most important person you have left.")
    end
    if s.dogName then
        out[#out + 1] = "The player has a dog called " .. s.dogName .. "; you adore it."
    end
    return out
end

LLMNPC_Packs.register("amy", Amy)
