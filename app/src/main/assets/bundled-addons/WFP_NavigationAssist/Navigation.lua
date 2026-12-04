-- Installed by the portrait APK. AzerothGPS is a separate companion addon.
-- "导航自动奔跑" is an on-screen control function, not a key the player binds in WoW.
-- The launcher delivers that press as a click on WFP_NavAssistToggle so ToggleAutoRun
-- runs from a hardware event. WoW's sandbox has no io.open, so a request is painted as
-- a short color strip just to the right of the action-bar pixel block (physical x=256).
-- Kind 1 asks the launcher to inject the override chord; kind 2 asks it to tap Num Lock.
-- Kind 3 asks the launcher to inject ALT-CTRL-SHIFT-F11 so FlipCameraYaw runs from a
-- hardware click on WFP_NavAssistSteer (it must not run from OnUpdate).
-- nav-request.txt is only a fallback if a client ever exposes io.
local G = WFP_NavGeometry
local period = 0.25
local state, userHid, autorunOn, holdStop, inHardwareToggle = "ADVISORY", false, false, false, false
local stoppedReason = nil
local startedAt, elapsed = nil, 0
local lastLevel, lastContinent, lastMap, lastMode = nil, nil, nil, nil
local lastX, lastY, lastProgress, previousFacing = nil, nil, nil, nil
local coupling, pending = nil, nil
local KEY = "ALT-CTRL-SHIFT-F12"
local CLICK = "CLICK WFP_NavAssistToggle:LeftButton"
local STEER_KEY = "ALT-CTRL-SHIFT-F11"
local STEER_CLICK = "CLICK WFP_NavAssistSteer:LeftButton"
local REQUEST = "Interface/AddOns/WFP_NavigationAssist/nav-request.txt"
local KIND_CLICK, KIND_NUMLOCK, KIND_STEER = 1, 2, 3
local pendingSteer, lastSteerAt = nil, nil
local navSeq = 0
-- 4x2 physical-pixel cells, same 768/h scale as the action-bar wire, flush with its right edge
-- (64*4 = 256) so Android can find them from that block's origin without a full-frame search.
local NAV_CELL, NAV_OFFSET_X = 4, 64 * 4
local navPalette = {{1,0,0},{0,1,0},{0,0,1},{1,1,0},{0,1,1},{1,0,1}}
local navSig = {{0,1,1},{1,0,0},{1,1,1},{1,0,1}} -- cyan, red, white, magenta
local navKindRgb = {{0,0,0},{0,1,0},{0,0,1},{1,1,0}} -- idle, click, numlock, steer
local navStrip = CreateFrame("Frame", "WFP_NavAssistRequest", UIParent)
navStrip:SetFrameStrata("TOOLTIP")
navStrip:SetFrameLevel(255)
navStrip:EnableMouse(false)
if navStrip.SetIgnoreParentScale then navStrip:SetIgnoreParentScale(true) end
if navStrip.SetIgnoreParentAlpha then navStrip:SetIgnoreParentAlpha(true) end
local navCells = {}
local function navScale()
    local _, h = GetPhysicalScreenSize()
    local parentScale = not navStrip.SetIgnoreParentScale and UIParent:GetEffectiveScale() or 1
    if h and h > 0 and parentScale > 0 then navStrip:SetScale(768 / h / parentScale) end
    navStrip:ClearAllPoints()
    -- Same origin as the action-bar block; cells start at NAV_OFFSET_X in this frame's units
    -- so they line up with physical x = 256 after the 768/h scale.
    navStrip:SetPoint("TOPLEFT", UIParent, "TOPLEFT")
    navStrip:SetSize(NAV_OFFSET_X + 8 * NAV_CELL, 2)
end
local function navCell(i, rgb)
    local t = navCells[i]
    if not t then
        t = navStrip:CreateTexture(nil, "OVERLAY")
        t:SetPoint("TOPLEFT", navStrip, "TOPLEFT", NAV_OFFSET_X + (i - 1) * NAV_CELL, 0)
        t:SetSize(NAV_CELL, 2)
        if t.SetSnapToPixelGrid then t:SetSnapToPixelGrid(true) end
        if t.SetTexelSnappingBias then t:SetTexelSnappingBias(0) end
        navCells[i] = t
    end
    t:SetColorTexture(rgb[1], rgb[2], rgb[3], 1)
end
local function paintRequest(kind)
    navScale()
    navSeq = navSeq % 35 + 1
    local v = navSeq - 1
    local d1, d2 = math.floor(v / 6), v % 6
    local check = (d1 + d2 + kind) % 6
    for i, rgb in ipairs(navSig) do navCell(i, rgb) end
    navCell(5, navKindRgb[kind + 1] or navKindRgb[1])
    navCell(6, navPalette[d1 + 1])
    navCell(7, navPalette[d2 + 1])
    navCell(8, navPalette[check + 1])
    navStrip:Show()
    return true
end
local function requestFile()
    if type(io) ~= "table" or type(io.open) ~= "function" then return false end
    local ok, file = pcall(io.open, REQUEST, "a")
    if not ok or not file then return false end
    return pcall(function() file:write("1\n"); file:close() end) and true or false
end
-- Ask the launcher to inject the override chord (1) or Num Lock (2). The pixel
-- strip is the real channel; a file write is only used when io exists.
local function requestLauncher(kind)
    local painted = paintRequest(kind)
    if kind == KIND_NUMLOCK then requestFile() end
    return painted
end

local hud = CreateFrame("Frame", "WFP_NavigationAssistHUD", UIParent)
hud:SetSize(280, 110)
hud:SetPoint("TOP", UIParent, "TOP", 0, -120)
hud:SetFrameStrata("HIGH")
local bg = hud:CreateTexture(nil, "BACKGROUND")
bg:SetAllPoints()
bg:SetColorTexture(0.06, 0.08, 0.11, 0.88)
local label = hud:CreateFontString(nil, "OVERLAY", "GameFontNormalLarge")
label:SetPoint("TOPLEFT", 12, -10)
label:SetPoint("TOPRIGHT", -12, -10)
label:SetJustifyH("LEFT")
local detail = hud:CreateFontString(nil, "OVERLAY", "GameFontHighlightSmall")
detail:SetPoint("TOPLEFT", label, "BOTTOMLEFT", 0, -8)
detail:SetPoint("TOPRIGHT", label, "BOTTOMRIGHT", 0, -8)
detail:SetJustifyH("LEFT")
detail:SetJustifyV("TOP")

local function show(title, text)
    label:SetText(title)
    detail:SetText(text or "")
end
local function say(text) print("|cff63c5ffWFP GPS|r " .. text) end

local function readAutorun()
    if type(IsAutoRunActive) ~= "function" then return nil end
    local ok, value = pcall(IsAutoRunActive)
    if ok and type(value) == "boolean" then return value end
    return nil
end

-- One edge of native auto-run. ToggleAutoRun is protected: pcall does not make a
-- timer, OnUpdate, slash, or HUD-button call legal, and a forbidden call disables
-- the whole addon. Only a hardware click on WFP_NavAssistToggle may try it.
-- Insecure paths must not request the F12 chord (that re-enters onToggle); they
-- ask the launcher to tap Num Lock instead.
local function setAutorun(wantOn)
    if not G.shouldToggleAutorun(readAutorun(), wantOn) then
        autorunOn = wantOn
        return true
    end
    if inHardwareToggle and type(ToggleAutoRun) == "function" and pcall(ToggleAutoRun) then
        autorunOn = wantOn
        return true
    end
    if requestLauncher(KIND_NUMLOCK) then
        autorunOn = wantOn
        return true
    end
    return false
end

local function apiTable()
    local root = AzerothGPS
    if type(root) ~= "table" or not G.number(root.version) or root.version < 24 then
        return nil, "需要 AzerothGPS API >=24"
    end
    local api = root.API or root
    for _, key in ipairs({"Active", "JourneyState", "Journey", "Guidance", "PlayerWorld", "Facing", "PlayerLevel"}) do
        if type(api[key]) ~= "function" then return nil, "缺少 API: " .. key end
    end
    return api
end

local function collect()
    local flags = {}
    if (InCombatLockdown and InCombatLockdown()) or (UnitAffectingCombat and UnitAffectingCombat("player")) then
        flags.combat = true
    end
    if UnitIsDeadOrGhost and UnitIsDeadOrGhost("player") then flags.dead = true end
    if (IsFalling and IsFalling()) or (IsSwimming and IsSwimming()) or (IsFlying and IsFlying())
        or (UnitOnTaxi and UnitOnTaxi("player")) then
        flags.nonground = true
    end
    if flags.combat or flags.dead or flags.nonground then return flags end
    local api, why = apiTable()
    if not api then flags.noApi = true; flags.apiWhy = why; return flags end
    local journeyOk, leg = G.validJourney(api.Active(), api.JourneyState(), api.Journey())
    if not journeyOk then flags.journeyWhy = leg; return flags end
    local x, y, cont = api.PlayerWorld()
    local facing, level = api.Facing(), api.PlayerLevel()
    if not G.number(x) or not G.number(y) or not G.number(cont)
        or not G.number(level) or not G.number(facing) then
        flags.unreadable = true
        return flags
    end
    local map = C_Map and C_Map.GetBestMapForUnit and C_Map.GetBestMapForUnit("player")
    if not G.number(map) then flags.mapUnreadable = true; return flags end
    local speed = GetUnitSpeed and GetUnitSpeed("player")
    if not G.number(speed) then flags.speedUnreadable = true; return flags end
    local goal = G.distance(x, y, leg.to, level)
    if goal and goal <= 7 then flags.nearGoal = true; return flags end
    if type(api.OffRoute) == "function" then
        local off = api.OffRoute()
        if type(off) == "table" and G.number(off.yards) and off.yards > 12 then
            flags.offRoute = true
            return flags
        end
    end
    local point = G.nextPoint(api.Guidance(), x, y, level)
    if not point then flags.noWaypoint = true; return flags end
    local err, distance = G.heading(x, y, facing, point, level)
    if not err then flags.badHeading = true; return flags end
    if C_GamePad and C_GamePad.IsEnabled and not C_GamePad.IsEnabled() then flags.gamepadOff = true end
    flags.sample = {
        x = x, y = y, cont = cont, map = map, level = level,
        mode = GetCVar and GetCVar("GamePadTurnWithCamera") or nil,
        facing = facing, speed = speed, error = math.deg(err), distance = distance,
    }
    return flags
end

local function safeCollect()
    local ok, flags = pcall(collect)
    if not ok or type(flags) ~= "table" then return {noApi = true, apiWhy = "API 调用受限或异常"} end
    return flags
end

local function clearMotion()
    pending, pendingSteer, coupling, lastSteerAt = nil, nil, nil, nil
    previousFacing, lastProgress, lastX, lastY, startedAt = nil, nil, nil, nil, nil
end

local function stopFollow(reason)
    local was = state == "FOLLOW" or autorunOn
    state = userHid and "OFF" or "ADVISORY"
    clearMotion()
    if not was then
        show("GPS 导航", reason)
        return
    end
    local stopped = setAutorun(false)
    holdStop, stoppedReason = true, reason
    local extra = stopped and "" or "\n自动奔跑未能关闭，请再按停止"
    show("已停止", reason .. extra)
    say("导航已停止：" .. reason .. (stopped and "" or "。自动奔跑未能关闭，请再按停止"))
end

local function hint(s)
    local direction = s.error > 3 and "左转" or s.error < -3 and "右转" or "直行"
    return string.format("%s %.0f° | 路点 %.0f码", direction, math.abs(s.error), s.distance)
end

local function startFollow()
    local flags = safeCollect()
    local ok, why = G.mayStart(flags)
    if not ok or not flags.sample then
        show("未开始", why or "无可用步行路线")
        say(why or "无可用步行路线")
        return
    end
    if not setAutorun(true) then
        show("未开始", "无法开启自动奔跑")
        say("无法开启自动奔跑")
        return
    end
    local s = flags.sample
    holdStop, stoppedReason = false, nil
    state = "FOLLOW"
    startedAt = GetTime()
    lastLevel, lastContinent, lastMap, lastMode = s.level, s.cont, s.map, s.mode
    previousFacing, lastX, lastY, lastProgress = s.facing, s.x, s.y, startedAt
    coupling, pending = nil, nil
    show("跟随中", "再按导航按钮或点停止\n" .. hint(s))
    say("已开始沿当前步行路线自动奔跑")
end

local function onToggle()
    userHid = false
    if state == "OFF" then state = "ADVISORY" end
    hud:Show()
    if state == "FOLLOW" or autorunOn then stopFollow("手动停止") else startFollow() end
end
WFP_NavAssist_Toggle = onToggle

local function steer(s, now)
    if s.speed < 1 then return end
    local dx, dy = s.x - (lastX or s.x), s.y - (lastY or s.y)
    if dx * dx + dy * dy >= 4 then lastX, lastY, lastProgress = s.x, s.y, now end
    if pending then
        if now - pending.at < 0.6 then return end
        local sign = G.response(pending.before, s.facing, pending.command)
        pending = nil
        previousFacing = s.facing
        if not sign then stopFollow("角色朝向未跟随镜头"); return end
        if not coupling then coupling = sign
        elseif sign ~= coupling then stopFollow("角色朝向响应与镜头命令不匹配"); return end
        return
    end
    previousFacing = s.facing
    if math.abs(s.error) <= 5 then return end
    local cmd = (coupling or 1) * math.max(-15, math.min(15, s.error))
    pending = {before = s.facing, command = cmd, at = now}
    pendingSteer, lastSteerAt = cmd, now
    -- FlipCameraYaw is protected: OnUpdate must only ask the launcher to click
    -- WFP_NavAssistSteer, where the call is legal as a hardware event.
    if not requestLauncher(KIND_STEER) then
        stopFollow("镜头转向请求失败")
    end
end

local function ourSteerActive(now)
    if pending then return true end
    return lastSteerAt and (now - lastSteerAt) < 1
end

local function update()
    local now = GetTime()
    local flags = safeCollect()
    local s = flags.sample
    if state == "FOLLOW" then
        local abort = {
            combat = flags.combat, dead = flags.dead, nonground = flags.nonground,
            noApi = flags.noApi, apiWhy = flags.apiWhy, journeyWhy = flags.journeyWhy,
            unreadable = flags.unreadable, mapUnreadable = flags.mapUnreadable,
            speedUnreadable = flags.speedUnreadable, nearGoal = flags.nearGoal,
            offRoute = flags.offRoute, noWaypoint = flags.noWaypoint, badHeading = flags.badHeading,
            gamepadOff = flags.gamepadOff,
        }
        if s then
            abort.mapChanged = lastMap ~= nil and (s.level ~= lastLevel or s.cont ~= lastContinent or s.map ~= lastMap)
            abort.modeChanged = lastMode ~= nil and s.mode ~= lastMode
            -- Our own hardware camera yaw often looks like mouselook; ignore it
            -- while a steer is in flight and for the first two seconds of a follow.
            local sinceStart = startedAt and (now - startedAt) or 0
            abort.mouselook = type(IsMouselooking) == "function" and IsMouselooking()
                and not ourSteerActive(now) and sinceStart >= 2
            abort.speedLow = s.speed < 1
            abort.turnTooLarge = math.abs(s.error) > 55
            -- Ignore facing changes until the first camera response is learned. Auto-run
            -- often yaws the character onto the current camera before we send a command.
            if previousFacing and not pending and coupling then
                abort.externalTurn = math.abs(math.deg(G.wrap(s.facing - previousFacing))) > 8
            end
            if lastProgress and (now - lastProgress) > 2 then
                local dx, dy = s.x - lastX, s.y - lastY
                if dx * dx + dy * dy < 4 then abort.noProgress = true end
            end
        end
        local why = G.followAbort(abort, startedAt and (now - startedAt) or nil)
        if why or not s then stopFollow(why or "位置/方向不可读"); return end
        show("跟随中（再按停止）", hint(s))
        steer(s, now)
        return
    end
    local why = G.routeBlock(flags)
    if holdStop then
        local live = s and hint(s) or (why or "")
        show("已停止", (stoppedReason or "") .. (live ~= "" and ("\n" .. live) or ""))
        return
    end
    if why then show("GPS 导航", why)
    elseif s then show("GPS 导航", hint(s) .. "\n按「导航自动奔跑」开始")
    else show("GPS 导航", "无可用步行路线") end
end

local function button(text, x, fn)
    local b = CreateFrame("Button", nil, hud, "UIPanelButtonTemplate")
    b:SetSize(110, 23)
    b:SetPoint("BOTTOMLEFT", x, 6)
    b:SetText(text)
    b:SetScript("OnClick", fn)
end
-- HUD buttons are addon UI clicks, not WFP_NavAssistToggle, so they must not
-- call ToggleAutoRun or startFollow themselves. A chord request lets the
-- launcher inject ALT-CTRL-SHIFT-F12 and the hardware OnClick run onToggle.
button("跟随", 16, function()
    userHid = false
    if state == "OFF" then state = "ADVISORY" end
    hud:Show()
    requestLauncher(KIND_CLICK)
    if state ~= "FOLLOW" and not autorunOn then
        show("GPS 导航", "正在请求自动奔跑…")
    end
end)
button("停止", 154, function()
    userHid = false
    if not hud:IsShown() then hud:Show() end
    if state == "OFF" then state = "ADVISORY" end
    if state == "FOLLOW" or autorunOn then
        requestLauncher(KIND_CLICK)
    else
        show("GPS 导航", "当前没有自动奔跑")
        say("当前没有自动奔跑")
    end
end)

-- Off-screen click target for the control button. Not listed in WoW's keybind UI.
local toggle = CreateFrame("Button", "WFP_NavAssistToggle", UIParent)
toggle:SetSize(1, 1)
toggle:SetPoint("TOPLEFT", UIParent, "TOPLEFT", -8, 8)
toggle:RegisterForClicks("AnyDown")
toggle:SetScript("OnClick", function()
    inHardwareToggle = true
    local ok, err = pcall(onToggle)
    inHardwareToggle = false
    if not ok then error(err) end
end)
local steerBtn = CreateFrame("Button", "WFP_NavAssistSteer", UIParent)
steerBtn:SetSize(1, 1)
steerBtn:SetPoint("TOPLEFT", UIParent, "TOPLEFT", -8, 8)
steerBtn:RegisterForClicks("AnyDown")
steerBtn:SetScript("OnClick", function()
    local cmd = pendingSteer
    pendingSteer = nil
    if type(cmd) ~= "number" or type(FlipCameraYaw) ~= "function" then return end
    lastSteerAt = GetTime()
    if not pcall(FlipCameraYaw, cmd) then
        if state == "FOLLOW" then stopFollow("镜头 API 调用失败") end
    end
end)
local function bindOne(key, click, name, owner)
    if GetBindingAction and GetBindingAction(key, true) == click then return end
    SetOverrideBindingClick(owner, false, key, name, "LeftButton")
end
local function bindKey()
    if InCombatLockdown and InCombatLockdown() then return end
    if type(SetOverrideBindingClick) ~= "function" then return end
    bindOne(KEY, CLICK, "WFP_NavAssistToggle", toggle)
    bindOne(STEER_KEY, STEER_CLICK, "WFP_NavAssistSteer", steerBtn)
end

hud:SetScript("OnUpdate", function(_, dt)
    elapsed = elapsed + dt
    if elapsed < period then return end
    elapsed = 0
    bindKey()
    if state == "OFF" then return end
    if not pcall(update) then stopFollow("更新异常") end
end)
hud:RegisterEvent("PLAYER_REGEN_DISABLED")
hud:RegisterEvent("PLAYER_REGEN_ENABLED")
hud:RegisterEvent("PLAYER_ENTERING_WORLD")
hud:RegisterEvent("PLAYER_LEAVING_WORLD")
hud:RegisterEvent("PLAYER_DEAD")
hud:SetScript("OnEvent", function(_, event)
    if event == "PLAYER_ENTERING_WORLD" or event == "PLAYER_REGEN_ENABLED" then
        bindKey()
        if event == "PLAYER_ENTERING_WORLD" and not userHid then
            if state == "OFF" then state = "ADVISORY" end
            hud:Show()
        end
        return
    end
    if state == "FOLLOW" or autorunOn then
        local reason = (event == "PLAYER_REGEN_DISABLED" and "战斗中")
            or (event == "PLAYER_DEAD" and "死亡")
            or "地图或层级变化"
        stopFollow(reason)
    end
end)

SLASH_WFPNAV1 = "/wfpnav"
SlashCmdList.WFPNAV = function(msg)
    msg = (msg or ""):lower():match("^%s*(.-)%s*$")
    if msg == "stop" then
        if state == "FOLLOW" or autorunOn then requestLauncher(KIND_CLICK) else say("当前没有自动奔跑") end
    elseif msg == "off" then
        if state == "FOLLOW" or autorunOn then requestLauncher(KIND_NUMLOCK) end
        userHid = true
        state = "OFF"
        hud:Hide()
    elseif msg == "toggle" then requestLauncher(KIND_CLICK)
    elseif msg == "on" or msg == "" then
        userHid = false
        if state == "OFF" then state = "ADVISORY" end
        hud:Show()
    else say("HUD 默认已开。请在控件按钮的「额外」里选择「导航自动奔跑」。/wfpnav stop 可停下。") end
end

state = "ADVISORY"
hud:Show()
show("GPS 导航", "选择步行路线后，按控件上的「导航自动奔跑」")
bindKey()
navScale()
