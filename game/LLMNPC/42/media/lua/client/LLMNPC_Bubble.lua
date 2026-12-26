-- Her words over her head in pieces (2026-12-12: a long line made one huge bubble). Display only: her brain's
-- line is unchanged, and her chat box shows it whole. The line is cut into pieces of a sentence or so: short
-- sentences together up to MOST_CHARS, a longer one broken at a comma, else at a space. Each piece stays long enough
-- to read (MS_PER_CHAR, at least LEAST_MS) before the next; one with more to come ends in " -", so they read as one line.
-- The bridge's bubble command hands the finished line here (LLMNPC_Bubble.say), once: shown while it streamed in, the
-- bubble showed the whole line and then its pieces again (2026-12-14). OnTick shows the pieces.

LLMNPC_Bubble = LLMNPC_Bubble or {}
local B = LLMNPC_Bubble

B.MOST_CHARS = 70
B.MS_PER_CHAR = 45
B.LEAST_MS = 1400
B.MORE = " -"

local function trim(s) return (s:gsub("^%s+", ""):gsub("%s+$", "")) end

-- A sentence too long for one piece: at the last comma (or ; or dash) that leaves a fair first part, else a space.
local function breakLong(s, out)
    while #s > B.MOST_CHARS do
        local cut
        for i = B.MOST_CHARS, math.floor(B.MOST_CHARS / 3), -1 do
            local ch = s:sub(i, i)
            if (ch == "," or ch == ";" or ch == ":") and s:sub(i + 1, i + 1) == " " then cut = i break end
        end
        if not cut then
            for i = B.MOST_CHARS, math.floor(B.MOST_CHARS / 3), -1 do
                if s:sub(i, i) == " " then cut = i break end
            end
        end
        if not cut then cut = B.MOST_CHARS end
        out[#out + 1] = trim(s:sub(1, cut))
        s = trim(s:sub(cut + 1))
    end
    if s ~= "" then out[#out + 1] = s end
end

-- Where a Chinese sentence ends (no space follows it): its marks by number, as a Lua file cannot hold them:
-- the full stop, the exclamation and question marks, the ellipsis; then a closing quote.
local ENDS = { [0x3002] = true, [0xFF01] = true, [0xFF1F] = true, [0x2026] = true }
local function chineseEnd(s)
    for i = 1, #s do
        if ENDS[string.byte(s, i)] then
            local e = i
            while e < #s and (ENDS[string.byte(s, e + 1)] or string.byte(s, e + 1) == 0x201D) do e = e + 1 end
            return i, e
        end
    end
    return nil
end

-- The pieces of a line, in order.
function B.pieces(text)
    text = trim(tostring(text or ""))
    local sentences = {}
    local rest = text
    while rest ~= "" do
        -- A sentence ends at . ! ? (a run of them, "..." too) and a closing quote, then a space.
        local s, e = rest:find("[%.!%?]+[\"']?%s+")
        local cs, ce = chineseEnd(rest)
        if cs and ce < #rest and (not s or cs < s) then s, e = cs, ce end
        if not s then
            sentences[#sentences + 1] = rest
            break
        end
        sentences[#sentences + 1] = trim(rest:sub(1, e))
        rest = rest:sub(e + 1)
    end
    local out, piece = {}, ""
    for _, sentence in ipairs(sentences) do
        if #sentence > B.MOST_CHARS then
            if piece ~= "" then out[#out + 1] = piece piece = "" end
            local parts = {}
            breakLong(sentence, parts)
            for i, p in ipairs(parts) do
                if i < #parts then out[#out + 1] = p else piece = p end
            end
        elseif piece == "" then
            piece = sentence
        elseif #piece + 1 + #sentence <= B.MOST_CHARS then
            piece = piece .. " " .. sentence
        else
            out[#out + 1] = piece
            piece = sentence
        end
    end
    if piece ~= "" then out[#out + 1] = piece end
    return out
end

-- Her finished line: its pieces from the first.
function B.say(text)
    B.text = tostring(text or "")
    B.index, B.shown, B.since = 1, nil, 0
    B.show()
end

function B.show()
    local npc = LLMNPC_Link and LLMNPC_Link.npc and LLMNPC_Link.npc()
    if not npc or not B.text then return end
    local pieces = B.pieces(B.text)
    if #pieces == 0 then return end
    local now = getTimestampMs()
    local i = math.min(B.index or 1, #pieces)
    -- On to the next piece once this one has been up long enough to read.
    if B.shown and i < #pieces and now - (B.since or 0) >= math.max(B.LEAST_MS, #pieces[i] * B.MS_PER_CHAR) then
        i = i + 1
        B.shown = nil
    end
    B.index = i
    if not B.shown then
        B.since = now
        B.shown = pieces[i]
        npc:addLineChatElement(i < #pieces and pieces[i] .. B.MORE or pieces[i])
    end
    if i == #pieces then B.text = nil end   -- the last piece is up: nothing more to do for this line
end

if not B.hooked then
    B.hooked = true
    Events.OnTick.Add(function() pcall(B.show) end)
end
