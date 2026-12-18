-- Installed by wow-forever-android. Listens to recent whisper partners and paints a tiny
-- 2px-tall self-calibrating pixel strip at TOPRIGHT(-2, -7) (below WFP_SoftKeyboard and
-- WFP_NavigationAssist, independent of WFP_ActionBars / ActionBars.lua).

local CELL, HEIGHT = 1, 2
local VERSION = 1
local MAX_WHISPERS = 4
local MAX_NAME_BYTES = 48
local LEVELS = { 0, 85 / 255, 170 / 255, 1 }
local SIG = {
    { 1, 0, 1 }, -- magenta (sig 5)
    { 0, 1, 0 }, -- green   (sig 2)
    { 0, 1, 1 }, -- cyan    (sig 3)
    { 1, 0, 0 }, -- red     (sig 4)
}
local CAL = {
    { 0, 85 / 255, 170 / 255 }, -- L0, L1, L2
    { 170 / 255, 85 / 255, 1 }, -- L2, L1, L3
}

local function wireSum(sum, value)
    return (sum * 31 + value) % 4093
end

local function encode6(v)
    v = math.floor(v) % 64
    local r = math.floor(v / 16) % 4
    local g = math.floor(v / 4) % 4
    local b = v % 4
    return { LEVELS[r + 1], LEVELS[g + 1], LEVELS[b + 1] }
end

local function sanitizeName(raw)
    if type(raw) ~= "string" then return nil end
    if issecretvalue and issecretvalue(raw) then return nil end
    local ok, cleaned = pcall(function()
        -- Strip ASCII control characters and trim outer whitespace.
        local s = raw:gsub("[%z\1-\31\127]", "")
        s = s:match("^%s*(.-)%s*$")
        if not s or #s == 0 then return nil end
        if #s <= MAX_NAME_BYTES then return s end
        local cut = MAX_NAME_BYTES
        -- Do not split a multi-byte UTF-8 sequence (continuation bytes are 0x80..0xBF).
        while cut > 0 do
            local nextByte = string.byte(s, cut + 1)
            if not nextByte or nextByte < 128 or nextByte >= 192 then break end
            cut = cut - 1
        end
        if cut <= 0 then return nil end
        return s:sub(1, cut)
    end)
    if not ok then return nil end
    return cleaned
end

local function shortKey(name)
    local dash = name:find("-", 1, true)
    local base = dash and name:sub(1, dash - 1) or name
    return string.lower(base)
end

local function recordWhisper(list, rawName)
    local name = sanitizeName(rawName)
    if not name then return false end
    local fullLower = string.lower(name)
    local hasRealm = name:find("-", 1, true) ~= nil
    local baseKey = shortKey(name)

    local existingIdx = nil
    for i = 1, #list do
        local item = list[i]
        if string.lower(item) == fullLower then
            existingIdx = i
            break
        end
        -- If the same character previously appeared without -Realm (or with -Realm),
        -- deduplicate and keep the latest representation.
        if shortKey(item) == baseKey and (hasRealm or item:find("-", 1, true) == nil) then
            existingIdx = i
            break
        end
    end

    if existingIdx == 1 and list[1] == name then
        return false
    end
    if existingIdx then
        table.remove(list, existingIdx)
    end
    table.insert(list, 1, name)
    while #list > MAX_WHISPERS do
        table.remove(list)
    end
    return true
end

local function buildCells(whispers, seq)
    local bytes = {}
    local count = math.min(#whispers, MAX_WHISPERS)
    bytes[1] = count
    for i = 1, count do
        local name = whispers[i]
        local len = math.min(#name, MAX_NAME_BYTES)
        bytes[#bytes + 1] = len
        for j = 1, len do
            bytes[#bytes + 1] = string.byte(name, j)
        end
    end
    local payloadLen = #bytes

    local out = {}
    for i = 1, #SIG do out[#out + 1] = SIG[i] end
    for i = 1, #CAL do out[#out + 1] = CAL[i] end
    out[#out + 1] = encode6(VERSION)
    out[#out + 1] = encode6(seq % 64)
    out[#out + 1] = encode6(math.floor(payloadLen / 64))
    out[#out + 1] = encode6(payloadLen % 64)

    -- Pack payload bytes 3 -> 4 six-bit cells (minimal cells for trailing 1 or 2 bytes).
    local i = 1
    while i <= payloadLen do
        local rem = payloadLen - i + 1
        local b0 = bytes[i] or 0
        local b1 = bytes[i + 1] or 0
        local b2 = bytes[i + 2] or 0
        local n = b0 * 65536 + b1 * 256 + b2
        out[#out + 1] = encode6(math.floor(n / 262144) % 64)
        out[#out + 1] = encode6(math.floor(n / 4096) % 64)
        if rem >= 2 then
            out[#out + 1] = encode6(math.floor(n / 64) % 64)
        end
        if rem >= 3 then
            out[#out + 1] = encode6(n % 64)
        end
        i = i + 3
    end

    local sum = 0
    sum = wireSum(sum, VERSION)
    sum = wireSum(sum, seq % 64)
    sum = wireSum(sum, payloadLen)
    for k = 1, payloadLen do
        sum = wireSum(sum, bytes[k])
    end
    out[#out + 1] = encode6(math.floor(sum / 64))
    out[#out + 1] = encode6(sum % 64)
    return out, bytes, sum
end

-- Export pure helpers for unit testing.
WFP_ChatChannels = {
    VERSION = VERSION,
    MAX_WHISPERS = MAX_WHISPERS,
    MAX_NAME_BYTES = MAX_NAME_BYTES,
    sanitizeName = sanitizeName,
    recordWhisper = recordWhisper,
    buildCells = buildCells,
    wireSum = wireSum,
}

if not CreateFrame or not UIParent then
    return
end

local strip = CreateFrame("Frame", "WFP_ChatChannelsStrip", UIParent)
strip:SetFrameStrata("TOOLTIP")
strip:SetFrameLevel(254)
strip:EnableMouse(false)
if strip.SetIgnoreParentScale then strip:SetIgnoreParentScale(true) end
if strip.SetIgnoreParentAlpha then strip:SetIgnoreParentAlpha(true) end

local cells = {}
local recentWhispers = {}
local seq = 0
local forceAcc = 0

local function layout(totalCells)
    local _, h = GetPhysicalScreenSize()
    local parentScale = not strip.SetIgnoreParentScale and UIParent:GetEffectiveScale() or 1
    if h and h > 0 and parentScale > 0 then
        strip:SetScale(768 / h / parentScale)
    end
    strip:ClearAllPoints()
    strip:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -2, -7)
    strip:SetSize(totalCells * CELL, HEIGHT)
end

local function ensureCell(i)
    local t = cells[i]
    if not t then
        t = strip:CreateTexture(nil, "OVERLAY")
        t:SetPoint("TOPLEFT", strip, "TOPLEFT", (i - 1) * CELL, 0)
        t:SetSize(CELL, HEIGHT)
        if t.SetSnapToPixelGrid then t:SetSnapToPixelGrid(true) end
        if t.SetTexelSnappingBias then t:SetTexelSnappingBias(0) end
        cells[i] = t
    end
    return t
end

local function paint()
    local encoded = buildCells(recentWhispers, seq)
    layout(#encoded)
    for i = 1, #encoded do
        local rgb = encoded[i]
        local t = ensureCell(i)
        t:SetColorTexture(rgb[1], rgb[2], rgb[3], 1)
        t:Show()
    end
    for i = #encoded + 1, #cells do
        cells[i]:Hide()
    end
    strip:Show()
end

strip:SetScript("OnUpdate", function(_, elapsed)
    forceAcc = forceAcc + elapsed
    if forceAcc < 0.8 then return end
    forceAcc = 0
    paint()
end)

strip:RegisterEvent("PLAYER_LOGIN")
strip:RegisterEvent("PLAYER_ENTERING_WORLD")
strip:RegisterEvent("DISPLAY_SIZE_CHANGED")
strip:RegisterEvent("UI_SCALE_CHANGED")
strip:RegisterEvent("CHAT_MSG_WHISPER")
strip:RegisterEvent("CHAT_MSG_WHISPER_INFORM")

strip:SetScript("OnEvent", function(_, event, _, author)
    if event == "CHAT_MSG_WHISPER" or event == "CHAT_MSG_WHISPER_INFORM" then
        if recordWhisper(recentWhispers, author) then
            seq = (seq + 1) % 64
            forceAcc = 0
            paint()
        end
    else
        forceAcc = 0
        paint()
    end
end)

paint()
