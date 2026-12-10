-- Two launcher-injected override chords flip gx resolution without logout.
-- ALT-CTRL-SHIFT-F10  → landscape size from Constants.lua
-- ALT-CTRL-SHIFT-INSERT → portrait size from Constants.lua
-- Secure OnClick may call SetCVar + RestartGx.

local LAND_KEY = "ALT-CTRL-SHIFT-F10"
local PORT_KEY = "ALT-CTRL-SHIFT-INSERT"

local function makeButton(name)
    local btn = CreateFrame("Button", name, UIParent, "SecureActionButtonTemplate")
    btn:SetSize(1, 1)
    btn:SetPoint("TOPLEFT", UIParent, "TOPLEFT", -100, 100)
    btn:RegisterForClicks("AnyUp", "AnyDown")
    btn:Hide()
    return btn
end

local function apply(size)
    if type(size) ~= "string" or size == "" then return end
    if SetCVar then
        pcall(SetCVar, "gxFullscreenResolution", size)
        pcall(SetCVar, "gxWindowedResolution", size)
        pcall(SetCVar, "gxMaximize", "1")
    end
    if RestartGx then
        pcall(RestartGx)
    end
end

local land = makeButton("WFP_OrientationAssistLand")
land:SetScript("OnClick", function() apply(WFP_OrientationAssist_Landscape) end)

local port = makeButton("WFP_OrientationAssistPort")
port:SetScript("OnClick", function() apply(WFP_OrientationAssist_Portrait) end)

local function bind()
    if not SetOverrideBindingClick then return end
    SetOverrideBindingClick(land, true, LAND_KEY, land:GetName(), "LeftButton")
    SetOverrideBindingClick(port, true, PORT_KEY, port:GetName(), "LeftButton")
end

bind()
local driver = CreateFrame("Frame")
driver:RegisterEvent("PLAYER_LOGIN")
driver:RegisterEvent("PLAYER_ENTERING_WORLD")
driver:SetScript("OnEvent", bind)
