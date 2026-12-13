-- Installed by the portrait APK. AzerothGPS is a separate companion addon.
-- "导航自动奔跑" is an on-screen control function, not a key the player binds in WoW.
-- WoW Forever 1.60.1 marks ToggleAutoRun() and TurnLeftStart()/TurnRightStart() as
-- Blizzard-only protected functions (calling them from Lua raises ADDON_ACTION_FORBIDDEN),
-- and FlipCameraYaw() only orbits the camera without turning the character during auto-run.
-- Instead, this addon sets legal out-of-combat SetOverrideBinding bindings:
--   ALT-CTRL-SHIFT-F12 -> CLICK WFP_NavAssistToggle:LeftButton
--   ALT-CTRL-SHIFT-F11 -> TOGGLEAUTORUN
--   ALT-CTRL-SHIFT-F10 -> JUMP
--   LEFT               -> TURNLEFT  (unmodified key so Wine/X11 key-up never sticks)
--   RIGHT              -> TURNRIGHT (unmodified key so Wine/X11 key-up never sticks)
-- and signals the launcher via the 8-cell pixel strip at the top-right border (WFP_NavAssistRequest):
--   Kind 0 = IDLE (release any held turn key)
--   Kind 1 = CLICK (tap ALT-CTRL-SHIFT-F12)
--   Kind 2 = AUTORUN (release turn, tap ALT-CTRL-SHIFT-F11 -> TOGGLEAUTORUN)
--   Kind 3 = TURN_LEFT (hold LEFT -> TURNLEFT)
--   Kind 4 = TURN_RIGHT (hold RIGHT -> TURNRIGHT)
--   Kind 5 = LOOK_LEFT (relative pointer delta left while IsMouselooking() is true)
--   Kind 6 = LOOK_RIGHT (relative pointer delta right while IsMouselooking() is true)
--   Kind 7 = JUMP (release turn, tap ALT-CTRL-SHIFT-F10 -> JUMP for obstacle/shoreline/breath)
local G = WFP_NavGeometry
local OBS = WFP_NavObstacles
local ADVISORY_PERIOD = 0.30
local ACTIVE_PERIOD = 0.035
local LOOKAHEAD_YD = 8
local ALIGN_START_DEG = 30
local ALIGN_DONE_DEG = 8
local ALIGN_TIMEOUT_SEC = 4.5
local STEER_ON_DEG = 4.5
local STEER_OFF_DEG = 1.8
local SPIN_GUARD_DEG = 270
local SPIN_GUARD_SEC = 3.2
local LOOK_CHECK_SEC = 0.30
local SPEED_LOW_DEBOUNCE_SEC = 0.45
local OFF_ROUTE_YD = 65
local ARRIVE_YD = 7
local NAV_CFG = {
    turnRateDeg = 180,
    turnLatencySec = 0.085,
    settleSec = 0.11,
    followAlignBaseDeg = 42,
    followAlignFastDeg = 36,
    swimAlignDeg = 68,
    fastSpeedYd = 8.4,
    alignCooldownSec = 1.0,
    autorunHoldSec = 0.20,
    jumpHoldSec = 0.16,
    combatSpeedLowSec = 0.90,
    noProgressSec = 6.5,
    routePollSec = 0.35,
    routeSettlingPollSec = 0.25,
    routeMoveRefreshSq = 4.84,
    rerouteWaitSec = 12.0,
    rerouteOffRouteYd = 34,
    settlingOffRouteMaxYd = 110,
    stuckProbeSec = 0.65,
    stuckMoveYd = 1.10,
    stage1Sec = 0.75,
    stage1ClearYd = 1.75,
    stage2Sec = 1.15,
    stage2ClearYd = 2.60,
    stage2BiasDeg = 55,
    stage3Sec = 1.55,
    stage3ClearYd = 3.00,
    stage3BiasDeg = 85,
    lastToggleAt = nil,
}
local cornerState = { lastRunSpeed = 7, lastAlignDoneAt = nil, resumeSilent = false }
local motionEst = { x = nil, y = nil, at = nil, cont = nil, level = nil, speed = 0, ready = false }
local unstuck = {
    anchorX = nil, anchorY = nil, anchorAt = nil,
    progX = nil, progY = nil, progAt = nil,
    stage = 0, stageAt = nil, side = 1, biasDeg = 0,
    jumpSentAt = nil, lastClearSide = 1, breathJumpAt = nil,
}
local routeCache = {
    at = nil, x = nil, y = nil, cont = nil, level = nil, isGhost = nil,
    dirty = true, subscribed = false, reroutePaused = false,
    journeyState = nil, journey = nil, settling = false,
    journeyOk = false, leg = nil, guidance = nil, offYards = nil,
}
local detour = {
    active = false,
    partial = false,
    chain = 0,
    waypoints = nil,
    index = 2,
    point = nil,
    rejoinPt = nil,
    startedAt = nil,
    cooldownAt = nil,
    losCheckAt = nil,
    replans = 0,
    anchorX = nil,
    anchorY = nil,
    anchorAt = nil,
    stallX = nil,
    stallY = nil,
    goalX = nil,
    goalY = nil,
    goalLevel = nil,
    cont = nil,
    level = nil,
}

local state, userHid, autorunOn, holdStop = "OFF", true, false, false
local stoppedReason = nil
local startedAt, alignStartedAt, elapsed = nil, nil, 0
local lastLevel, lastContinent, lastMap = nil, nil, nil
local lastX, lastY, lastProgress, previousFacing = nil, nil, nil, nil
local activeTurn, lastTurnAt, autorunSentAt, rerouteWaitAt, speedLowSince = 0, nil, nil, nil, nil
local lookSign = 1
local turnStartedAt, turnSweepDeg, turnCheckAt, turnCheckFacing, turnMode = nil, 0, nil, nil, nil

local KEY = "ALT-CTRL-SHIFT-F12"
local CLICK = "CLICK WFP_NavAssistToggle:LeftButton"
local AUTORUN_KEY = "ALT-CTRL-SHIFT-F11"
local JUMP_KEY = "ALT-CTRL-SHIFT-F10"
local TURN_LEFT_KEY = "LEFT"
local TURN_RIGHT_KEY = "RIGHT"

local KIND_IDLE, KIND_CLICK, KIND_AUTORUN, KIND_TURN_LEFT, KIND_TURN_RIGHT, KIND_LOOK_LEFT, KIND_LOOK_RIGHT, KIND_JUMP = 0, 1, 2, 3, 4, 5, 6, 7
local navSeq = 0
local lastPaintedKind = KIND_IDLE

-- 1x2 physical-pixel strip on the top-right outer border (-18px from right, 1px down), leaving
-- a wide gap left of the 7x2 soft-keyboard strip (-2px from right) so the two strips can never
-- overlap or cross-match across resolutions while tolerating vertical sub-pixel rounding.
local NAV_CELL, NAV_HEIGHT = 1, 2
local navPalette = {{1,0,0},{0,1,0},{0,0,1},{1,1,0},{0,1,1},{1,0,1}}
local navSig = {{0,1,1},{1,0,0},{1,1,1},{1,0,1}} -- cyan, red, white, magenta
local navKindRgb = {
    {0,0,0}, -- 0: idle (sig 0)
    {0,1,0}, -- 1: click (sig 2)
    {0,0,1}, -- 2: autorun toggle (sig 1)
    {1,1,0}, -- 3: turn left (sig 6)
    {1,0,0}, -- 4: turn right (sig 4)
    {0,1,1}, -- 5: mouselook left (sig 3)
    {1,0,1}, -- 6: mouselook right (sig 5)
    {1,1,1}, -- 7: jump / surface (sig 7)
}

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
    navStrip:SetPoint("TOPRIGHT", UIParent, "TOPRIGHT", -18, -1)
    navStrip:SetSize(8 * NAV_CELL, NAV_HEIGHT)
end

local function navCell(i, rgb)
    local t = navCells[i]
    if not t then
        t = navStrip:CreateTexture(nil, "OVERLAY")
        t:SetPoint("TOPLEFT", navStrip, "TOPLEFT", (i - 1) * NAV_CELL, 0)
        t:SetSize(NAV_CELL, NAV_HEIGHT)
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
    lastPaintedKind = kind
    return true
end

local function requestLauncher(kind)
    return paintRequest(kind)
end

local MAX_DIAG_LINES = 120
local lastHeartbeatLogAt = 0
local function logNav(tag, detailText)
    WFP_NavigationAssistDB = WFP_NavigationAssistDB or {}
    local log = WFP_NavigationAssistDB.log
    if type(log) ~= "table" then
        log = {}
        WFP_NavigationAssistDB.log = log
    end
    local ts = type(GetTime) == "function" and GetTime() or 0
    log[#log + 1] = string.format("%.2f [%s] %s", ts, tostring(tag), tostring(detailText or ""))
    while #log > MAX_DIAG_LINES do
        table.remove(log, 1)
    end
end

local function inMouselook()
    return type(IsMouselooking) == "function" and IsMouselooking() and true or false
end

local function inGamePadFreelook()
    return type(IsGamePadFreelookEnabled) == "function" and IsGamePadFreelookEnabled() and true or false
end

local function rightMouseDown()
    return type(IsMouseButtonDown) == "function" and IsMouseButtonDown("RightButton") and true or false
end

local function isTyping()
    return type(GetCurrentKeyBoardFocus) == "function" and GetCurrentKeyBoardFocus() ~= nil
end

local function leftMouseDown()
    return type(IsMouseButtonDown) == "function" and IsMouseButtonDown("LeftButton") and true or false
end

local function inputDiagSummary()
    local bL = GetBindingAction and GetBindingAction(TURN_LEFT_KEY, true) or "?"
    local bR = GetBindingAction and GetBindingAction(TURN_RIGHT_KEY, true) or "?"
    local gp = type(IsUsingGamepad) == "function" and IsUsingGamepad() and 1 or 0
    return string.format("ml=%d gpfl=%d rBtn=%d lBtn=%d gp=%d bL=%s bR=%s",
        inMouselook() and 1 or 0,
        inGamePadFreelook() and 1 or 0,
        rightMouseDown() and 1 or 0,
        leftMouseDown() and 1 or 0,
        gp, tostring(bL), tostring(bR))
end

-- Release stuck GamePad Freelook / Mouselook when no mouse button is physically held.
-- Verified on WoW Forever 1.60.1: MouselookStop() alone does NOT clear GamePad Freelook;
-- SetGamePadFreeLook(false) clears both IsGamePadFreelookEnabled() and IsMouselooking()
-- without triggering ADDON_ACTION_FORBIDDEN.
local function clearStuckMouselook()
    if rightMouseDown() or leftMouseDown() then return false end
    local cleared = false
    if inGamePadFreelook() and type(SetGamePadFreeLook) == "function" then
        pcall(SetGamePadFreeLook, false)
        cleared = true
    end
    if inMouselook() and type(MouselookStop) == "function" then
        pcall(MouselookStop)
        cleared = true
    end
    if cleared then
        logNav("CLEAR_ML", inputDiagSummary())
    end
    return cleared
end

local function resetTurnTracking()
    turnStartedAt, turnSweepDeg, turnCheckAt, turnCheckFacing, turnMode = nil, 0, nil, nil, nil
end

local function resetUnstuck()
    unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = nil, nil, nil
    unstuck.progX, unstuck.progY, unstuck.progAt = nil, nil, nil
    unstuck.stage, unstuck.stageAt, unstuck.biasDeg = 0, nil, 0
    unstuck.jumpSentAt, unstuck.breathJumpAt = nil, nil
end

local function resetDetour()
    detour.active = false
    detour.partial = false
    detour.chain = 0
    detour.waypoints = nil
    detour.index = 2
    detour.point = nil
    detour.rejoinPt = nil
    detour.startedAt = nil
    detour.losCheckAt = nil
    detour.replans = 0
    detour.anchorX, detour.anchorY, detour.anchorAt = nil, nil, nil
    detour.stallX, detour.stallY = nil, nil
    detour.goalX, detour.goalY, detour.goalLevel = nil, nil, nil
    detour.cont, detour.level = nil, nil
end

local function isTryingToMove()
    if type(IsPlayerMoving) ~= "function" then return nil end
    local ok, v = pcall(IsPlayerMoving)
    if ok and (not issecretvalue or not issecretvalue(v)) and type(v) == "boolean" then return v end
    return nil
end

local function isLosingBreath()
    if type(GetMirrorTimerInfo) ~= "function" then return false end
    for i = 1, 3 do
        local ok, timer, _, _, scale, paused = pcall(GetMirrorTimerInfo, i)
        if ok and (not issecretvalue or not issecretvalue(timer)) and timer == "BREATH"
            and G.number(scale) and scale < 0 and (not G.number(paused) or paused == 0) then
            return true
        end
    end
    return false
end

local function sendJump(now)
    activeTurn = 0
    resetTurnTracking()
    if requestLauncher(KIND_JUMP) then
        unstuck.jumpSentAt = now
        return true
    end
    return false
end

local function setTurn(dir, now, facing)
    -- dir: 1 = left, -1 = right, 0 = none
    if dir == 0 then
        if activeTurn ~= 0
            or lastPaintedKind == KIND_TURN_LEFT or lastPaintedKind == KIND_TURN_RIGHT
            or lastPaintedKind == KIND_LOOK_LEFT or lastPaintedKind == KIND_LOOK_RIGHT then
            activeTurn = 0
            resetTurnTracking()
            lastTurnAt = now
            requestLauncher(KIND_IDLE)
            logNav("TURN_OFF", string.format("seq=%d fac=%.1f", navSeq, facing and math.deg(facing) or -1))
        end
        return
    end
    -- Always release stuck GamePad Freelook before deciding turn channel, so virtual sticks or
    -- gyro noise cannot leave IsMouselooking()==true and silently turn LEFT/RIGHT into strafe
    -- or route to bare MouseMove (which turns 0 degrees without RightButton held).
    clearStuckMouselook()
    local realMouselook = inMouselook() and rightMouseDown()
    local mode = realMouselook and "look" or "key"
    local changed = (activeTurn ~= dir or turnMode ~= mode)
    if changed then
        turnStartedAt = now
        turnSweepDeg = 0
        turnCheckAt = now
        turnCheckFacing = facing
        turnMode = mode
    end
    local kind
    if realMouselook then
        local effectiveDir = dir * lookSign
        kind = effectiveDir > 0 and KIND_LOOK_LEFT or KIND_LOOK_RIGHT
    else
        kind = dir > 0 and KIND_TURN_LEFT or KIND_TURN_RIGHT
    end
    activeTurn = dir
    lastTurnAt = now
    -- Refresh the strip on every active tick so the launcher's watchdog stays fed.
    requestLauncher(kind)
    if changed then
        logNav("TURN", string.format("dir=%d mode=%s kind=%d seq=%d fac=%.1f %s",
            dir, mode, kind, navSeq, facing and math.deg(facing) or -1, inputDiagSummary()))
    end
end

local hud = CreateFrame("Frame", "WFP_NavigationAssistHUD", UIParent)
hud:SetSize(280, 114)
hud:SetPoint("TOP", UIParent, "TOP", 0, -210)
hud:SetFrameStrata("MEDIUM")
hud:SetFrameLevel(1)
hud:SetClampedToScreen(true)
hud:SetMovable(true)
hud:EnableMouse(true)
hud:RegisterForDrag("LeftButton")
hud:SetScript("OnDragStart", hud.StartMoving)
hud:SetScript("OnDragStop", hud.StopMovingOrSizing)
local bg = hud:CreateTexture(nil, "BACKGROUND")
bg:SetAllPoints()
bg:SetColorTexture(0.06, 0.08, 0.11, 0.88)
local label = hud:CreateFontString(nil, "OVERLAY", "GameFontNormalLarge")
label:SetPoint("TOPLEFT", 12, -10)
label:SetPoint("TOPRIGHT", -30, -10)
label:SetJustifyH("LEFT")
local detail = hud:CreateFontString(nil, "OVERLAY", "GameFontHighlightSmall")
detail:SetPoint("TOPLEFT", label, "BOTTOMLEFT", 0, -8)
detail:SetPoint("TOPRIGHT", hud, "TOPRIGHT", -12, -34)
detail:SetJustifyH("LEFT")
detail:SetJustifyV("TOP")

local refreshMinimapButton, stopFollow, bindKey
local function closeHud()
    if state == "FOLLOW" or state == "ALIGN" or autorunOn then
        stopFollow("手动关闭")
    else
        userHid = true
        state = "OFF"
        holdStop = false
        stoppedReason = nil
        requestLauncher(KIND_IDLE)
        hud:Hide()
        if refreshMinimapButton then refreshMinimapButton() end
    end
end

local closeBtn = CreateFrame("Button", "WFP_NavigationAssistClose", hud, "UIPanelCloseButton")
closeBtn:SetSize(24, 24)
closeBtn:SetPoint("TOPRIGHT", hud, "TOPRIGHT", -2, -2)
closeBtn:SetScript("OnClick", closeHud)

local function show(title, text)
    label:SetText(title)
    detail:SetText(text or "")
    if refreshMinimapButton then refreshMinimapButton() end
end
local function say(text) print("|cff63c5ffWFP GPS|r " .. text) end

local function readAutorun()
    if type(IsAutoRunActive) ~= "function" then return nil end
    local ok, value = pcall(IsAutoRunActive)
    if ok and type(value) == "boolean" then return value end
    return nil
end

-- In WoW Forever 1.60.1 (Midnight 12.0), GetUnitSpeed("player") becomes a Secret Value during combat.
-- Fall back to our fresh world-coordinate velocity estimator instead of treating secret speed as 0.
local function readPlayerSpeed()
    if type(GetUnitSpeed) == "function" then
        local ok, sp = pcall(GetUnitSpeed, "player")
        if ok and G.number(sp) then return sp, true end
    end
    if motionEst.ready and motionEst.at and type(GetTime) == "function"
        and (GetTime() - motionEst.at) < 0.45 then
        return motionEst.speed, true
    end
    return 0, false
end

-- Never call ToggleAutoRun() from Lua (it raises ADDON_ACTION_FORBIDDEN in WoW Forever).
-- Always request KIND_AUTORUN so the launcher taps ALT-CTRL-SHIFT-F11 (bound to TOGGLEAUTORUN).
local function setAutorun(wantOn)
    local known = readAutorun()
    local isFalling = IsFalling and IsFalling() and true or false
    local sp, spReadable = readPlayerSpeed()
    if known == nil and not isFalling and spReadable then
        local now = GetTime()
        local sinceToggle = autorunSentAt and (now - autorunSentAt) or math.huge
        if sinceToggle >= 0.30 then
            if wantOn and sp > 1.8 then
                autorunOn = true
                return true, false
            elseif not wantOn and sp < 0.35 then
                autorunOn = false
                requestLauncher(KIND_IDLE)
                return true, false
            end
        end
    end
    if not G.shouldToggleAutorun(known, wantOn) then
        autorunOn = wantOn
        return true, false
    end
    -- When stopping without IsAutoRunActive, only skip toggling if we never started auto-run, OR
    -- a readable (non-secret) speed explicitly proves the character already stopped on flat ground.
    if not wantOn and known == nil then
        local justStarted = autorunSentAt and (GetTime() - autorunSentAt) < 1.5
        if not autorunOn or (spReadable and not isFalling and sp < 0.35 and not justStarted) then
            autorunOn = false
            requestLauncher(KIND_IDLE)
            return true, false
        end
    end
    activeTurn = 0
    resetTurnTracking()
    if requestLauncher(KIND_AUTORUN) then
        autorunOn = wantOn
        autorunSentAt = GetTime()
        return true, true
    end
    return false, false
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
    -- Combat must NOT interrupt ground navigation: override bindings (TOGGLEAUTORUN / TURNLEFT /
    -- TURNRIGHT) are pre-bound out of combat and remain legally callable during combat lockdown.
    local inCombat = ((InCombatLockdown and InCombatLockdown()) or (UnitAffectingCombat and UnitAffectingCombat("player"))) and true or false
    local isGhost = UnitIsGhost and UnitIsGhost("player") and true or false
    if UnitIsDeadOrGhost and UnitIsDeadOrGhost("player") and not isGhost then
        flags.dead = true
    end
    -- Jumping (IsFalling) and water crossings (IsSwimming) must NOT interrupt navigation.
    -- Only flying mounts and flight-master taxis count as non-ground / non-walkable states.
    local isFalling = IsFalling and IsFalling() and true or false
    local isSwimming = IsSwimming and IsSwimming() and true or false
    if (IsFlying and IsFlying()) or (UnitOnTaxi and UnitOnTaxi("player")) then
        flags.nonground = true
    end
    if flags.dead or flags.nonground then return flags end
    local api, why = apiTable()
    if not api then flags.noApi = true; flags.apiWhy = why; return flags end
    if not routeCache.subscribed and type(api.OnRouteChanged) == "function" then
        local subOk = pcall(api.OnRouteChanged, "WFP_NavigationAssist", function()
            routeCache.dirty = true
        end)
        if subOk then routeCache.subscribed = true end
    end
    local active = api.Active()
    if active ~= true then
        resetDetour()
        routeCache.guidance, routeCache.journey, routeCache.leg = nil, nil, nil
        routeCache.dirty = true
        flags.journeyWhy = "无活动路线"
        return flags
    end
    local x, y, cont = api.PlayerWorld()
    local facing, level = api.Facing(), api.PlayerLevel()
    if not G.number(x) or not G.number(y) or not G.number(cont)
        or not G.number(level) or not G.number(facing) then
        flags.unreadable = true
        return flags
    end
    if detour.active and (detour.cont ~= cont or detour.level ~= level) then
        resetDetour()
    end
    local map = C_Map and C_Map.GetBestMapForUnit and C_Map.GetBestMapForUnit("player")
    if not G.number(map) then flags.mapUnreadable = true; return flags end
    local now = type(GetTime) == "function" and GetTime() or 0
    -- Throttle heavy RouteApi table allocations (Journey / Guidance / OffRoute rebuild hundreds of
    -- Lua tables per call) to ~3-4 Hz or >=2.2 yd moved so low-end phone CPUs keep full budget for
    -- AzerothGPS background A* slices while steering projects live C++ UnitPosition at ~28 Hz.
    local pollSec = (routeCache.guidance == nil or routeCache.settling) and NAV_CFG.routeSettlingPollSec
        or ((state == "FOLLOW" or state == "ALIGN") and NAV_CFG.routePollSec or 0.45)
    local movedSq = (routeCache.x and routeCache.y)
        and ((x - routeCache.x) * (x - routeCache.x) + (y - routeCache.y) * (y - routeCache.y))
        or math.huge
    if routeCache.dirty or not routeCache.at or (now - routeCache.at) >= pollSec
        or routeCache.cont ~= cont or routeCache.level ~= level or routeCache.isGhost ~= isGhost
        or movedSq >= NAV_CFG.routeMoveRefreshSq then
        routeCache.dirty = false
        routeCache.at, routeCache.x, routeCache.y = now, x, y
        routeCache.cont, routeCache.level, routeCache.isGhost = cont, level, isGhost
        local journeyState = api.JourneyState()
        local journey = api.Journey()
        local settling = G.journeyInProgress(journeyState, journey)
        local jOk, jLeg = G.validJourney(api.Active(), journeyState, journey, isGhost, true)
        routeCache.journeyState, routeCache.journey, routeCache.settling = journeyState, journey, settling
        routeCache.journeyOk, routeCache.leg = jOk, jLeg
        if jOk then
            local freshGui = api.Guidance()
            if freshGui ~= nil or not settling then
                routeCache.guidance = freshGui
            end
            local off = type(api.OffRoute) == "function" and api.OffRoute() or nil
            routeCache.offYards = (type(off) == "table" and G.number(off.yards)) and off.yards or nil
        else
            if not settling then routeCache.guidance = nil end
            routeCache.offYards = nil
        end
    end
    local journeyState, journey = routeCache.journeyState, routeCache.journey
    local journeyOk, leg = routeCache.journeyOk, routeCache.leg
    if detour.active then
        if G.blockedJourney(journeyState, isGhost, true) then
            resetDetour()
        elseif journeyOk and leg and leg.to then
            if not G.number(leg.to.level) or leg.to.level ~= detour.goalLevel then
                resetDetour()
            elseif detour.goalX and detour.goalY and G.number(leg.to.worldX) and G.number(leg.to.worldY) then
                local gdx, gdy = leg.to.worldX - detour.goalX, leg.to.worldY - detour.goalY
                if (gdx * gdx + gdy * gdy) > 225 then
                    resetDetour()
                end
            end
        end
    end
    if not journeyOk then
        if detour.active and not G.blockedJourney(journeyState, isGhost, true) then
            leg = routeCache.leg
        else
            flags.journeyWhy = leg
            if not G.blockedJourney(journeyState, isGhost, true) and leg == "路线尚未就绪或已阻塞" then
                flags.transientReroute = true
            end
            return flags
        end
    end
    -- GetUnitSpeed("player") is a Midnight 12.0 Secret Value during combat; estimate ground speed
    -- directly from world (x, y) deltas so entering combat never interrupts navigation.
    if motionEst.x and motionEst.cont == cont and motionEst.level == level and motionEst.at then
        local dt = now - motionEst.at
        if dt >= 0.025 then
            if dt <= 1.0 then
                local mdx, mdy = x - motionEst.x, y - motionEst.y
                local inst = math.min(40, math.sqrt(mdx * mdx + mdy * mdy) / dt)
                motionEst.speed = motionEst.ready and (motionEst.speed * 0.45 + inst * 0.55) or inst
                motionEst.ready = true
            else
                motionEst.ready = false
            end
            motionEst.x, motionEst.y, motionEst.at = x, y, now
        end
    else
        motionEst.x, motionEst.y, motionEst.at, motionEst.cont, motionEst.level = x, y, now, cont, level
        motionEst.ready = false
    end
    local rawSpeed = GetUnitSpeed and GetUnitSpeed("player")
    local speedKnown = G.number(rawSpeed)
    local speed
    if speedKnown then
        speed = rawSpeed
        motionEst.speed = rawSpeed
    elseif motionEst.ready then
        speed = motionEst.speed
    else
        speed = (state == "FOLLOW" or autorunOn) and (cornerState.lastRunSpeed or 7) or 0
    end
    local speedReady = speedKnown or motionEst.ready
    local goal = leg and G.distance(x, y, leg.to, level) or nil
    if goal and goal <= ARRIVE_YD then
        resetDetour()
        flags.nearGoal = true
        return flags
    end
    local offYd = routeCache.offYards
    if offYd and not detour.active then
        if routeCache.settling and offYd > NAV_CFG.rerouteOffRouteYd and offYd <= NAV_CFG.settlingOffRouteMaxYd then
            -- AzerothGPS triggers off-route recalculation at 30 yd; on slower mobile CPUs wait for
            -- the fresh route from our current position instead of aborting or running backwards.
            flags.journeyWhy = "路线重新计算中"
            flags.transientReroute = true
            return flags
        end
        local maxOff = routeCache.settling and NAV_CFG.settlingOffRouteMaxYd or OFF_ROUTE_YD
        if offYd > maxOff then
            flags.offRoute = true
            return flags
        end
    elseif offYd and detour.active and offYd > NAV_CFG.settlingOffRouteMaxYd then
        resetDetour()
        flags.offRoute = true
        return flags
    end
    local inAlign = (state == "ALIGN")
    local refSpeed = inAlign and math.max(speed, cornerState.lastRunSpeed or 7) or speed
    local point, meta
    if detour.active and type(detour.waypoints) == "table" then
        local detourGui = { waypoints = detour.waypoints, index = detour.index, point = detour.point }
        if type(G.steerTarget) == "function" then
            point, meta = G.steerTarget(detourGui, x, y, level, refSpeed, inAlign)
        else
            point = G.nextPoint(detourGui, x, y, level, LOOKAHEAD_YD)
        end
        if not point then
            resetDetour()
        end
    end
    if not point then
        if type(G.steerTarget) == "function" then
            point, meta = G.steerTarget(routeCache.guidance, x, y, level, refSpeed, inAlign)
        else
            point = G.nextPoint(routeCache.guidance, x, y, level, LOOKAHEAD_YD)
        end
    end
    if not point then
        if routeCache.settling then
            routeCache.dirty = true
            flags.journeyWhy = "等待新路点计算"
            flags.transientReroute = true
            return flags
        end
        flags.noWaypoint = true
        return flags
    end
    local err, distance = G.heading(x, y, facing, point, level)
    if not err then flags.badHeading = true; return flags end
    flags.sample = {
        x = x, y = y, cont = cont, map = map, level = level,
        facing = facing, speed = speed, speedKnown = speedKnown, speedReady = speedReady,
        error = math.deg(err), distance = distance,
        goal = goal, ghost = isGhost, falling = isFalling, swimming = isSwimming, combat = inCombat,
        cte = meta and meta.cte or 0,
        cornerDeg = meta and meta.cornerDeg or 0,
        cornerLocked = meta and meta.locked or false,
    }
    return flags
end

local function safeCollect()
    local ok, flags = pcall(collect)
    if not ok or type(flags) ~= "table" then return {noApi = true, apiWhy = "API 调用受限或异常"} end
    return flags
end

local function clearMotion()
    activeTurn, lastTurnAt, alignStartedAt, rerouteWaitAt, speedLowSince = 0, nil, nil, nil, nil
    cornerState.lastRunSpeed, cornerState.lastAlignDoneAt, cornerState.resumeSilent = 7, nil, false
    routeCache.reroutePaused, routeCache.dirty = false, true
    resetTurnTracking()
    resetUnstuck()
    resetDetour()
    detour.cooldownAt = nil
    if OBS and type(OBS.clearContacts) == "function" then OBS.clearContacts() end
    previousFacing, lastProgress, lastX, lastY, startedAt = nil, nil, nil, nil, nil
end

stopFollow = function(reason)
    local was = state == "FOLLOW" or state == "ALIGN" or autorunOn
    logNav("STOP", string.format("prev=%s was=%d reason=%s %s", tostring(state), was and 1 or 0, tostring(reason), inputDiagSummary()))
    userHid = true
    state = "OFF"
    holdStop = false
    stoppedReason = nil
    clearMotion()
    if not was then
        requestLauncher(KIND_IDLE)
        hud:Hide()
        if refreshMinimapButton then refreshMinimapButton() end
        if reason and reason ~= "" then say(reason) end
        return
    end
    local stopped = setAutorun(false)
    if not stopped then requestLauncher(KIND_IDLE) end
    hud:Hide()
    if refreshMinimapButton then refreshMinimapButton() end
    say("导航已停止：" .. tostring(reason or "") .. (stopped and "" or "。自动奔跑未能关闭，请再按停止"))
end

local function hint(s)
    local direction = s.error > 3 and "左转" or s.error < -3 and "右转" or "直行"
    local dist = s.goal and string.format("终点 %.0f码", s.goal) or string.format("路点 %.0f码", s.distance)
    return string.format("%s %.0f° | %s", direction, math.abs(s.error), dist)
end

local function beginRun(s, now, silent)
    local ok, sentPulse = setAutorun(true)
    if not ok then
        stopFollow("无法开启自动奔跑")
        return
    end
    if not sentPulse then
        setTurn(0, now, s.facing)
    end
    state = "FOLLOW"
    startedAt = now
    alignStartedAt = nil
    speedLowSince = nil
    lastX, lastY, lastProgress = s.x, s.y, now
    previousFacing = s.facing
    if detour.active then
        detour.anchorX, detour.anchorY, detour.anchorAt = s.x, s.y, now
    end
    logNav("FOLLOW", string.format("err=%.1f dist=%.1f cte=%.2f fac=%.1f seq=%d %s",
        s.error, s.distance, s.cte or 0, math.deg(s.facing), navSeq, inputDiagSummary()))
    show("跟随中", "再按导航按钮或点停止\n" .. hint(s))
    if not silent then
        say("已开始沿当前步行路线自动奔跑")
    end
end

local function pauseForAlign(s, now)
    cornerState.lastRunSpeed = math.max(7, s.speed or 7)
    resetUnstuck()
    local ok = setAutorun(false)
    if not ok then return false end
    state = "ALIGN"
    alignStartedAt = now
    startedAt = nil
    speedLowSince = nil
    cornerState.resumeSilent = true
    logNav("CORNER_ALIGN", string.format("err=%.1f dist=%.1f spd=%.1f cte=%.2f %s",
        s.error, s.distance, s.speed or 0, s.cte or 0, inputDiagSummary()))
    show("急弯转向中", hint(s))
    return true
end

local function startFollow()
    local flags = safeCollect()
    local ok, why = G.mayStart(flags)
    if not ok or not flags.sample then
        show("未开始", why or "无可用步行路线")
        say(why or "无可用步行路线")
        return false
    end
    local s = flags.sample
    local now = GetTime()
    holdStop, stoppedReason = false, nil
    cornerState.lastRunSpeed = math.max(7, s.speed or 7)
    cornerState.lastAlignDoneAt = nil
    cornerState.resumeSilent = false
    lastLevel, lastContinent, lastMap = s.level, s.cont, s.map
    previousFacing, lastX, lastY, lastProgress = s.facing, s.x, s.y, now
    if math.abs(s.error) > ALIGN_START_DEG then
        state = "ALIGN"
        alignStartedAt = now
        startedAt = nil
        logNav("ALIGN", string.format("err=%.1f dist=%.1f fac=%.1f %s",
            s.error, s.distance, math.deg(s.facing), inputDiagSummary()))
        show("转向对准中", hint(s))
        say("正在转向对准路线方向…")
        setTurn(s.error > 0 and 1 or -1, now, s.facing)
        return true
    end
    beginRun(s, now, false)
    return true
end

local function onToggle()
    logNav("TOGGLE", string.format("state=%s autorun=%d %s", tostring(state), autorunOn and 1 or 0, inputDiagSummary()))
    if state == "FOLLOW" or state == "ALIGN" or autorunOn then
        stopFollow("手动停止")
        return
    end
    local wasShown = hud:IsShown()
    clearStuckMouselook()
    local ok = startFollow()
    if ok then
        userHid = false
        hud:Show()
        if refreshMinimapButton then refreshMinimapButton() end
    elseif wasShown then
        userHid = false
        if state == "OFF" then state = "ADVISORY" end
        hud:Show()
        if refreshMinimapButton then refreshMinimapButton() end
    else
        userHid = true
        state = "OFF"
        holdStop = false
        stoppedReason = nil
        hud:Hide()
        if refreshMinimapButton then refreshMinimapButton() end
    end
end
WFP_NavAssist_Toggle = onToggle

local function checkTurnProgress(s, now, allowSpinAbort)
    if activeTurn == 0 then return true end
    if previousFacing then
        turnSweepDeg = turnSweepDeg + math.abs(math.deg(G.wrap(s.facing - previousFacing)))
    end
    if turnCheckAt and turnCheckFacing and (now - turnCheckAt) >= LOOK_CHECK_SEC then
        local turned = G.wrap(s.facing - turnCheckFacing)
        if turnMode == "look" and turned * activeTurn < -0.07 then
            lookSign = -lookSign
            logNav("FLIP_SIGN", string.format("lookSign=%d turned=%.1f dir=%d", lookSign, math.deg(turned), activeTurn))
        elseif math.abs(turned) < 0.03 then
            -- Facing did not respond to turn input: re-assert bindings & clear any lingering freelook.
            logNav("NO_TURN", string.format("state=%s mode=%s dir=%d err=%.1f fac=%.1f spd=%.1f %s",
                tostring(state), tostring(turnMode), activeTurn, s.error, math.deg(s.facing), s.speed, inputDiagSummary()))
            if bindKey then bindKey() end
            clearStuckMouselook()
        end
        turnCheckAt = now
        turnCheckFacing = s.facing
    end
    if allowSpinAbort and (turnSweepDeg > SPIN_GUARD_DEG
        or (turnStartedAt and (now - turnStartedAt) > SPIN_GUARD_SEC)) then
        stopFollow("转向未收敛，已自动保护停止")
        return false
    end
    return true
end

local function predictedStopError(steerErr, now)
    local signed = steerErr * activeTurn
    if signed <= 0 then return signed end
    local absErr = math.abs(steerErr)
    local holdSec = turnStartedAt and (now - turnStartedAt) or 0
    if turnMode == "key" and type(G.predictedTurnRemaining) == "function" then
        if absErr <= 20 or turnSweepDeg >= 2.0 then
            return (G.predictedTurnRemaining(steerErr, activeTurn, holdSec, NAV_CFG.turnRateDeg, NAV_CFG.turnLatencySec))
        end
    elseif turnSweepDeg >= 2.0 then
        return signed - 4.0
    end
    return signed
end

local function tryStartDetour(s, now, isReplan, force)
    if not OBS or type(OBS.planDetour) ~= "function" then return false end
    if not force and detour.cooldownAt and (now - detour.cooldownAt) < 1.2 then return false end
    if not routeCache.guidance then return false end
    detour.cooldownAt = now
    local plan, why = OBS.planDetour(s.cont, s.x, s.y, s.facing, routeCache.guidance, s.level,
        isReplan and { stamp = false } or nil)
    if not plan or type(plan.waypoints) ~= "table" or #plan.waypoints < 2 then
        logNav("DETOUR_MISS", string.format("replan=%d why=%s spd=%.1f",
            isReplan and 1 or 0, tostring(why or "?"), s.speed or 0))
        return false
    end
    detour.active = true
    detour.partial = plan.partial and true or false
    detour.waypoints = plan.waypoints
    detour.index = plan.index or 2
    detour.point = plan.point or plan.waypoints[2]
    detour.rejoinPt = plan.rejoinPt or plan.waypoints[#plan.waypoints]
    if not isReplan then
        detour.startedAt = now
        detour.replans = 0
        detour.chain = 0
        detour.stallX, detour.stallY = s.x, s.y
    else
        detour.replans = detour.replans + 1
    end
    detour.losCheckAt = now
    detour.anchorX, detour.anchorY, detour.anchorAt = s.x, s.y, now
    detour.cont, detour.level = s.cont, s.level
    local leg = routeCache.leg
    if leg and leg.to and G.number(leg.to.worldX) and G.number(leg.to.worldY) and G.number(leg.to.level) then
        detour.goalX, detour.goalY, detour.goalLevel = leg.to.worldX, leg.to.worldY, leg.to.level
    else
        detour.goalX, detour.goalY, detour.goalLevel = nil, nil, nil
    end
    resetUnstuck()
    unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
    logNav("DETOUR_START", string.format("replan=%d partial=%d chain=%d wps=%d rdist=%.1f",
        isReplan and 1 or 0, detour.partial and 1 or 0, detour.chain, #plan.waypoints, plan.routeDist or 0))
    return true
end

local function checkDetourRejoin(s, now)
    if not detour.active then return false end
    if detour.startedAt and (now - detour.startedAt) > 10.0 then
        logNav("DETOUR_EXIT", "timeout")
        resetDetour()
        detour.cooldownAt = now
        resetUnstuck()
        unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
        return true
    end
    if detour.rejoinPt then
        local rdist = G.distance(s.x, s.y, detour.rejoinPt, s.level)
        if rdist and rdist <= 4.0 then
            if detour.partial and detour.chain < 3 then
                detour.chain = detour.chain + 1
                if tryStartDetour(s, now, true, true) then
                    logNav("DETOUR_CHAIN", string.format("chain=%d partial=%d",
                        detour.chain, detour.partial and 1 or 0))
                    return false
                end
            end
            logNav("DETOUR_EXIT", string.format("rejoin=%.2f", rdist))
            resetDetour()
            resetUnstuck()
            unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
            return true
        end
    end
    if routeCache.guidance and OBS and type(OBS.hasLineOfSight) == "function"
        and detour.startedAt and (now - detour.startedAt) >= 0.80
        and (not detour.losCheckAt or (now - detour.losCheckAt) >= 0.25) then
        detour.losCheckAt = now
        local pt = type(G.steerTarget) == "function"
            and G.steerTarget(routeCache.guidance, s.x, s.y, s.level, s.speed, false)
            or G.nextPoint(routeCache.guidance, s.x, s.y, s.level, LOOKAHEAD_YD)
        if pt then
            local dNow = G.distance(s.x, s.y, pt, s.level)
            local dStall = (detour.stallX and detour.stallY)
                and math.sqrt((pt.worldX - detour.stallX) * (pt.worldX - detour.stallX)
                    + (pt.worldY - detour.stallY) * (pt.worldY - detour.stallY))
                or 0
            local movedFromStall = (detour.stallX and detour.stallY)
                and math.sqrt((s.x - detour.stallX) * (s.x - detour.stallX)
                    + (s.y - detour.stallY) * (s.y - detour.stallY))
                or 0
            if dNow and dNow >= 4.0 and dNow <= 22.0 and movedFromStall >= 2.5 and dNow + 0.5 < dStall
                and OBS.hasLineOfSight(s.cont, s.x, s.y, pt.worldX, pt.worldY) then
                logNav("DETOUR_EXIT", string.format("los d=%.1f", dNow))
                resetDetour()
                resetUnstuck()
                unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
                return true
            end
        end
    end
    return false
end

-- Three-stage closed-loop obstacle bypass + shoreline/underwater jump assist.
-- Stage 1 (0.65s blocked): jump over low logs, roots, rocks, steps, or riverbank ledges.
-- Stage 2 (+0.75s still blocked): steer 55 deg sideways around tree trunks, boulders, or posts.
-- Stage 3 (+1.15s still blocked): flip -85 deg to the opposite side + jump to clear wide fences/walls.
local function updateUnstuck(s, now)
    if s.swimming and isLosingBreath()
        and (not unstuck.breathJumpAt or (now - unstuck.breathJumpAt) >= 0.45) then
        unstuck.breathJumpAt = now
        sendJump(now)
        logNav("SWIM_SURFACE", string.format("spd=%.1f", s.speed or 0))
        return true
    end
    if unstuck.jumpSentAt and (now - unstuck.jumpSentAt) < NAV_CFG.jumpHoldSec then
        return true
    end
    if not startedAt or (now - startedAt) < 0.55 then
        unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
        unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
        return false
    end
    if not unstuck.anchorX or not unstuck.anchorAt then
        unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
        unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
        return false
    end
    if not unstuck.progX or not unstuck.progAt then
        unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
    end
    local adx, ady = s.x - unstuck.anchorX, s.y - unstuck.anchorY
    local movedYd = math.sqrt(adx * adx + ady * ady)
    if unstuck.stage == 0 then
        local stuckTriggered = false
        if movedYd >= NAV_CFG.stuckMoveYd then
            unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
        elseif (now - unstuck.anchorAt) >= NAV_CFG.stuckProbeSec then
            stuckTriggered = true
        end
        local progEl = now - unstuck.progAt
        if not stuckTriggered and progEl >= 1.4 then
            local b = s.facing + math.rad(s.error or 0)
            local pdx, pdy = s.x - unstuck.progX, s.y - unstuck.progY
            local fwd = pdx * math.cos(b) + pdy * math.sin(b)
            local net = math.sqrt(pdx * pdx + pdy * pdy)
            local minFwd = math.max(1.2, 0.22 * (cornerState.lastRunSpeed or 7) * progEl)
            unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
            if fwd < minFwd and net < 2.5 then
                logNav("UNSTUCK_SLIDE", string.format("fwd=%.2f net=%.2f el=%.2f spd=%.1f",
                    fwd, net, progEl, s.speed or 0))
                stuckTriggered = true
            end
        elseif stuckTriggered then
            unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
        end
        if stuckTriggered then
            if tryStartDetour(s, now, false) then
                return false
            end
            unstuck.stage = 1
            unstuck.stageAt = now
            unstuck.side = math.abs(s.error) >= 3 and (s.error >= 0 and 1 or -1) or -unstuck.lastClearSide
            unstuck.biasDeg = 0
            sendJump(now)
            logNav("UNSTUCK_1_JUMP", string.format("moved=%.2f spd=%.1f swim=%d", movedYd, s.speed or 0, s.swimming and 1 or 0))
            return true
        end
    elseif unstuck.stage == 1 then
        if movedYd >= NAV_CFG.stage1ClearYd then
            logNav("UNSTUCK_OK", string.format("stage=1 moved=%.2f", movedYd))
            resetUnstuck()
            unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
            unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
        elseif (now - unstuck.stageAt) >= NAV_CFG.stage1Sec then
            if OBS and type(OBS.stampContact) == "function" then
                OBS.stampContact(s.cont, s.x, s.y, s.facing, 1.25)
            end
            if tryStartDetour(s, now, false, true) then
                return false
            end
            unstuck.stage = 2
            unstuck.stageAt = now
            unstuck.biasDeg = unstuck.side * NAV_CFG.stage2BiasDeg
            logNav("UNSTUCK_2_SIDE", string.format("side=%d bias=%d moved=%.2f", unstuck.side, unstuck.biasDeg, movedYd))
        end
    elseif unstuck.stage == 2 then
        if movedYd >= NAV_CFG.stage2ClearYd and (now - unstuck.stageAt) >= 0.50 then
            unstuck.lastClearSide = unstuck.side
            logNav("UNSTUCK_OK", string.format("stage=2 side=%d moved=%.2f", unstuck.side, movedYd))
            resetUnstuck()
            unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
            unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
        elseif (now - unstuck.stageAt) >= NAV_CFG.stage2Sec then
            if OBS and type(OBS.stampContact) == "function" then
                OBS.stampContact(s.cont, s.x, s.y, s.facing, 1.25)
            end
            if tryStartDetour(s, now, false, true) then
                return false
            end
            unstuck.stage = 3
            unstuck.stageAt = now
            unstuck.side = -unstuck.side
            unstuck.biasDeg = unstuck.side * NAV_CFG.stage3BiasDeg
            sendJump(now)
            logNav("UNSTUCK_3_FLIP", string.format("side=%d bias=%d moved=%.2f", unstuck.side, unstuck.biasDeg, movedYd))
            return true
        end
    elseif unstuck.stage == 3 then
        if movedYd >= NAV_CFG.stage3ClearYd and (now - unstuck.stageAt) >= 0.60 then
            unstuck.lastClearSide = unstuck.side
            logNav("UNSTUCK_OK", string.format("stage=3 side=%d moved=%.2f", unstuck.side, movedYd))
            resetUnstuck()
            unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
            unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
        elseif (now - unstuck.stageAt) >= NAV_CFG.stage3Sec then
            resetUnstuck()
            unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
            unstuck.progX, unstuck.progY, unstuck.progAt = s.x, s.y, now
        end
    end
    return false
end

local function steerFollow(s, now)
    if s.speed and s.speed > 1 then cornerState.lastRunSpeed = s.speed end
    local dx, dy = s.x - (lastX or s.x), s.y - (lastY or s.y)
    if dx * dx + dy * dy >= 4 then lastX, lastY, lastProgress = s.x, s.y, now end
    -- Keep KIND_AUTORUN visible on the pixel strip for 200ms so the launcher never misses it.
    if autorunSentAt and (now - autorunSentAt) < NAV_CFG.autorunHoldSec then
        previousFacing = s.facing
        return
    end
    -- While the player is typing in chat/EditBox, release LEFT/RIGHT turns so arrow holds never
    -- disturb the text cursor or trigger false turn-stall aborts.
    if isTyping() then
        if activeTurn ~= 0 then setTurn(0, now, s.facing) end
        previousFacing = s.facing
        return
    end
    if detour.active then
        if s.swimming and isLosingBreath()
            and (not unstuck.breathJumpAt or (now - unstuck.breathJumpAt) >= 0.45) then
            unstuck.breathJumpAt = now
            sendJump(now)
            logNav("SWIM_SURFACE", string.format("spd=%.1f", s.speed or 0))
            previousFacing = s.facing
            return
        end
        if unstuck.jumpSentAt and (now - unstuck.jumpSentAt) < NAV_CFG.jumpHoldSec then
            previousFacing = s.facing
            return
        end
        if not startedAt or (now - startedAt) < 0.55 or not detour.anchorX or not detour.anchorAt then
            detour.anchorX, detour.anchorY, detour.anchorAt = s.x, s.y, now
        else
            local ddx, ddy = s.x - detour.anchorX, s.y - detour.anchorY
            local dmoved = math.sqrt(ddx * ddx + ddy * ddy)
            if dmoved >= NAV_CFG.stuckMoveYd then
                detour.anchorX, detour.anchorY, detour.anchorAt = s.x, s.y, now
            elseif (now - detour.anchorAt) >= 0.75 then
                if detour.replans < 3 then
                    if not detour.cooldownAt or (now - detour.cooldownAt) >= 1.2 then
                        if OBS and type(OBS.stampContact) == "function" then
                            OBS.stampContact(s.cont, s.x, s.y, s.facing, 1.25)
                        end
                        if not tryStartDetour(s, now, true) then
                            logNav("DETOUR_FALLBACK", "replan failed")
                            resetDetour()
                            resetUnstuck()
                            unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
                        end
                    end
                else
                    logNav("DETOUR_FALLBACK", "replan cap")
                    resetDetour()
                    resetUnstuck()
                    unstuck.anchorX, unstuck.anchorY, unstuck.anchorAt = s.x, s.y, now
                end
            end
        end
    else
        if updateUnstuck(s, now) then
            previousFacing = s.facing
            return
        end
        if detour.active and type(detour.waypoints) == "table" then
            local detourGui = { waypoints = detour.waypoints, index = detour.index, point = detour.point }
            local dpt, dmeta = type(G.steerTarget) == "function"
                and G.steerTarget(detourGui, s.x, s.y, s.level, s.speed, false)
                or G.nextPoint(detourGui, s.x, s.y, s.level, LOOKAHEAD_YD)
            if dpt then
                local derr, ddist = G.heading(s.x, s.y, s.facing, dpt, s.level)
                if derr then
                    s.error = math.deg(derr)
                    s.distance = ddist
                    s.cte = dmeta and dmeta.cte or 0
                    s.cornerDeg = dmeta and dmeta.cornerDeg or 0
                    s.cornerLocked = dmeta and dmeta.locked or false
                end
            end
        end
    end
    local steerErr = unstuck.biasDeg ~= 0 and math.deg(G.wrap(math.rad(s.error + unstuck.biasDeg))) or s.error
    local absErr = math.abs(steerErr)
    local alignTrig = s.swimming and NAV_CFG.swimAlignDeg
        or ((s.speed or 0) >= NAV_CFG.fastSpeedYd and NAV_CFG.followAlignFastDeg or NAV_CFG.followAlignBaseDeg)
    local cooldownOk = not cornerState.lastAlignDoneAt or (now - cornerState.lastAlignDoneAt) >= NAV_CFG.alignCooldownSec
    if unstuck.stage == 0 and not s.swimming and not s.falling and absErr >= alignTrig and (cooldownOk or absErr >= 90) then
        if pauseForAlign(s, now) then
            previousFacing = s.facing
            return
        end
    end
    if activeTurn ~= 0 then
        -- Smith-predictor lead release absorbs ~85ms pixel-to-keyup latency without overshoot/weaving.
        if predictedStopError(steerErr, now) <= STEER_OFF_DEG then
            setTurn(0, now, s.facing)
        else
            if not checkTurnProgress(s, now, true) then return end
            setTurn(activeTurn, now, s.facing)
        end
    else
        local settling = lastTurnAt and (now - lastTurnAt) < NAV_CFG.settleSec and absErr < 22
        if not settling and absErr >= STEER_ON_DEG then
            setTurn(steerErr > 0 and 1 or -1, now, s.facing)
        end
    end
    if (now - lastHeartbeatLogAt) >= 0.5 then
        lastHeartbeatLogAt = now
        logNav("TICK", string.format("st=%s err=%.1f bias=%d dist=%.1f cte=%.2f fac=%.1f spd=%.1f swim=%d un=%d turn=%d kind=%d",
            tostring(state), s.error, unstuck.biasDeg, s.distance, s.cte or 0, math.deg(s.facing), s.speed,
            s.swimming and 1 or 0, unstuck.stage, activeTurn, lastPaintedKind))
    end
    previousFacing = s.facing
end

local function update()
    local now = GetTime()
    local flags = safeCollect()
    local s = flags.sample
    if state == "ALIGN" then
        if autorunSentAt and (now - autorunSentAt) < NAV_CFG.autorunHoldSec then
            local confirmedStopped = not autorunOn and s and s.speedReady and s.speed < 0.5 and not s.falling and (now - autorunSentAt) >= 0.09
            if not confirmedStopped then
                if s then previousFacing = s.facing end
                return
            end
        end
        if flags.transientReroute and not flags.dead and not flags.nonground then
            rerouteWaitAt = rerouteWaitAt or now
            if (now - rerouteWaitAt) < NAV_CFG.rerouteWaitSec then
                alignStartedAt = now
                setTurn(0, now)
                show("转向对准中（路线计算）", "等待 AzerothGPS 计算路线…")
                return
            end
        else
            rerouteWaitAt = nil
        end
        local why = G.routeBlock(flags)
        if why or not s then stopFollow(why or "位置/方向不可读"); return end
        if lastLevel ~= nil and (s.level ~= lastLevel or s.cont ~= lastContinent) then
            stopFollow("地图或层级变化"); return
        end
        lastMap = s.map
        if alignStartedAt and (now - alignStartedAt) > ALIGN_TIMEOUT_SEC then
            stopFollow("转向对准超时，请确认启动器已连接"); return
        end
        local predRem = math.abs(s.error)
        if activeTurn ~= 0 and (s.error * activeTurn) > 0 and turnSweepDeg >= 3 then
            predRem = predictedStopError(s.error, now)
        end
        if math.abs(s.error) <= ALIGN_DONE_DEG or predRem <= ALIGN_DONE_DEG then
            cornerState.lastAlignDoneAt = now
            local silent = cornerState.resumeSilent
            cornerState.resumeSilent = false
            beginRun(s, now, silent)
            return
        end
        if isTyping() then
            if activeTurn ~= 0 then setTurn(0, now, s.facing) end
            alignStartedAt = now
            previousFacing = s.facing
            return
        end
        checkTurnProgress(s, now, false)
        show(cornerState.resumeSilent and "急弯转向中" or "转向对准中", hint(s))
        setTurn(s.error > 0 and 1 or -1, now, s.facing)
        previousFacing = s.facing
        return
    end
    if state == "FOLLOW" then
        if flags.transientReroute and not flags.dead and not flags.nonground then
            rerouteWaitAt = rerouteWaitAt or now
            local waited = now - rerouteWaitAt
            if waited < NAV_CFG.rerouteWaitSec then
                lastProgress = now
                speedLowSince = nil
                resetUnstuck()
                if waited >= 0.35 and autorunOn and (not autorunSentAt or (now - autorunSentAt) >= 0.30) then
                    setAutorun(false)
                    routeCache.reroutePaused = true
                elseif not autorunSentAt or (now - autorunSentAt) >= (NAV_CFG.autorunHoldSec + 0.02) then
                    setTurn(0, now)
                end
                show("跟随中（路线计算中）", "等待 AzerothGPS 计算新路线，就绪后自动继续…")
                return
            end
        elseif rerouteWaitAt then
            rerouteWaitAt = nil
            if routeCache.reroutePaused and s then
                routeCache.reroutePaused = false
                if math.abs(s.error) > ALIGN_START_DEG then
                    state = "ALIGN"
                    alignStartedAt = now
                    startedAt = nil
                    cornerState.resumeSilent = true
                    show("转向对准新路线", hint(s))
                    setTurn(s.error > 0 and 1 or -1, now, s.facing)
                    previousFacing = s.facing
                    return
                else
                    beginRun(s, now, true)
                    return
                end
            end
            routeCache.reroutePaused = false
        end
        local abort = {
            combat = flags.combat, dead = flags.dead, nonground = flags.nonground,
            noApi = flags.noApi, apiWhy = flags.apiWhy, journeyWhy = flags.journeyWhy,
            unreadable = flags.unreadable, mapUnreadable = flags.mapUnreadable,
            speedUnreadable = flags.speedUnreadable, nearGoal = flags.nearGoal,
            offRoute = flags.offRoute, noWaypoint = flags.noWaypoint, badHeading = flags.badHeading,
        }
        if s then
            -- Allow seamless zone border crossings on the same continent/level (e.g. Elwynn -> Stormwind).
            abort.mapChanged = lastLevel ~= nil and (s.level ~= lastLevel or s.cont ~= lastContinent)
            lastMap = s.map
            local sinceStart = startedAt and (now - startedAt) or 0
            -- Do NOT abort on IsMouselooking(): Android portrait/shooter camera holds right-mouse mouselook.
            -- When AutoRun is still pushing against an obstacle (IsPlayerMoving() == true), let the
            -- 3-stage unstuck controller jump/detour around it instead of aborting on speedLow.
            local trying = isTryingToMove()
            local pushingObstacle = (trying == true) or (trying == nil and (unstuck.stage > 0 or detour.active))
            local lowDebounce = s.speedKnown and SPEED_LOW_DEBOUNCE_SEC or NAV_CFG.combatSpeedLowSec
            if trying == nil and unstuck.stage == 0 and not detour.active then
                lowDebounce = math.max(lowDebounce, NAV_CFG.stuckProbeSec + 0.25)
            end
            if s.speedReady and s.speed < 1 and not s.falling and not pushingObstacle then
                speedLowSince = speedLowSince or now
                abort.speedLow = (now - speedLowSince) >= lowDebounce
            else
                speedLowSince = nil
                abort.speedLow = false
            end
            local recentlyTurned = activeTurn ~= 0 or (lastTurnAt and (now - lastTurnAt) < 0.6)
            if previousFacing and not recentlyTurned and sinceStart >= 1 then
                abort.externalTurn = math.abs(math.deg(G.wrap(s.facing - previousFacing))) > 35
            end
            if lastProgress and (now - lastProgress) > NAV_CFG.noProgressSec then
                local dx, dy = s.x - lastX, s.y - lastY
                if dx * dx + dy * dy < 4 then abort.noProgress = true end
            end
        end
        local why = G.followAbort(abort, startedAt and (now - startedAt) or nil)
        if why or not s then stopFollow(why or "位置/方向不可读"); return end
        if checkDetourRejoin(s, now) and routeCache.guidance then
            local pt, meta = type(G.steerTarget) == "function"
                and G.steerTarget(routeCache.guidance, s.x, s.y, s.level, s.speed, false)
                or G.nextPoint(routeCache.guidance, s.x, s.y, s.level, LOOKAHEAD_YD)
            if pt then
                local err, dist = G.heading(s.x, s.y, s.facing, pt, s.level)
                if err then
                    s.error = math.deg(err)
                    s.distance = dist
                    s.cte = meta and meta.cte or 0
                    s.cornerDeg = meta and meta.cornerDeg or 0
                    s.cornerLocked = meta and meta.locked or false
                end
            end
        end
        local title = (detour.active and (detour.partial and "本地绕障中·寻找出口（再按停止）" or "本地绕障中（再按停止）"))
            or (unstuck.stage == 1 and "越障跳跃中（再按停止）")
            or (unstuck.stage >= 2 and "自动绕障中（再按停止）")
            or (s.swimming and "游泳跟随中（再按停止）")
            or (s.ghost and "跑尸跟随中（再按停止）")
            or (s.combat and "战斗跟随中（再按停止）" or "跟随中（再按停止）")
        show(title, hint(s))
        steerFollow(s, now)
        return
    end
    local why = G.routeBlock(flags)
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

button("跟随", 16, function()
    onToggle()
end)
button("停止", 154, function()
    if state == "FOLLOW" or state == "ALIGN" or autorunOn then
        stopFollow("手动停止")
    else
        local sp, spReadable = readPlayerSpeed()
        if spReadable and sp > 1.0 and not (IsFalling and IsFalling()) then
            autorunOn = true
            stopFollow("手动停止")
        else
            userHid = true
            state = "OFF"
            holdStop = false
            stoppedReason = nil
            requestLauncher(KIND_IDLE)
            hud:Hide()
            if refreshMinimapButton then refreshMinimapButton() end
            say("当前没有自动奔跑")
        end
    end
end)

-- Minimap button: left-click toggles HUD, right-click starts/stops navigation, drag repositions.
local mmBtn = CreateFrame("Button", "WFP_NavAssistMinimapButton", Minimap)
mmBtn:SetSize(32, 32)
mmBtn:SetFrameStrata("MEDIUM")
mmBtn:SetFrameLevel(8)
mmBtn:RegisterForClicks("LeftButtonUp", "RightButtonUp")
mmBtn:RegisterForDrag("LeftButton")
mmBtn:SetHighlightTexture("Interface\\Minimap\\UI-Minimap-ZoomButton-Highlight")

local mmBg = mmBtn:CreateTexture(nil, "BACKGROUND")
mmBg:SetTexture("Interface\\Minimap\\UI-Minimap-Background")
mmBg:SetSize(22, 22)
mmBg:SetPoint("CENTER", 0, 0)

local mmIcon = mmBtn:CreateTexture(nil, "ARTWORK")
mmIcon:SetTexture("Interface\\Icons\\Ability_Hunter_Pathfinding")
mmIcon:SetTexCoord(0.08, 0.92, 0.08, 0.92)
mmIcon:SetSize(19, 19)
mmIcon:SetPoint("CENTER", 0, 0)

local mmGlow = mmBtn:CreateTexture(nil, "OVERLAY")
mmGlow:SetTexture("Interface\\Minimap\\UI-Minimap-ZoomButton-Highlight")
mmGlow:SetBlendMode("ADD")
mmGlow:SetVertexColor(0.25, 0.95, 0.55, 0.85)
mmGlow:SetSize(32, 32)
mmGlow:SetPoint("CENTER", 0, 0)
mmGlow:Hide()

local mmBorder = mmBtn:CreateTexture(nil, "OVERLAY")
mmBorder:SetTexture("Interface\\Minimap\\MiniMap-TrackingBorder")
mmBorder:SetSize(54, 54)
mmBorder:SetPoint("TOPLEFT", 0, 0)

local mmAngle = 155
local function positionMinimapButton(deg)
    mmAngle = deg or mmAngle
    local rad = math.rad(mmAngle)
    local radius = (Minimap and Minimap:GetWidth() and (Minimap:GetWidth() / 2 + 6)) or 80
    mmBtn:ClearAllPoints()
    mmBtn:SetPoint("CENTER", Minimap, "CENTER", math.cos(rad) * radius, math.sin(rad) * radius)
end

refreshMinimapButton = function()
    local active = state == "FOLLOW" or state == "ALIGN"
    mmGlow:SetShown(active)
    if active then
        mmIcon:SetVertexColor(0.65, 1, 0.75)
    elseif hud:IsShown() then
        mmIcon:SetVertexColor(1, 1, 1)
    else
        mmIcon:SetVertexColor(0.75, 0.82, 0.92)
    end
end

mmBtn:SetScript("OnDragStart", function(self)
    self:SetScript("OnUpdate", function()
        local mx, my = Minimap:GetCenter()
        local cx, cy = GetCursorPosition()
        local scale = Minimap:GetEffectiveScale()
        if not (mx and my and cx and cy and scale and scale > 0) then return end
        local dx, dy = cx / scale - mx, cy / scale - my
        local deg = math.deg(math.atan2 and math.atan2(dy, dx) or math.atan(dy, dx))
        positionMinimapButton(deg)
        WFP_NavigationAssistDB = WFP_NavigationAssistDB or {}
        WFP_NavigationAssistDB.minimapAngle = deg
    end)
end)
mmBtn:SetScript("OnDragStop", function(self)
    self:SetScript("OnUpdate", nil)
end)
mmBtn:SetScript("OnClick", function(_, btn)
    if btn == "RightButton" then
        onToggle()
    else
        if hud:IsShown() then
            closeHud()
        else
            userHid = false
            holdStop = false
            if state == "OFF" then state = "ADVISORY" end
            hud:Show()
            refreshMinimapButton()
        end
    end
end)
mmBtn:SetScript("OnEnter", function(self)
    if not GameTooltip then return end
    GameTooltip:SetOwner(self, "ANCHOR_LEFT")
    GameTooltip:AddLine("竖屏 GPS 导航", 0.39, 0.77, 1)
    local st = (state == "FOLLOW" and "跟随中")
        or (state == "ALIGN" and "转向对准中")
        or (hud:IsShown() and "待机（浮窗已显示）")
        or "已隐藏"
    GameTooltip:AddLine("状态：" .. st, 1, 1, 1)
    GameTooltip:AddLine("左键：显示 / 关闭导航浮窗", 0.85, 0.85, 0.85)
    GameTooltip:AddLine("右键：开始 / 停止自动导航", 0.85, 0.85, 0.85)
    GameTooltip:AddLine("拖动：调整小地图图标位置", 0.7, 0.7, 0.7)
    GameTooltip:Show()
end)
mmBtn:SetScript("OnLeave", function()
    if GameTooltip then GameTooltip:Hide() end
end)

-- Off-screen click target for the control button, plus secure override owners for
-- TOGGLEAUTORUN / TURNLEFT / TURNRIGHT (all legal Blizzard actions, no protected Lua calls).
local toggle = CreateFrame("Button", "WFP_NavAssistToggle", UIParent)
toggle:SetSize(1, 1)
toggle:SetPoint("TOPLEFT", UIParent, "TOPLEFT", -8, 8)
toggle:RegisterForClicks("AnyDown", "AnyUp")
toggle:SetScript("OnClick", function()
    local now = type(GetTime) == "function" and GetTime() or nil
    if now and NAV_CFG.lastToggleAt and (now - NAV_CFG.lastToggleAt) < 0.20 then return end
    NAV_CFG.lastToggleAt = now
    local ok, err = pcall(onToggle)
    if not ok then error(err) end
end)

local bindOwner = CreateFrame("Frame", "WFP_NavAssistBindings", UIParent)
local function bindClick(key, click, name)
    if GetBindingAction and GetBindingAction(key, true) == click then return end
    SetOverrideBindingClick(toggle, true, key, name, "LeftButton")
end
local function bindAction(key, action, priority)
    if GetBindingAction and GetBindingAction(key, true) == action then return end
    SetOverrideBinding(bindOwner, priority == true, key, action)
end
bindKey = function()
    if (InCombatLockdown and InCombatLockdown()) or isTyping() then return end
    if type(SetOverrideBindingClick) == "function" then
        bindClick(KEY, CLICK, "WFP_NavAssistToggle")
    end
    if type(SetOverrideBinding) == "function" then
        bindAction(AUTORUN_KEY, "TOGGLEAUTORUN", true)
        bindAction(JUMP_KEY, "JUMP", true)
        bindAction(TURN_LEFT_KEY, "TURNLEFT", false)
        bindAction(TURN_RIGHT_KEY, "TURNRIGHT", false)
    end
end

-- Always-shown driver frame so bindKey() and OnUpdate keep working reliably.
local driver = CreateFrame("Frame", "WFP_NavAssistDriver", UIParent)
driver:Show()
driver:SetScript("OnUpdate", function(_, dt)
    elapsed = elapsed + dt
    local period = (state == "FOLLOW" or state == "ALIGN") and ACTIVE_PERIOD or ADVISORY_PERIOD
    if elapsed < period then return end
    elapsed = 0
    bindKey()
    if lastPaintedKind == KIND_AUTORUN and activeTurn == 0 and autorunSentAt
        and (GetTime() - autorunSentAt) >= (NAV_CFG.autorunHoldSec + 0.04) then
        requestLauncher(KIND_IDLE)
    elseif lastPaintedKind == KIND_JUMP and activeTurn == 0 and unstuck.jumpSentAt
        and (GetTime() - unstuck.jumpSentAt) >= (NAV_CFG.jumpHoldSec + 0.04) then
        requestLauncher(KIND_IDLE)
    end
    if state == "OFF" then return end
    if not pcall(update) then stopFollow("更新异常") end
end)
driver:RegisterEvent("PLAYER_REGEN_ENABLED")
driver:RegisterEvent("PLAYER_ENTERING_WORLD")
driver:RegisterEvent("PLAYER_LEAVING_WORLD")
driver:RegisterEvent("PLAYER_DEAD")
driver:RegisterEvent("PLAYER_UNGHOST")
driver:SetScript("OnEvent", function(_, event)
    if event == "PLAYER_ENTERING_WORLD" or event == "PLAYER_REGEN_ENABLED" then
        bindKey()
        if event == "PLAYER_ENTERING_WORLD" then
            if type(WFP_NavigationAssistDB) == "table" and G.number(WFP_NavigationAssistDB.minimapAngle) then
                mmAngle = WFP_NavigationAssistDB.minimapAngle
            end
            positionMinimapButton(mmAngle)
            refreshMinimapButton()
        end
        return
    end
    if state == "FOLLOW" or state == "ALIGN" or autorunOn then
        local reason = (event == "PLAYER_DEAD" and "死亡")
            or (event == "PLAYER_UNGHOST" and "已复活")
            or "地图或层级变化"
        stopFollow(reason)
    end
end)

SLASH_WFPNAV1 = "/wfpnav"
SlashCmdList.WFPNAV = function(msg)
    msg = (msg or ""):lower():match("^%s*(.-)%s*$")
    if msg == "stop" then
        if state == "FOLLOW" or state == "ALIGN" or autorunOn then
            stopFollow("手动停止")
        else
            userHid = true
            state = "OFF"
            holdStop = false
            stoppedReason = nil
            requestLauncher(KIND_IDLE)
            hud:Hide()
            if refreshMinimapButton then refreshMinimapButton() end
            say("当前没有自动奔跑")
        end
    elseif msg == "off" then
        closeHud()
    elseif msg == "toggle" then
        onToggle()
    elseif msg == "log" then
        local log = type(WFP_NavigationAssistDB) == "table" and WFP_NavigationAssistDB.log
        if type(log) ~= "table" or #log == 0 then
            say("暂无导航诊断日志。")
        else
            local start = math.max(1, #log - 14)
            say(string.format("最近 %d/%d 条导航日志（/reload 后会写入 SavedVariables）：", #log - start + 1, #log))
            for i = start, #log do print("|cff9ad1ff" .. tostring(log[i]) .. "|r") end
        end
    elseif msg == "on" or msg == "" then
        userHid = false
        holdStop = false
        if state == "OFF" then state = "ADVISORY" end
        hud:Show()
        refreshMinimapButton()
    else
        say("导航默认关闭。启用插件后用 /wfpnav on 打开 HUD，或在控件「额外」里选「导航自动奔跑」。")
    end
end

state = "OFF"
userHid = true
hud:Hide()
bindKey()
navScale()
paintRequest(KIND_IDLE)
positionMinimapButton(mmAngle)
refreshMinimapButton()
