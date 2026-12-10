-- Installed by the portrait APK. Paints a tiny 7x2-pixel strip at the top-right outer border
-- (-2px from right, 1px down). SoftKeyboardFocusWire shows the Android IME on focus gain and on
-- re-tap (seq bump) while still focused — so dismissing Gboard then tapping the same EditBox opens
-- it again. Preedit stays on the phone IME.

local CELL, CELLS, HEIGHT = 1, 7, 2
local SIG = { {1,0,1}, {0,1,1}, {1,1,0} } -- magenta, cyan, yellow
local ON, OFF = {1,1,1}, {0,0,0}
local PALETTE = { {1,0,0}, {0,1,0}, {0,0,1}, {1,1,0}, {0,1,1}, {1,0,1} }

local strip = CreateFrame("Frame", "WFP_SoftKeyboardStrip", UIParent)
strip:SetFrameStrata("TOOLTIP")
strip:SetFrameLevel(256)
strip:EnableMouse(false)
if strip.SetIgnoreParentScale then strip:SetIgnoreParentScale(true) end
if strip.SetIgnoreParentAlpha then strip:SetIgnoreParentAlpha(true) end

local cells = {}
local function layout()
    local _, h = GetPhysicalScreenSize()
    local parentScale = not strip.SetIgnoreParentScale and UIParent:GetEffectiveScale() or 1
    if h and h > 0 and parentScale > 0 then strip:SetScale(768 / h / parentScale) end
    strip:ClearAllPoints()
    strip:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -2, -1)
    strip:SetSize(CELLS * CELL, HEIGHT)
end

local function cell(i, rgb)
    local t = cells[i]
    if not t then
        t = strip:CreateTexture(nil, "OVERLAY")
        t:SetPoint("TOPLEFT", strip, "TOPLEFT", (i - 1) * CELL, 0)
        t:SetSize(CELL, HEIGHT)
        if t.SetSnapToPixelGrid then t:SetSnapToPixelGrid(true) end
        if t.SetTexelSnappingBias then t:SetTexelSnappingBias(0) end
        cells[i] = t
    end
    t:SetColorTexture(rgb[1], rgb[2], rgb[3], 1)
end

local seq = 0
local function paint(focused)
    layout()
    for i, rgb in ipairs(SIG) do cell(i, rgb) end
    cell(4, focused and ON or OFF)
    local v = focused and ((seq - 1) % 35) or 0
    local d1, d2 = math.floor(v / 6), v % 6
    local check = (d1 + d2 + (focused and 1 or 0)) % 6
    cell(5, PALETTE[d1 + 1])
    cell(6, PALETTE[d2 + 1])
    cell(7, PALETTE[check + 1])
    strip:Show()
end

local function bumpAndPaint()
    seq = seq % 35 + 1
    paint(true)
end

local lastFocus = nil
local last, acc, forceAcc = nil, 0, 0
local hooked = {}
local function hookEditBox(eb)
    if not eb or hooked[eb] then return end
    if not eb.HookScript then return end
    hooked[eb] = true
    eb:HookScript("OnMouseDown", function()
        if GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus() == eb then
            last = true
            lastFocus = eb
            forceAcc = 0
            bumpAndPaint()
        end
    end)
    pcall(eb.HookScript, eb, "OnEditFocusGained", function()
        if last == true and lastFocus == eb then return end
        last = true
        lastFocus = eb
        forceAcc = 0
        bumpAndPaint()
    end)
    pcall(eb.HookScript, eb, "OnEditFocusLost", function(self)
        local current = GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus()
        if current and current ~= self then return end
        last = false
        lastFocus = nil
        forceAcc = 0
        paint(false)
    end)
end

local function hookChatEditBoxes()
    for i = 1, 10 do
        local eb = _G and _G["ChatFrame" .. i .. "EditBox"]
        if eb then hookEditBox(eb) end
    end
end

local function onFocusChanged(focused, focus)
    if focused then
        if focus then hookEditBox(focus) end
        bumpAndPaint()
    else
        paint(false)
    end
end

strip:SetScript("OnUpdate", function(_, elapsed)
    acc = acc + elapsed
    forceAcc = forceAcc + elapsed
    if acc < 0.05 then return end
    acc = 0
    local focus = GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus()
    local on = focus and true or false
    if focus and focus ~= lastFocus then
        hookEditBox(focus)
        lastFocus = focus
    elseif not focus then
        lastFocus = nil
    end
    -- Re-paint periodically so SoftKeyboardAssist cannot miss a falling focus edge.
    if on == last and forceAcc < 0.4 then return end
    forceAcc = 0
    if on == last then
        if on then paint(true) else paint(false) end
        return
    end
    last = on
    onFocusChanged(on, focus)
end)

strip:RegisterEvent("PLAYER_LOGIN")
strip:RegisterEvent("PLAYER_ENTERING_WORLD")
strip:SetScript("OnEvent", function()
    last = nil
    lastFocus = nil
    seq = 0
    hookChatEditBoxes()
    paint(false)
end)
hookChatEditBoxes()
paint(false)
