-- Installed by the portrait APK. Paints a 4x2-cell strip at physical x=288 (just past the
-- navigation request strip at x=256) while an EditBox has keyboard focus. SoftKeyboardFocusWire
-- on the Android side shows or hides the soft keyboard on the rising/falling edge.
-- Preedit stays on the phone IME; only committed text reaches the game.

local CELL, CELLS, OFFSET_X = 4, 4, 72 * 4 -- 288; nav uses 64*4=256 with 8 cells
local SIG = { {1,0,1}, {0,1,1}, {1,1,0} } -- magenta, cyan, yellow
local ON, OFF = {1,1,1}, {0,0,0}

local strip = CreateFrame("Frame", "WFP_SoftKeyboardStrip", UIParent)
strip:SetFrameStrata("TOOLTIP")
strip:SetFrameLevel(255)
strip:EnableMouse(false)
if strip.SetIgnoreParentScale then strip:SetIgnoreParentScale(true) end
if strip.SetIgnoreParentAlpha then strip:SetIgnoreParentAlpha(true) end

local cells = {}
local function layout()
    local _, h = GetPhysicalScreenSize()
    local parentScale = not strip.SetIgnoreParentScale and UIParent:GetEffectiveScale() or 1
    if h and h > 0 and parentScale > 0 then strip:SetScale(768 / h / parentScale) end
    strip:ClearAllPoints()
    strip:SetPoint("TOPLEFT", UIParent, "TOPLEFT")
    strip:SetSize(OFFSET_X + CELLS * CELL, 2)
end

local function cell(i, rgb)
    local t = cells[i]
    if not t then
        t = strip:CreateTexture(nil, "OVERLAY")
        t:SetPoint("TOPLEFT", strip, "TOPLEFT", OFFSET_X + (i - 1) * CELL, 0)
        t:SetSize(CELL, 2)
        if t.SetSnapToPixelGrid then t:SetSnapToPixelGrid(true) end
        if t.SetTexelSnappingBias then t:SetTexelSnappingBias(0) end
        cells[i] = t
    end
    t:SetColorTexture(rgb[1], rgb[2], rgb[3], 1)
end

local function paint(focused)
    layout()
    for i, rgb in ipairs(SIG) do cell(i, rgb) end
    cell(4, focused and ON or OFF)
    strip:Show()
end

local last, acc = nil, 0
strip:SetScript("OnUpdate", function(_, elapsed)
    acc = acc + elapsed
    if acc < 0.05 then return end
    acc = 0
    local focus = GetCurrentKeyBoardFocus and GetCurrentKeyBoardFocus()
    local on = focus and true or false
    if on == last then return end
    last = on
    paint(on)
end)

strip:RegisterEvent("PLAYER_LOGIN")
strip:RegisterEvent("PLAYER_ENTERING_WORLD")
strip:SetScript("OnEvent", function()
    last = nil
    paint(false)
end)
paint(false)
