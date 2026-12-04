-- Bundled with the portrait APK. Autorun is WoW's /autorun (Num Lock), only from a hardware click.
local G = WFP_NavGeometry
local KEY = "CTRL-SHIFT-F12"
local period, grace = 0.25, 1.5
local state, following, dismissed = "ADVISORY", false, false
local elapsed, lastLevel, lastContinent, lastMap, lastMode = 0, nil, nil, nil, nil
local lastX, lastY, lastProgress, previousFacing, graceUntil, coupling, pending, armed = nil, nil, nil, nil, nil, nil, nil, nil
local haltSerial = 0
BINDING_HEADER_WFPNAV = "竖屏 GPS 导航"
BINDING_NAME_CLICK_WFPNavAutorun_LeftButton = "开始或停止导航奔跑"

local hud = CreateFrame("Frame", "WFP_NavigationAssistHUD", UIParent)
hud:SetSize(270, 110)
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
local function show(title, text)
    label:SetText(title)
    detail:SetText(text or "")
end
local function say(text) print("|cff63c5ffWFP GPS|r " .. text) end

local function trySecure(name)
    local ok, b = pcall(CreateFrame, "Button", name, hud, "SecureActionButtonTemplate")
    if ok and b and b.SetSize then return b end
end
local function secureButton(name, text, x)
    local b = trySecure(name)
    if not b then
        b = CreateFrame("Button", nil, hud, "UIPanelButtonTemplate")
        b:SetScript("OnClick", function() say("此客户端不能从插件开关自动奔跑") end)
        b.plain = true
    end
    b:SetSize(80, 23)
    b:SetPoint("BOTTOMLEFT", x, 6)
    local plate = b:CreateTexture(nil, "BACKGROUND")
    plate:SetAllPoints()
    plate:SetColorTexture(0.16, 0.22, 0.3, 1)
    local face = b:CreateFontString(nil, "OVERLAY", "GameFontNormalSmall")
    face:SetAllPoints()
    face:SetText(text)
    if b.SetFontString then b:SetFontString(face) end
    b.label = face
    if b.RegisterForClicks then b:RegisterForClicks("AnyDown") end
    return b
end
local function setLabel(button, text)
    if button.label then button.label:SetText(text) end
end
local run = secureButton("WFPNavAutorun", "导航", 8)
local stopBtn = secureButton("WFPNavStop", "停止", 182)
local secure = not run.plain and not stopBtn.plain
local driver
if secure and run.SetAttribute then
    local ok, frame = pcall(CreateFrame, "Frame", nil, nil, "SecureHandlerStateTemplate")
    if ok and frame and frame.SetFrameRef then
        driver = frame
        driver:SetFrameRef("run", run)
        driver:SetFrameRef("stop", stopBtn)
        driver:SetAttribute("going", "0")
        driver:SetAttribute("haltreq", "0")
        local halt = [[
            if self:GetAttribute("going") ~= "1" then return end
            self:SetAttribute("going", "0")
            local b = self:GetFrameRef("run")
            if b then
                b:SetAttribute("force", "stop")
                b:SetAttribute("type", "macro")
                b:SetAttribute("macrotext", "/autorun")
                b:Click()
                b:SetAttribute("type", nil)
                b:SetAttribute("macrotext", "")
                b:SetAttribute("force", nil)
            end
            local s = self:GetFrameRef("stop")
            if s then
                s:SetAttribute("type", nil)
                s:SetAttribute("macrotext", "")
            end
        ]]
        driver:SetAttribute("_onstate-halt", "if newstate ~= \"1\" then return end\n" .. halt)
        driver:SetAttribute("_onattributechanged", "if name ~= \"haltreq\" or value == \"0\" then return end\n" .. halt)
        local conditions = {
            "[combat][dead][ghost][flying][swimming][taxi] 1; 0",
            "[combat][dead][ghost][flying][swimming] 1; 0",
            "[combat][dead] 1; 0",
        }
        for _, cond in ipairs(conditions) do
            if pcall(RegisterStateDriver, driver, "halt", cond) then break end
        end
    end
end
local owner = CreateFrame("Frame")
local function bindKey()
    if not secure or InCombatLockdown() or type(SetOverrideBindingClick) ~= "function" then return end
    SetOverrideBindingClick(owner, true, KEY, "WFPNavAutorun", "LeftButton")
end
local function clearMacros()
    if InCombatLockdown() then return end
    for _, b in ipairs({run, stopBtn}) do
        if b.SetAttribute then
            b:SetAttribute("type", nil)
            b:SetAttribute("macrotext", "")
            b:SetAttribute("force", nil)
        end
    end
    if driver then driver:SetAttribute("going", "0") end
end
local function armMacros()
    if InCombatLockdown() then return end
    for _, b in ipairs({run, stopBtn}) do
        if b.SetAttribute then
            b:SetAttribute("type", "macro")
            b:SetAttribute("macrotext", "/autorun")
        end
    end
    if driver then driver:SetAttribute("going", "1") end
end
local function requestHalt()
    if not driver or InCombatLockdown() or not following then return false end
    haltSerial = haltSerial + 1
    driver:SetAttribute("haltreq", tostring(haltSerial))
    return true
end
local function release(reason, halt)
    local was = following
    following, pending, coupling, armed = false, nil, nil, nil
    previousFacing, lastProgress, lastX, lastY, graceUntil = nil, nil, nil, nil, nil
    state = hud:IsShown() and "ADVISORY" or "OFF"
    setLabel(run, "导航")
    if was then
        if halt then requestHalt() end
        clearMacros()
        say("导航停止：" .. reason)
    end
    show("GPS 导航提示", reason)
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
local function getSample()
    local c = {
        combat = InCombatLockdown() or UnitAffectingCombat("player") or false,
        dead = UnitIsDeadOrGhost("player") or false,
        falling = IsFalling() or false,
        swimming = IsSwimming() or false,
        flying = IsFlying() or false,
        taxi = UnitOnTaxi("player") or false,
    }
    local early = G.startBlock(c)
    if early then return nil, early end
    local api, apiWhy = apiTable()
    if not api then return nil, apiWhy end
    local ok, leg = G.validJourney(api.Active(), api.JourneyState(), api.Journey())
    if not ok then return nil, leg end
    local x, y, cont = api.PlayerWorld()
    local facing, level = api.Facing(), api.PlayerLevel()
    local position = G.number(x) and G.number(y) and G.number(cont) and G.number(level) and G.number(facing)
    local map = C_Map.GetBestMapForUnit("player")
    local speed = GetUnitSpeed("player")
    local goal = position and G.distance(x, y, leg.to, level) or nil
    local off
    if type(api.OffRoute) == "function" then
        local route = api.OffRoute()
        if type(route) == "table" and G.number(route.yards) then off = route.yards end
    end
    local point = position and G.nextPoint(api.Guidance(), x, y, level) or nil
    local err, distance
    if point then err, distance = G.heading(x, y, facing, point, level) end
    c.position = position and true or false
    c.map = G.number(map) and true or false
    c.speed = G.number(speed) and true or false
    c.goal = goal
    c.off = off
    c.point = point and true or false
    c.heading = err and true or false
    local why = G.startBlock(c)
    if why then return nil, why end
    local pad = C_GamePad and C_GamePad.IsEnabled and C_GamePad.IsEnabled() and true or false
    return {
        x = x, y = y, cont = cont, map = map, level = level, mode = GetCVar("GamePadTurnWithCamera"),
        facing = facing, speed = speed, error = math.deg(err), distance = distance, gamepad = pad,
    }
end
local function sample()
    local ok, s, why = pcall(getSample)
    if not ok then return nil, "API 调用受限或异常" end
    return s, why
end
local function flip(angle)
    if type(FlipCameraYaw) ~= "function" then return false end
    return pcall(FlipCameraYaw, angle)
end
local function remember(s)
    lastLevel, lastContinent, lastMap, lastMode = s.level, s.cont, s.map, s.mode
end
local function beginFollow(s)
    following = true
    state = "FOLLOW"
    coupling, pending = nil, nil
    graceUntil = GetTime() + grace
    remember(s)
    previousFacing = s.facing
    lastX, lastY, lastProgress = s.x, s.y, GetTime()
    setLabel(run, "停止")
    armMacros()
    say("导航奔跑已开始；再按导航键或停止即可解除。")
end
local function update()
    local s, why = sample()
    if not s then
        if following then release(why or "路线不可用", true) else show("GPS 导航提示", why) end
        return
    end
    local direction = s.error > 3 and "左转" or s.error < -3 and "右转" or "直行"
    show(following and "GPS 导航奔跑（再按一次停止）" or "GPS 导航提示",
        string.format("%s %.0f° | 路点 %.0f码\n朝向 %.0f° | %s",
            direction, math.abs(s.error), s.distance, math.deg(s.facing),
            following and "跟随中" or "未跟随"))
    if not following then return end
    local now = GetTime()
    local moved = 0
    if lastX and lastY then
        local dx, dy = s.x - lastX, s.y - lastY
        moved = dx * dx + dy * dy
    end
    why = G.followHalt({
        gamepad = s.gamepad,
        mouselook = type(IsMouselooking) == "function" and IsMouselooking() and true or false,
        contextChanged = G.contextChanged(
            {level = s.level, cont = s.cont, map = s.map, mode = s.mode},
            {level = lastLevel, cont = lastContinent, map = lastMap, mode = lastMode}),
        speedValue = s.speed,
        inGrace = graceUntil and now < graceUntil or false,
        externalTurn = not pending and G.externalTurn(previousFacing, s.facing, 8) or false,
        stalled = not pending and lastProgress and G.stalled(moved, now, lastProgress, 2) or false,
    })
    if why then release(why, true) return end
    if moved >= 4 then lastX, lastY, lastProgress = s.x, s.y, now end
    if pending then
        if now - pending.at < 0.6 then return end
        local sign = G.response(pending.before, s.facing, pending.command)
        local learned, bad = G.acceptSign(coupling, sign)
        pending = nil
        previousFacing = s.facing
        if not learned then release(bad, true) return end
        coupling = learned
        return
    end
    if s.speed < 1 then return end
    local cmd = G.steerCommand(coupling, s.error)
    if not cmd then return end
    pending = {before = s.facing, command = cmd, at = now}
    if not flip(cmd) then release("镜头 API 调用失败", true) end
end
local function prepareClick(self, allowStart)
    if self:GetAttribute("force") == "stop" then
        self.pending = "stop"
        return
    end
    if InCombatLockdown() then
        if following then self.pending = "stop" end
        return
    end
    if following or not allowStart then
        if not following then
            self:SetAttribute("type", nil)
            self:SetAttribute("macrotext", "")
            self.pending = nil
            return
        end
        self:SetAttribute("type", "macro")
        self:SetAttribute("macrotext", "/autorun")
        self.pending = "stop"
        return
    end
    local s, why = sample()
    local block = why or G.followBlock({gamepad = s and s.gamepad})
    if not s or G.autorunAction(false, block) ~= "start" then
        self:SetAttribute("type", nil)
        self:SetAttribute("macrotext", "")
        self.pending = nil
        show("GPS 导航提示", block)
        say(block or "不能开始")
        return
    end
    armed = s
    self:SetAttribute("type", "macro")
    self:SetAttribute("macrotext", "/autorun")
    self.pending = "start"
end
local function finishClick(self)
    local action = self.pending
    self.pending = nil
    if action == "start" and armed then
        beginFollow(armed)
        armed = nil
    elseif action == "stop" then
        armed = nil
        if following then release("手动解除", false) end
        clearMacros()
    elseif not InCombatLockdown() and not following then
        clearMacros()
    end
end
if secure then
    run:SetScript("PreClick", function(self) prepareClick(self, true) end)
    run:SetScript("PostClick", finishClick)
    stopBtn:SetScript("PreClick", function(self) prepareClick(self, false) end)
    stopBtn:SetScript("PostClick", finishClick)
end
hud:SetScript("OnUpdate", function(_, dt)
    if not hud:IsShown() then return end
    elapsed = elapsed + dt
    if elapsed < period then return end
    elapsed = 0
    local ok = pcall(update)
    if not ok then release("更新异常", true) end
end)
hud:SetScript("OnShow", function()
    if state == "OFF" then state = "ADVISORY" end
    bindKey()
end)
hud:SetScript("OnHide", function()
    release("HUD 已隐藏", true)
    state = "OFF"
    if type(ClearOverrideBindings) == "function" and not InCombatLockdown() then
        ClearOverrideBindings(owner)
    end
end)
hud:RegisterEvent("PLAYER_REGEN_DISABLED")
hud:RegisterEvent("PLAYER_REGEN_ENABLED")
hud:RegisterEvent("PLAYER_ENTERING_WORLD")
hud:RegisterEvent("PLAYER_LEAVING_WORLD")
hud:RegisterEvent("PLAYER_DEAD")
hud:SetScript("OnEvent", function(_, event)
    if event == "PLAYER_ENTERING_WORLD" or event == "PLAYER_REGEN_ENABLED" then
        bindKey()
        if event == "PLAYER_ENTERING_WORLD" and not dismissed and not hud:IsShown() then
            state = "ADVISORY"
            hud:Show()
        end
        if not following then clearMacros() end
        return
    end
    local reason = {
        PLAYER_REGEN_DISABLED = "战斗中",
        PLAYER_DEAD = "死亡或灵魂状态",
        PLAYER_LEAVING_WORLD = "正在离开世界",
    }
    if following then release(reason[event] or event, event ~= "PLAYER_REGEN_DISABLED") end
end)
SLASH_WFPNAV1 = "/wfpnav"
SlashCmdList.WFPNAV = function(msg)
    msg = (msg or ""):lower():match("^%s*(.-)%s*$")
    if msg == "stop" then
        if following then
            if not requestHalt() and run.Click then run:Click() end
            if following then release("手动解除", false) end
        else show("GPS 导航提示", "未在跟随") end
    elseif msg == "off" then
        dismissed = true
        if following and run.Click then run:Click() end
        hud:Hide()
    elseif msg == "on" or msg == "" then
        dismissed = false
        if state == "OFF" then state = "ADVISORY" end
        hud:Show()
    elseif msg == "run" or msg == "toggle" or msg == "arm" or msg == "probe" then
        dismissed = false
        hud:Show()
        if run.Click then run:Click() else say("无法注册自动奔跑按键") end
    else say("/wfpnav on | off | run | stop") end
end
if not secure then say("自动奔跑热键不可用，HUD 仍会提示路线。") end
bindKey()
hud:Show()
