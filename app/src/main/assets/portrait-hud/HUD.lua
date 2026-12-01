local _, state = ...
if not state.enabled then return end

local entries = {
    {key="chat", name="聊天", frames={"ChatFrame1"}, x=0.03, y=0.22},
    {key="map", name="小地图", frames={"MinimapCluster"}, x=0.03, y=0.51},
    {key="quest", name="任务追踪", frames={"ObjectiveTrackerFrame", "WatchFrame", "QuestWatchFrame"}, x=0.54, y=0.48},
}
local original = {}
local pending, scheduled, panel
local function frameFor(entry)
    for _, name in ipairs(entry.frames) do
        if _G[name] then return _G[name] end
    end
end

local function place(entry)
    local f = frameFor(entry)
    if not f then return end
    if not WFP_PortraitHUDOptions[entry.key] then
        if original[f] then
            f:ClearAllPoints()
            for _, a in ipairs(original[f]) do
                f:SetPoint(a[1], a[2], a[3], a[4], a[5])
            end
            original[f] = nil
        end
        return
    end
    if not original[f] then
        local anchors = {}
        for i = 1, f:GetNumPoints() do anchors[i] = {f:GetPoint(i)} end
        original[f] = anchors
    end
    local ratio = UIParent:GetEffectiveScale() / f:GetEffectiveScale()
    f:ClearAllPoints()
    f:SetPoint("TOPLEFT", UIParent, "BOTTOMLEFT", UIParent:GetWidth() * entry.x * ratio,
        UIParent:GetHeight() * entry.y * ratio)
end

local function apply()
    scheduled = false
    if not WFP_PortraitHUDOptions then return end
    if InCombatLockdown() then pending = true return end
    pending = false
    local height = UIParent:GetHeight() * UIParent:GetEffectiveScale() / WorldFrame:GetEffectiveScale()
    if height <= 0 then return end
    -- Root-relative anchors keep the UI canvas full size and avoid a WorldFrame/UIParent anchor cycle.
    WorldFrame:ClearAllPoints()
    WorldFrame:SetPoint("TOPLEFT", nil, "TOPLEFT", 0, 0)
    WorldFrame:SetPoint("BOTTOMRIGHT", nil, "BOTTOMRIGHT", 0, height * 0.55)
    for _, entry in ipairs(entries) do place(entry) end
end

local function queue()
    if scheduled then return end
    scheduled = true
    C_Timer.After(0, apply)
end

local function config()
    if not panel then
        panel = CreateFrame("Frame", nil, UIParent)
        panel:SetSize(175, 130)
        panel:SetPoint("BOTTOMRIGHT", UIParent, "BOTTOMRIGHT", -8, 36)
        panel:SetFrameStrata("DIALOG")
        local bg = panel:CreateTexture(nil, "BACKGROUND")
        bg:SetAllPoints()
        bg:SetColorTexture(0.04, 0.06, 0.10, 0.94)
        for i, entry in ipairs(entries) do
            local box = CreateFrame("CheckButton", nil, panel, "UICheckButtonTemplate")
            box:SetPoint("TOPLEFT", 8, -5 - (i-1)*40)
            local label = box:CreateFontString(nil, "OVERLAY", "GameFontNormal")
            label:SetPoint("LEFT", box, "RIGHT", 1, 0)
            label:SetText(entry.name)
            box:SetChecked(WFP_PortraitHUDOptions[entry.key])
            local key = entry.key
            box:SetScript("OnClick", function(self)
                WFP_PortraitHUDOptions[key] = self:GetChecked() and true or false
                queue()
            end)
        end
        panel:Hide()
    end
    panel:SetShown(not panel:IsShown())
end

local events = CreateFrame("Frame")
for _, event in ipairs({"PLAYER_LOGIN", "PLAYER_ENTERING_WORLD", "DISPLAY_SIZE_CHANGED", "UI_SCALE_CHANGED", "PLAYER_REGEN_ENABLED"}) do
    events:RegisterEvent(event)
end
events:SetScript("OnEvent", function(_, event)
    if event == "PLAYER_LOGIN" then
        WFP_PortraitHUDOptions = WFP_PortraitHUDOptions or {chat=true, map=false, quest=true}
        local open = CreateFrame("Button", nil, UIParent, "UIPanelButtonTemplate")
        open:SetSize(76, 23)
        open:SetPoint("BOTTOMRIGHT", -8, 8)
        open:SetText("HUD 设置")
        open:SetScript("OnClick", config)
        SLASH_WFPPORTRAITHUD1 = "/phud"
        SlashCmdList.WFPPORTRAITHUD = config
    end
    if event ~= "PLAYER_REGEN_ENABLED" or pending then queue() end
end)
